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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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

    // DNS Cache with TTL and bounded resolve timeout. IP literals bypass DNS completely.
    private data class DnsEntry(val address: InetAddress?, val expiresAt: Long)
    private val dnsCache = ConcurrentHashMap<String, DnsEntry>()
    private val dnsExecutor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "bunker-dns").apply { isDaemon = true }
    }
    private val ipv4Regex = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    @Volatile private var cleanupJob: Job? = null

    fun isRunning(): Boolean = isRunningFlag.get()
    fun isPaused(): Boolean = isPausedFlag.get()

    fun clearResults() {
        if (isRunningFlag.get()) return
        _results.value = emptyList()
        _stats.value = CheckerStats()
    }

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
        val key = host.trim().lowercase()
        if (key.isEmpty()) return null
        if (ipv4Regex.matches(key) || key.contains(':')) {
            return try {
                InetAddress.getByName(key.removePrefix("[").removeSuffix("]"))
            } catch (_: Throwable) {
                null
            }
        }
        val now = System.currentTimeMillis()
        dnsCache[key]?.let { entry ->
            if (entry.expiresAt > now) return entry.address
            dnsCache.remove(key, entry)
        }
        return try {
            val future = dnsExecutor.submit<InetAddress> { InetAddress.getByName(key) }
            val address = future.get(1500, TimeUnit.MILLISECONDS)
            dnsCache[key] = DnsEntry(address, now + 5 * 60_000L)
            address
        } catch (_: Throwable) {
            // Cache failures briefly so dead domains do not stall the whole run.
            dnsCache[key] = DnsEntry(null, now + 30_000L)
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
        val nonSsItems = portFilteredItems.filterNot { isShadowsocks(it) }
        // Engine-aware filtering: do not waste a native call on a protocol/transport
        // that the selected core cannot build (e.g. TUIC/AnyTLS/Hysteria1 in Xray,
        // Hysteria2 with Salamander obfs in Xray, legacy h2/http in Xray).
        val targetItems = nonSsItems.filter { item ->
            if (engineType == CheckerEngineType.XRAY) {
                ProtocolUtils.isXraySupported(item.rawUri)
            } else {
                MihomoCoreManager.buildProxy(item, "probe-${item.seq}") != null
            }
        }
        val skippedUnsupported = nonSsItems.size - targetItems.size
        val totalSkipped = skippedShadowsocks + skippedUnsupported + (items.size - portFilteredItems.size)

        if (targetItems.isEmpty()) {
            activeEngineType = null
            val reason = when {
                portFilteredItems.isEmpty() && items.isNotEmpty() -> "Отсеяно: ни один узел не использует порт 443 или 53"
                skippedShadowsocks > 0 && totalSkipped == skippedShadowsocks -> "Отсеяно: Shadowsocks исключён из проверки ($skippedShadowsocks)"
                skippedUnsupported > 0 -> "Отсеяно: ${engineType.title} не поддерживает $skippedUnsupported узл(ов)"
                else -> "Отсеяно: нет подходящих узлов для проверки"
            }
            _stats.value = CheckerStats(
                total = items.size,
                processed = 0,
                alive = 0,
                dead = items.size,
                skipped = totalSkipped,
                isRunning = false,
                currentBatch = reason
            )
            return@withContext
        }
        if (skippedShadowsocks > 0 || skippedUnsupported > 0) {
            DiagnosticLog.event("CHECK skipped before probing | shadowsocks=$skippedShadowsocks unsupported=${engineType.title}:$skippedUnsupported")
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
        val workerPoolSize = workers.coerceIn(2, 12)
        val batchSize = if (engineType == CheckerEngineType.MIHOMO) MIHOMO_BATCH_SIZE else targetItems.size.coerceAtLeast(1)
        DiagnosticLog.event("CHECK started | engine=${engineType.title} targets=$total workers=$workerPoolSize batchSize=$batchSize skipped=$totalSkipped")

        _stats.value = CheckerStats(
            total = total,
            processed = 0,
            alive = 0,
            dead = 0,
            ratePerSec = 0f,
            isRunning = true,
            isPaused = false,
            skipped = totalSkipped,
            currentBatch = "Старт ${engineType.title} ($workerPoolSize потока, режим ${mode.title})..."
        )

        // Keep the native Mihomo config bounded. A single config containing tens of
        // thousands of nodes can stall or exhaust memory before fallback checks begin.
        engineJob = launch {
            val listLock = Any()
            var lastUiUpdateMs = System.currentTimeMillis()
            var lastStatsUpdateMs = System.currentTimeMillis()

            for (batchItems in targetItems.chunked(batchSize)) {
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
                                skipped = totalSkipped,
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
