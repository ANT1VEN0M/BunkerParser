package com.bunker.parser.model

data class CheckItem(
    val seq: Int,
    val lineNo: Int,
    val rawUri: String,
    val scheme: String,
    val host: String,
    val port: Int,
    val baseUri: String,
    val origRemark: String = ""
)

data class CheckResult(
    val item: CheckItem,
    val ok: Boolean,
    val speedMs: Long = 0,
    val tags: List<String> = emptyList(),
    val countryCode: String = "",
    val countryName: String = "",
    val flag: String = "",
    val finalRemark: String = "",
    val finalUri: String = ""
) {
    val serviceLabel: String
        get() = if (tags.isNotEmpty()) tags.joinToString("×") else "NO-SVC"

    val speedLabel: String
        get() = if (speedMs > 0) "${speedMs}ms" else "—ms"

    /**
     * Transparent one-run quality score (0..100).
     * Service coverage contributes up to 60 points; measured latency up to 40.
     * This is a ranking aid, not a long-term uptime/reliability guarantee.
     */
    val qualityScore: Int
        get() {
            val servicePoints = (tags.distinct().size.coerceAtMost(4) * 15)
            val latencyPoints = when {
                speedMs <= 0L -> 0
                speedMs <= 80L -> 40
                speedMs <= 150L -> 35
                speedMs <= 250L -> 30
                speedMs <= 400L -> 22
                speedMs <= 600L -> 15
                else -> 8
            }
            return (servicePoints + latencyPoints).coerceIn(0, 100)
        }

    val qualityLabel: String
        get() = when {
            qualityScore >= 85 -> "ОТЛИЧНЫЙ"
            qualityScore >= 65 -> "ХОРОШИЙ"
            qualityScore >= 40 -> "СРЕДНИЙ"
            else -> "БАЗОВЫЙ"
        }
}

data class CheckerStats(
    val total: Int = 0,
    val processed: Int = 0,
    val alive: Int = 0,
    val dead: Int = 0,
    val ratePerSec: Float = 0f,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val skipped: Int = 0,
    val currentBatch: String = ""
)
