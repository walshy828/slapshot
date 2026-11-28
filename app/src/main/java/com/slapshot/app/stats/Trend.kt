package com.slapshot.app.stats

enum class TrendDirection(val label: String) {
    IMPROVING("Improving"),
    FLAT("Holding steady"),
    DECLINING("Declining"),
    NOT_ENOUGH_DATA("Need more sessions"),
}

/**
 * Compares the average of the earlier half with the later half of a chronological series
 * (middle element ignored when odd). Requires at least 3 points.
 */
fun trendOf(values: List<Double>, threshold: Double = 0.3): TrendDirection {
    if (values.size < 3) return TrendDirection.NOT_ENOUGH_DATA
    val half = values.size / 2
    val delta = values.takeLast(half).average() - values.take(half).average()
    return when {
        delta > threshold -> TrendDirection.IMPROVING
        delta < -threshold -> TrendDirection.DECLINING
        else -> TrendDirection.FLAT
    }
}
