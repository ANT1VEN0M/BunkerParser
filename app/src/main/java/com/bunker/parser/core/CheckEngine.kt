package com.bunker.parser.core

import android.content.Context
import com.bunker.parser.core.DiagnosticLog

import com.bunker.parser.model.CheckItem
import com.bunker.parser.model.CheckResult
import com.bunker.parser.model.CheckerStats
import com.bunker.parser.model.ParseMode
import com.bunker.parser.model.CheckerEngineType
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

private const val MIHOMO_BATCH_SIZE = 256

class CheckEngine {
    private val _stats = MutableStateFlow(CheckerStats())
    val stats: StateFlow<CheckerStats> = _stats.asStateFlow()

    private val _results = MutableStateFlow<List<CheckResult>>(emptyList())
    val results: StateFlow<List<CheckResult>> = _results.asStateFlow()

    private val isRunningFlag = AtomicBoolean(false)
    private val isPausedFlag = AtomicBoolean(false)
    private var engineJob: Job? = null
    private val runGeneration = AtomicInteger(0)
    @Volatile private var activeEngineType: CheckerEngineType? = null

    // DNS Cache to eliminate repeated DNS queries across thousands of nodes
    private val dnsCache = ConcurrentHashMap<String, InetAddress>()
    private val dnsFailures = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var cleanupJob: Job? = null

    fun isRunning(): Boolean = isRunningFlag.get()
    fun isPaused(): Boolean = isPausedFlag.get()

    fun pause() {
        if (isRunningFlag.get()) {
            isPausedFlag.set(true)
            _stats.value = _stats.value.copy(isPaused = true)
        }
    }

    fun resume() {
        if (isRunningFlag.get()) {
            isPausedFlag.set(false)
            _stats.value = _stats.value.copy(isPaused = false)
        }
    }

    fun stop() {
        runGeneration.incrementAndGet()
        isRunningFlag.set(false)
        isPausedFlag.set(false)
        val stoppingJob = engineJob
        stoppingJob?.cancel()
        // Xray and Mihomo are independent native engines. Never call Mihomo's
        // bridge when the active run belongs to Xray.
        if (activeEngineType == CheckerEngineType.MIHOMO && stoppingJob != null) {
            cleanupJob = CoroutineScope(Dispatchers.IO).launch {
                stoppingJob.join()
                MihomoCoreManager.stopAndWait()
            }
        }
        // Keep the last engine type until a new run starts or the old run completes.
        // This lets a rapid stop→start still wait for Mihomo's native listener when needed.
        _stats.value = _stats.value.copy(isRunning = false, isPaused = false)
    }

    private fun serviceChecks(mode: ParseMode): List<Pair<String, String>> = if (mode == ParseMode.BS) {
        listOf(
            "YA" to "https://ya.ru/",
            "VK" to "https://vk.com/robots.txt",
            "TG" to "https://telegram.org/",
            "INTL" to "https://www.gstatic.com/generate_204"
        )
    } else {
        listOf(
            "YT" to "https://www.youtube.com/generate_204",
            "TG" to "https://telegram.org/",
            "GPT" to "https://chatgpt.com/robots.txt",
            "GEM" to "https://gemini.google.com/robots.txt"
        )
    }

    private fun stablePing(values: List<Long>): Long {
        val sorted = values.filter { it > 0L }.sorted()
        if (sorted.isEmpty()) return 0L
        // Median is less sensitive to one slow service endpoint than an arithmetic mean.
        return sorted[sorted.size / 2]
    }

    private fun isShadowsocks(item: CheckItem): Boolean =
        item.scheme.equals("ss", ignoreCase = true) ||
            item.scheme.equals("shadowsocks", ignoreCase = true)

    private fun resolveHostSafely(host: String): InetAddress? {
        if (host.isEmpty()) return null
        dnsCache[host]?.let { return it }
        if (dnsFailures.contains(host)) return null
        return try {
            InetAddress.getByName(host).also { dnsCache[host] = it }
        } catch (_: Throwable) {
            dnsFailures.add(host)
            null
        }
    }

    private fun probeTcpPing(host: String, port: Int, timeoutMs: Int): Long {
        val inetAddr = resolveHostSafely(host) ?: return -1L
        val startedNs = System.nanoTime()
        var socket: Socket? = null
        return try {
            socket = Socket()
            socket.reuseAddress = true
            socket.tcpNoDelay = true
            // Immediately reclaim file descriptors upon close, preventing TIME_WAIT exhaustion in kernel
            socket.setSoLinger(true, 0)
            socket.connect(InetSocketAddress(inetAddr, port), timeoutMs)
            ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
        } catch (_: Throwable) {
            -1L
        } finally {
            try { socket?.close() } catch (_: Throwable) {}
        }
    }

    suspend fun start(
        context: Context,
        items: List<CheckItem>,
        mode: ParseMode,
        minServices: Int = 1,
        workers: Int = 32,
        timeoutSec: Float = 2.5f,
        onlyFactoryPorts: Boolean = false,
        engineType: CheckerEngineType = CheckerEngineType.XRAY
    ) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        DiagnosticLog.event("CHECK requested | engine=${engineType.title} mode=${mode.title} nodes=${items.size} minServices=$minServices requestedWorkers=$workers timeout=${timeoutSec}s")
        val previousJob = engineJob
        val previousEngine = activeEngineType
        val pendingCleanup = cleanupJob
        stop()
        val newCleanup = cleanupJob
        // Only wait for a previous Mihomo run: Xray's synchronous native probe can
        // take much longer than its UI timeout, but it does not own Mihomo's bridge.
        if (previousEngine == CheckerEngineType.MIHOMO) {
            previousJob?.join()
            pendingCleanup?.join()
            newCleanup?.join()
            cleanupJob = null
            MihomoCoreManager.stopAndWait()
        }
        val myRun = runGeneration.incrementAndGet()
        activeEngineType = engineType

        val allowedPorts = setOf(443, 53)
        val portFilteredItems = if (onlyFactoryPorts) {
            items.filter { it.port in allowedPorts }
        } else {
            items
        }
        // Shadowsocks is intentionally excluded from the user's current filter:
        // drop these nodes before probing instead of spending time checking them.
        val skippedShadowsocks = portFilteredItems.count { isShadowsocks(it) }
        val targetItems = portFilteredItems.filterNot { isShadowsocks(it) }

        if (targetItems.isEmpty()) {
            activeEngineType = null
            val reason = when {
                portFilteredItems.isEmpty() -> "Отсеяно: ни один узел не использует порт 443 или 53"
                skippedShadowsocks > 0 -> "Отсеяно: Shadowsocks исключён из проверки ($skippedShadowsocks)"
                else -> "Отсеяно: нет подходящих узлов для проверки"
            }
            _stats.value = CheckerStats(
                total = items.size,
                processed = 0,
                alive = 0,
                dead = items.size,
                isRunning = false,
                currentBatch = reason
            )
            return@withContext
        }
        if (skippedShadowsocks > 0) {
            DiagnosticLog.event("CHECK skipped Shadowsocks nodes before probing | count=$skippedShadowsocks")
        }

        isRunningFlag.set(true)
        isPausedFlag.set(false)
        val verifiedList = mutableListOf<CheckResult>()
        _results.value = emptyList()

        val total = targetItems.size
        val processedCounter = AtomicInteger(0)
        val startedCounter = AtomicInteger(0)
        val aliveCounter = AtomicInteger(0)
        val deadCounter = AtomicInteger(0)

        val startTime = System.currentTimeMillis()
        // Each Xray delay call owns a separate native core instance. Keep a small
        // bounded pool to avoid serializing all probes while protecting device RAM.
        // Mihomo URLTest uses a larger bounded pool.
        val workerPoolSize = if (engineType == CheckerEngineType.MIHOMO) 8 else workers.coerceIn(4, 8)
        DiagnosticLog.event("CHECK started | engine=${engineType.title} targets=$total workers=$workerPoolSize batchSize=$MIHOMO_BATCH_SIZE")

        _stats.value = CheckerStats(
            total = total,
            processed = 0,
            alive = 0,
            dead = 0,
            ratePerSec = 0f,
            isRunning = true,
            isPaused = false,
            currentBatch = "Старт ${engineType.title} ($workerPoolSize потока, режим ${mode.title})..."
        )

        // Keep the native Mihomo config bounded. A single config containing tens of
        // thousands of nodes can stall or exhaust memory before fallback checks begin.
        engineJob = launch {
            val listLock = Any()
            var lastUiUpdateMs = System.currentTimeMillis()
            var lastStatsUpdateMs = System.currentTimeMillis()

            for (batchItems in targetItems.chunked(MIHOMO_BATCH_SIZE)) {
                // Each batch uses exactly one selected engine. No cross-engine fallback.
                val mihomoReady = if (engineType == CheckerEngineType.MIHOMO) {
                    val prepareStarted = System.currentTimeMillis()
                    DiagnosticLog.event("MIHOMO batch prepare begin | nodes=${batchItems.size}")
                    val ready = MihomoCoreManager.prepare(context, batchItems)
                    DiagnosticLog.event("MIHOMO batch prepare end | ready=$ready elapsed=${System.currentTimeMillis() - prepareStarted}ms reason=${MihomoCoreManager.failureReason()}")
                    if (!ready) {
                        _stats.value = _stats.value.copy(
                            currentBatch = "Mihomo не запустился: ${MihomoCoreManager.failureReason()}"
                        )
                    }
                    ready
                } else false
                val channel = Channel<CheckItem>(capacity = Channel.BUFFERED)

                // Producer: sends this batch into the channel sequentially
                launch(Dispatchers.IO) {
                    for (item in batchItems) {
                    if (!isRunningFlag.get()) break
                    channel.send(item)
                }
                channel.close()
            }

            // Fixed worker pool: only workerPoolSize coroutines run simultaneously
            val workerJobs = (1..workerPoolSize).map {
                launch(Dispatchers.IO) {
                    for (item in channel) {
                        if (!isRunningFlag.get() || runGeneration.get() != myRun) break

                        // Pause gate: gently suspend if user clicked pause
                        while (isPausedFlag.get()) {
                            if (!isRunningFlag.get() || runGeneration.get() != myRun) break
                            delay(250)
                        }
                        if (!isRunningFlag.get() || runGeneration.get() != myRun) break

                        val nodeIndex = startedCounter.incrementAndGet()
                        if (nodeIndex <= 10 || nodeIndex % 25 == 0) {
                            DiagnosticLog.event("CHECK node begin #$nodeIndex | ${item.scheme} ${item.host}:${item.port}")
                        }
                        val itemStarted = System.currentTimeMillis()
                        var isAlive = false
                        var finalPing = 0L
                        val services = mutableListOf<String>()
                        val pings = mutableListOf<Long>()

                        if (engineType == CheckerEngineType.XRAY) {
                            val configJson = XrayConfigBuilder.buildConfig(item.rawUri)
                            val tcpTimeout = (timeoutSec * 1000).toInt().coerceIn(500, 6000)
    
                            if (configJson != null) {
                                // TCP is only a fast pre-filter. UDP-based Hy2 must still reach the core test.
                                val preTcp = probeTcpPing(item.host, item.port, tcpTimeout)
                                val isHy2 = item.scheme in listOf("hysteria2", "hy2")

                                // Unreachable TCP endpoints cannot carry a TCP proxy session.
                                // Do not bypass this filter for domains: dead domains were entering
                                // expensive native HTTP probes. Hysteria2 is UDP-based and bypasses it.
                                if (preTcp >= 0 || isHy2) {
                                    // TCP is only a reachability pre-filter, not a proxy latency sample.
    
                                    // Reuse one Xray core for all service URLs on this node.
                                    // The native batch call stops as soon as minServices succeed.
                                    val passed = CoreNativeManager.measureOutboundDelays(
                                        configJson,
                                        serviceChecks(mode),
                                        minServices
                                    )
                                    for ((tag, ping) in passed) {
                                        services.add(tag)
                                        pings.add(ping)
                                    }

                                    isAlive = services.isNotEmpty()
                                    finalPing = stablePing(pings)
                                }
                            }
                        } else if (mihomoReady) {
                            val passed = MihomoCoreManager.test(item, serviceChecks(mode), minServices)
                            for ((tag, ping) in passed) {
                                services.add(tag)
                                pings.add(ping)
                            }
                            isAlive = services.isNotEmpty()
                            finalPing = stablePing(pings)
                        }

                        // A synchronous native call may outlive coroutine cancellation.
                        // Discard its result if the user has switched engines meanwhile.
                        if (runGeneration.get() != myRun) return@launch

                        // УСЛОВИЕ ПРОХОЖДЕНИЯ:
                        val passesFilter = isAlive && services.isNotEmpty() && (
                            services.size >= minServices || (services.contains("TUNNEL") && minServices <= 1)
                        )

                        val processed = processedCounter.incrementAndGet()
                        val itemElapsed = System.currentTimeMillis() - itemStarted
                        if (processed <= 10 || processed % 25 == 0 || itemElapsed >= 5000L) {
                            DiagnosticLog.event("CHECK node #$processed | ${item.scheme} ${item.host}:${item.port} | ${if (passesFilter) "ALIVE" else "DEAD"} | services=${services.joinToString(",").ifBlank { "-" }} | elapsed=${itemElapsed}ms")
                        }
                        if (passesFilter) {
                            aliveCounter.incrementAndGet()
                            val (geoCode, countryName) = GeoIpManager.resolveCountry(item)
                            val flag = GeoIpManager.getFlagEmoji(geoCode)

                            val result = CheckResult(
                                item = item,
                                ok = true,
                                speedMs = finalPing,
                                tags = services,
                                countryCode = geoCode,
                                countryName = countryName,
                                flag = flag
                            )

                            synchronized(listLock) {
                                verifiedList.add(result)
                            }
                        } else {
                            deadCounter.incrementAndGet()
                        }

                        val now = System.currentTimeMillis()
                        val elapsedSec = max(0.1f, (now - startTime) / 1000f)
                        val rate = processed / elapsedSec

                        // Throttled UI status updates (max ~4 updates/sec)
                        if (now - lastStatsUpdateMs >= 250 || processed == total) {
                            lastStatsUpdateMs = now
                            _stats.value = CheckerStats(
                                total = total,
                                processed = processed,
                                alive = aliveCounter.get(),
                                dead = deadCounter.get(),
                                ratePerSec = rate,
                                isRunning = isRunningFlag.get(),
                                isPaused = isPausedFlag.get(),
                                currentBatch = "${engineType.title}: ${item.scheme.uppercase()} ${item.host}:${item.port}"
                            )
                        }

                        // Throttled results list emission:
                        // Внимание: НЕ выполняем дорогостоящий UriParser.rename на всём списке в цикле!
                        // Просто передаём снимок списка, сохраняя 100% плавность и высокую скорость после 1000 нод!
                        if (now - lastUiUpdateMs > 1000) {
                            lastUiUpdateMs = now
                            val snapshot = synchronized(listLock) {
                                if (mode == ParseMode.BS) {
                                    verifiedList.sortedWith(
                                        compareByDescending<CheckResult> { it.countryCode in setOf("RU", "BY") }
                                            .thenByDescending { it.item.port == 53 || it.item.port == 443 }
                                            .thenByDescending { it.tags.size }
                                            .thenBy { if (it.speedMs > 0) it.speedMs else Long.MAX_VALUE }
                                    )
                                } else {
                                    verifiedList.sortedWith(
                                        compareByDescending<CheckResult> { it.qualityScore }
                                            .thenBy { if (it.speedMs > 0) it.speedMs else Long.MAX_VALUE }
                                    )
                                }
                            }
                            _results.value = snapshot
                        }
                    }
                }
            }

                workerJobs.joinAll()
                // Wait for native shutdown before the next batch reuses the same listener port.
                if (engineType == CheckerEngineType.MIHOMO) MihomoCoreManager.stopAndWait()
            }

            if (runGeneration.get() != myRun) return@launch
            // Final sort and format on completion
            publishFormattedResults(verifiedList, listLock, mode)
            DiagnosticLog.event("CHECK finished | engine=${engineType.title} processed=${processedCounter.get()} alive=${aliveCounter.get()} dead=${deadCounter.get()}")

            isRunningFlag.set(false)
            isPausedFlag.set(false)
            activeEngineType = null
            _stats.value = _stats.value.copy(
                isRunning = false,
                isPaused = false,
                currentBatch = "Проверка завершена! Отобрано ${verifiedList.size} реальных рабочих узлов"
            )
        }
    }

    private fun publishFormattedResults(
        verifiedList: MutableList<CheckResult>,
        listLock: Any,
        mode: ParseMode
    ) {
        val snapshot = synchronized(listLock) {
            if (mode == ParseMode.BS) {
                verifiedList.sortedWith(
                    compareByDescending<CheckResult> { it.countryCode in setOf("RU", "BY") }
                        .thenByDescending { it.item.port == 53 || it.item.port == 443 }
                        .thenByDescending { it.tags.size }
                        .thenBy { if (it.speedMs > 0) it.speedMs else Long.MAX_VALUE }
                )
            } else {
                verifiedList.sortedWith(
                    compareByDescending<CheckResult> { it.qualityScore }
                        .thenBy { if (it.speedMs > 0) it.speedMs else Long.MAX_VALUE }
                )
            }
        }

        val totalAlive = snapshot.size
        val formattedList = snapshot.mapIndexed { idx, cr ->
            val numStr = if (totalAlive < 100) "#%02d".format(idx + 1) else "#%03d".format(idx + 1)
            val place = if (cr.countryName.isNotEmpty() && cr.countryName != "Планета 🌐") {
                "${cr.countryName} ${cr.flag}".trim()
            } else if (cr.flag.isNotEmpty() && cr.flag != "🌐") {
                cr.flag
            } else {
                "Планета 🌐"
            }
            val svcStr = if (cr.tags.isNotEmpty()) cr.tags.joinToString("×") else "ONLINE"
            val pingStr = if (cr.speedMs > 0) "${cr.speedMs}ms" else "—ms"
            val portTag = when (cr.item.port) {
                53 -> "53/DNS"
                443 -> "443"
                else -> "${cr.item.port}"
            }
            val remark = if (mode == ParseMode.BS) {
                "BUNKER 🤍 | $place $numStr | $svcStr | $portTag | $pingStr"
            } else {
                val extraPort = if (cr.item.port == 53) " | 53/DNS" else ""
                "BUNKER ${mode.heart} | $place $numStr | $svcStr$extraPort | $pingStr"
            }
            val finalUri = UriParser.rename(cr.item, remark)
            cr.copy(finalRemark = remark, finalUri = finalUri)
        }

        _results.value = formattedList
    }

    fun exportSubscription(results: List<CheckResult>, mode: ParseMode): String {
        val sb = StringBuilder()
        mode.formatSubscriptionHeader().forEach { sb.append(it).append("\n") }
        val totalAlive = results.size
        results.forEachIndexed { idx, cr ->
            val uriToExport = if (cr.finalUri.isNotBlank()) {
                cr.finalUri
            } else {
                val numStr = if (totalAlive < 100) "#%02d".format(idx + 1) else "#%03d".format(idx + 1)
                val place = if (cr.countryName.isNotEmpty() && cr.countryName != "Планета 🌐") {
                    "${cr.countryName} ${cr.flag}".trim()
                } else if (cr.flag.isNotEmpty() && cr.flag != "🌐") {
                    cr.flag
                } else {
                    "Планета 🌐"
                }
                val svcStr = if (cr.tags.isNotEmpty()) cr.tags.joinToString("×") else "ONLINE"
                val pingStr = if (cr.speedMs > 0) "${cr.speedMs}ms" else "—ms"
                val portTag = when (cr.item.port) {
                    53 -> "53/DNS"
                    443 -> "443"
                    else -> "${cr.item.port}"
                }
                val remark = if (mode == ParseMode.BS) {
                    "BUNKER 🤍 | $place $numStr | $svcStr | $portTag | $pingStr"
                } else {
                    val extraPort = if (cr.item.port == 53) " | 53/DNS" else ""
                    "BUNKER ${mode.heart} | $place $numStr | $svcStr$extraPort | $pingStr"
                }
                UriParser.rename(cr.item, remark)
            }
            sb.append(uriToExport).append("\n")
        }
        return sb.toString()
    }
}
