package com.bunker.parser.core

import android.content.Context

import com.bunker.parser.model.CheckItem
import com.bunker.parser.model.CheckResult
import com.bunker.parser.model.CheckerStats
import com.bunker.parser.model.ParseMode
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

class CheckEngine {
    private val _stats = MutableStateFlow(CheckerStats())
    val stats: StateFlow<CheckerStats> = _stats.asStateFlow()

    private val _results = MutableStateFlow<List<CheckResult>>(emptyList())
    val results: StateFlow<List<CheckResult>> = _results.asStateFlow()

    private val isRunningFlag = AtomicBoolean(false)
    private val isPausedFlag = AtomicBoolean(false)
    private var engineJob: Job? = null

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
        isRunningFlag.set(false)
        isPausedFlag.set(false)
        engineJob?.cancel()
        MihomoCoreManager.stop()
        _stats.value = _stats.value.copy(isRunning = false, isPaused = false)
    }

    suspend fun start(
        context: Context,
        items: List<CheckItem>,
        mode: ParseMode,
        minServices: Int = 1,
        workers: Int = 32,
        timeoutSec: Float = 2.5f,
        onlyFactoryPorts: Boolean = false,
        coreEngine: CoreEngine = CoreEngine.XRAY
    ) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        stop()

        val allowedPorts = setOf(443, 53)
        val targetItems = if (onlyFactoryPorts) {
            items.filter { it.port in allowedPorts }
        } else {
            items
        }

        if (targetItems.isEmpty()) {
            _stats.value = CheckerStats(
                total = items.size,
                processed = 0,
                alive = 0,
                dead = items.size,
                isRunning = false,
                currentBatch = "Отсеяно: ни один узел не использует порт 443 или 53"
            )
            return@withContext
        }

        isRunningFlag.set(true)
        isPausedFlag.set(false)
        val verifiedList = mutableListOf<CheckResult>()
        _results.value = emptyList()

        val total = targetItems.size
        val processedCounter = AtomicInteger(0)
        val aliveCounter = AtomicInteger(0)
        val deadCounter = AtomicInteger(0)

        val startTime = System.currentTimeMillis()
        val workerPoolSize = workers.coerceIn(1, 24)

        _stats.value = CheckerStats(
            total = total,
            processed = 0,
            alive = 0,
            dead = 0,
            ratePerSec = 0f,
            isRunning = true,
            isPaused = false,
            currentBatch = if (coreEngine == CoreEngine.XRAY) "Запуск Xray ($workerPoolSize потока, режим ${mode.title})..." else "Подготовка Mihomo для ${targetItems.size} узлов..."
        )

        // Engines are strictly isolated: initialize and use only the engine selected by the user.
        var mihomoReady = false
        if (coreEngine == CoreEngine.MIHOMO) {
            mihomoReady = MihomoCoreManager.prepare(context, targetItems)
            if (!mihomoReady) {
                isRunningFlag.set(false)
                _stats.value = _stats.value.copy(
                    isRunning = false,
                    currentBatch = "Не удалось запустить Mihomo. Проверьте поддержку конфигураций и повторите."
                )
                return@withContext
            }
            _stats.value = _stats.value.copy(currentBatch = "Mihomo готов. Начинаю проверку...")
        }

        engineJob = launch {
            val channel = Channel<CheckItem>(capacity = Channel.BUFFERED)
            val listLock = Any()
            var lastUiUpdateMs = System.currentTimeMillis()

            // Producer: sends items into channel sequentially
            launch(Dispatchers.IO) {
                for (item in targetItems) {
                    if (!isRunningFlag.get()) break
                    channel.send(item)
                }
                channel.close()
            }

            // Fixed worker pool: only workerPoolSize coroutines run simultaneously
            val workerJobs = (1..workerPoolSize).map {
                launch(Dispatchers.IO) {
                    for (item in channel) {
                        if (!isRunningFlag.get()) break

                        // Pause gate: gently suspend if user clicked pause
                        while (isPausedFlag.get()) {
                            if (!isRunningFlag.get()) break
                            delay(250)
                        }
                        if (!isRunningFlag.get()) break

                        var isAlive = false
                        var finalPing = 0L
                        val services = mutableListOf<String>()
                        val pings = mutableListOf<Long>()
                        val checks = if (mode == ParseMode.BS) {
                            listOf(
                                "YA" to "https://ya.ru/",
                                "VK" to "https://vk.com/robots.txt",
                                "TG" to "https://telegram.org/",
                                "204" to "https://www.gstatic.com/generate_204"
                            )
                        } else {
                            listOf(
                                "YT" to "https://www.youtube.com/generate_204",
                                "TG" to "https://telegram.org/",
                                "GPT" to "https://chatgpt.com/robots.txt",
                                "GEM" to "https://gemini.google.com/robots.txt"
                            )
                        }

                        if (coreEngine == CoreEngine.XRAY) {
                            // Keep Xray probes parallel, as in the fast original checker.
                            // Sequential probing made every failed service add another full timeout.
                            val isHy2 = item.scheme in listOf("hysteria2", "hy2")
                            val configJson = if (isHy2) null else XrayConfigBuilder.buildConfig(item.rawUri)
                            if (configJson != null) {
                                val timeoutMs = (timeoutSec * 1000).toInt().coerceIn(1000, 6000)
                                // Match the proven v1.2.4 scheduling model: many node workers,
                                // one Xray probe at a time per worker. Avoid spawning four
                                // native Xray instances for every node simultaneously.
                                for ((tag, url) in checks) {
                                    if (!isRunningFlag.get()) break
                                    val ping = CoreNativeManager.measureOutboundDelay(configJson, url, timeoutMs)
                                    if (ping > 0) {
                                        services.add(tag)
                                        pings.add(ping)
                                    }
                                }
                            }
                        } else if (mihomoReady) {
                            val passed = MihomoCoreManager.test(
                                item = item,
                                checks = checks,
                                maxResults = minServices.coerceAtLeast(1),
                                timeoutMs = (timeoutSec * 1000).toInt().coerceIn(1000, 6000)
                            )
                            for ((tag, ping) in passed) {
                                services.add(tag)
                                pings.add(ping)
                            }
                        }

                        isAlive = services.size >= minServices.coerceAtLeast(1)
                        if (pings.isNotEmpty()) finalPing = pings.average().toLong()

                        // УСЛОВИЕ ПРОХОЖДЕНИЯ:
                        val passesFilter = isAlive && services.isNotEmpty() && (
                            services.size >= minServices || (services.contains("TUNNEL") && minServices <= 1)
                        )

                        val processed = processedCounter.incrementAndGet()
                        if (passesFilter) {
                            aliveCounter.incrementAndGet()
                            val (geoCode, countryName) = GeoIpManager.resolveCountryFast(item)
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

                        // Throttled UI status updates
                        _stats.value = CheckerStats(
                            total = total,
                            processed = processed,
                            alive = aliveCounter.get(),
                            dead = deadCounter.get(),
                            ratePerSec = rate,
                            isRunning = isRunningFlag.get(),
                            isPaused = isPausedFlag.get(),
                            currentBatch = "${item.scheme.uppercase()} ${item.host}:${item.port}"
                        )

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
            if (coreEngine == CoreEngine.MIHOMO) MihomoCoreManager.stop()

            // GeoIP is deliberately outside the scan hot path. Resolve countries
            // after node checks finish, with bounded concurrency, then refresh results.
            if (verifiedList.isNotEmpty()) {
                _stats.value = _stats.value.copy(
                    currentBatch = "Проверка завершена. Определяю страны для ${verifiedList.size} узлов..."
                )
                val geoSemaphore = kotlinx.coroutines.sync.Semaphore(8)
                val enriched = coroutineScope {
                    verifiedList.map { result ->
                        async(Dispatchers.IO) {
                            geoSemaphore.withPermit {
                                val (code, name) = GeoIpManager.resolveCountry(result.item)
                                result.copy(
                                    countryCode = code,
                                    countryName = name,
                                    flag = GeoIpManager.getFlagEmoji(code)
                                )
                            }
                        }
                    }.awaitAll()
                }
                synchronized(listLock) {
                    verifiedList.clear()
                    verifiedList.addAll(enriched)
                }
            }

            // Final sort and format on completion
            publishFormattedResults(verifiedList, listLock, mode)

            isRunningFlag.set(false)
            isPausedFlag.set(false)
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
