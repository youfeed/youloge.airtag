package com.youloge.airtag.location

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 待入库的原始点位。刻意不依赖 Android 框架，便于在 JVM 单元测试中验证业务规则。
 */
data class PointSample(
    val lat: Double,
    val lng: Double,
    val alt: Double? = null,
    val speed: Float? = null,
    val accuracy: Float,
    val located: Long,
    val source: String,
)

/** 上一条已入库的有效点位，用于去重判断。 */
data class LastPoint(val lat: Double, val lng: Double, val located: Long)

enum class FilterResult {
    ACCEPT,
    REJECT_ACCURACY,
    REJECT_DUPLICATE,
}

/**
 * AGENTS.md 点位入库规则：
 * - accuracy > 100m 直接丢弃
 * - 与上一条有效点距离 >= 20m 保存
 * - 距离很近但间隔 >= 90s 强制保存，避免轨迹断线
 */
object PointFilter {
    const val MAX_ACCURACY_METERS: Float = 100f
    const val MIN_DISTANCE_METERS: Double = 20.0
    const val TIME_FALLBACK_MS: Long = 90_000L

    private const val EARTH_RADIUS_METERS = 6_371_000.0

    fun evaluate(sample: PointSample, last: LastPoint?): FilterResult {
        if (sample.accuracy > MAX_ACCURACY_METERS) return FilterResult.REJECT_ACCURACY
        if (last == null) return FilterResult.ACCEPT

        val distance = distanceMeters(sample.lat, sample.lng, last.lat, last.lng)
        if (distance >= MIN_DISTANCE_METERS) return FilterResult.ACCEPT
        if (sample.located - last.located >= TIME_FALLBACK_MS) return FilterResult.ACCEPT
        return FilterResult.REJECT_DUPLICATE
    }

    /** Haversine 球面距离，单位米。 */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val sinLat = sin(dLat / 2.0)
        val sinLng = sin(dLng / 2.0)
        val a = (sinLat * sinLat) +
            (cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sinLng * sinLng)
        val clamped = a.coerceIn(0.0, 1.0)
        return 2.0 * EARTH_RADIUS_METERS * atan2(sqrt(clamped), sqrt(1.0 - clamped))
    }
}
