package io.github.hypercar.core

import java.util.Locale

/** Bilingual labels for the custom instrument features. */
internal fun ct(zh: String, en: String): String =
    if (Locale.getDefault().language == "zh") zh else en

internal fun clusterDistance(meters: Long): String {
    val value = meters.coerceAtLeast(0)
    return if (value < 1000) "$value m" else String.format(Locale.US, "%.1f km", value / 1000.0)
}

internal fun clusterDuration(seconds: Long): String {
    val minutes = ((seconds.coerceAtLeast(0) + 59) / 60).coerceAtLeast(1)
    return if (minutes >= 60) ct("${minutes / 60}小时${minutes % 60}分钟", "${minutes / 60}h ${minutes % 60}m")
    else ct("${minutes}分钟", "$minutes min")
}

internal fun clusterArrival(time: String) = ct("${time}到达", "ETA $time")

internal fun clusterLights(count: Int) = ct("${count}个红绿灯", "$count lights")

internal fun clusterArrivalClock(time: String) = time

internal enum class LaneBranch { STRAIGHT, LEFT, RIGHT, UTURN, UTURN_RIGHT }

internal fun laneBranches(action: Int): List<LaneBranch> = when (action) {
    0 -> listOf(LaneBranch.STRAIGHT)
    1 -> listOf(LaneBranch.LEFT)
    2 -> listOf(LaneBranch.STRAIGHT, LaneBranch.LEFT)
    3 -> listOf(LaneBranch.RIGHT)
    4 -> listOf(LaneBranch.STRAIGHT, LaneBranch.RIGHT)
    5 -> listOf(LaneBranch.UTURN)
    6 -> listOf(LaneBranch.LEFT, LaneBranch.RIGHT)
    7 -> listOf(LaneBranch.STRAIGHT, LaneBranch.LEFT, LaneBranch.RIGHT)
    8 -> listOf(LaneBranch.UTURN_RIGHT)
    9 -> listOf(LaneBranch.STRAIGHT, LaneBranch.UTURN)
    10 -> listOf(LaneBranch.STRAIGHT, LaneBranch.UTURN_RIGHT)
    11 -> listOf(LaneBranch.LEFT, LaneBranch.UTURN)
    12 -> listOf(LaneBranch.RIGHT, LaneBranch.UTURN_RIGHT)
    16 -> listOf(LaneBranch.STRAIGHT, LaneBranch.LEFT, LaneBranch.UTURN)
    17 -> listOf(LaneBranch.RIGHT, LaneBranch.UTURN)
    18 -> listOf(LaneBranch.LEFT, LaneBranch.RIGHT, LaneBranch.UTURN)
    19 -> listOf(LaneBranch.STRAIGHT, LaneBranch.RIGHT, LaneBranch.UTURN)
    20 -> listOf(LaneBranch.LEFT, LaneBranch.UTURN_RIGHT)
    else -> emptyList()
}

internal data class TripLayout(val rows: Int, val textSize: Float)

/** [measure] returns the width of each item at a 100 px text size. */
internal fun tripLayout(width: Int, height: Int, itemWidths: List<Float>, gap: Float): TripLayout {
    if (itemWidths.isEmpty()) return TripLayout(1, 0f)
    val available = width * 0.92f
    fun rowWidth(items: List<Float>) = items.sum() + gap * (items.size - 1).coerceAtLeast(0)
    fun fit(widest: Float, limit: Float) = minOf(limit, available * 100f / widest.coerceAtLeast(1f))
    val single = fit(rowWidth(itemWidths), height * 0.42f)
    if (itemWidths.size < 2) return TripLayout(1, single)
    val split = (itemWidths.size + 1) / 2
    val widest = maxOf(rowWidth(itemWidths.take(split)), rowWidth(itemWidths.drop(split)))
    val double = fit(widest, height * 0.30f)
    return if (double > single * 1.15f) TripLayout(2, double) else TripLayout(1, single)
}
