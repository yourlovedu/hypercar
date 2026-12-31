package io.github.hypercar.core

import io.github.hypercar.carui.DisplayRect
import io.github.hypercar.settings.SettingsStore
import kotlin.math.roundToInt

internal enum class ClusterWidget(val key: String, val defaultWidth: Int, val defaultHeight: Int) {
    TURN("turn", 420, 130),
    LANE("lane", 480, 84),
    REMAIN("remain", 300, 100),
    ARRIVE("arrive", 300, 100),
}

internal data class ClusterOverlayTune(
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
) {
    fun widthFor(widget: ClusterWidget) = if (width > 0) width else widget.defaultWidth
    fun heightFor(widget: ClusterWidget) = if (height > 0) height else widget.defaultHeight
}

/** User adjustments applied after the 740 fill layout. Defaults keep the official crop. */
internal data class ClusterMapTune(
    val fullDisplay: Boolean = false,
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val zoomPercent: Int = 100,
    val lanes: ClusterOverlayTune = ClusterOverlayTune(),
    val turn: ClusterOverlayTune = ClusterOverlayTune(),
    val remain: ClusterOverlayTune = ClusterOverlayTune(),
    val arrive: ClusterOverlayTune = ClusterOverlayTune(offsetX = 312),
) {
    val usesSourceFit: Boolean
        get() = fullDisplay || offsetX != 0 || offsetY != 0 || zoomPercent != 100

    fun widget(widget: ClusterWidget) = when (widget) {
        ClusterWidget.TURN -> turn
        ClusterWidget.LANE -> lanes
        ClusterWidget.REMAIN -> remain
        ClusterWidget.ARRIVE -> arrive
    }

    companion object {
        val DEFAULT = ClusterMapTune()
        const val OFFSET_LIMIT = 1000
        const val OFFSET_STEP = 10
        const val WIDTH_MIN = 80
        const val WIDTH_MAX = 1600
        const val HEIGHT_MIN = 32
        const val HEIGHT_MAX = 600

        fun current(): ClusterMapTune = ClusterMapTune(
            fullDisplay = SettingsStore.clusterFullDisplay,
            offsetX = SettingsStore.clusterOffsetX,
            offsetY = SettingsStore.clusterOffsetY,
            zoomPercent = SettingsStore.clusterZoomPercent,
            lanes = SettingsStore.clusterWidget(ClusterWidget.LANE),
            turn = SettingsStore.clusterWidget(ClusterWidget.TURN),
            remain = SettingsStore.clusterWidget(ClusterWidget.REMAIN),
            arrive = SettingsStore.clusterWidget(ClusterWidget.ARRIVE),
        )

        /** Accepts typed integers, including full-width minus signs, and clamps to the range. */
        fun parseInput(text: String, min: Int, max: Int): Int? {
            val clean = text.trim().replace('－', '-').replace('−', '-').replace('—', '-').removeSuffix("%").trim()
            val value = clean.toLongOrNull() ?: return null
            return value.coerceIn(min.toLong(), max.toLong()).toInt()
        }
    }
}

/** Default anchors match the 740 build so saved offsets keep their meaning. Lanes anchor on the right. */
internal fun ClusterMapLayout.widgetBounds(widget: ClusterWidget, tune: ClusterOverlayTune): DisplayRect {
    val width = tune.widthFor(widget)
    val height = tune.heightFor(widget)
    val top = if (safe.bottom < view.bottom) bannerTop.toInt() else safe.y
    return when (widget) {
        ClusterWidget.TURN -> DisplayRect(safe.x + tune.offsetX, top + tune.offsetY, width, height)
        ClusterWidget.LANE -> DisplayRect(safe.right - width + tune.offsetX, top + tune.offsetY, width, height)
        ClusterWidget.REMAIN, ClusterWidget.ARRIVE ->
            DisplayRect(safe.x + tune.offsetX, safe.bottom - height + tune.offsetY, width, height)
    }
}

/** The lane strip hugs its content and keeps the configured right edge fixed. */
internal fun laneStripBounds(box: DisplayRect, count: Int): DisplayRect {
    if (count <= 0) return box
    val padding = box.height * 0.2f
    val wanted = (count * box.height * 0.78f + padding * 2).roundToInt().coerceIn(1, box.width)
    return DisplayRect(box.right - wanted, box.y, wanted, box.height)
}

/** Converts a 740-era scale into pixels. Untouched lanes start below the turn card. */
internal fun legacyWidgetTune(widget: ClusterWidget, x: Int, y: Int, scale: Int, touched: Boolean): ClusterOverlayTune {
    val percent = scale.coerceIn(50, 200)
    // A moved 740 lane strip was anchored on the left of the 612 px safe area.
    val baseWidth = if (widget == ClusterWidget.LANE && touched) 612 else widget.defaultWidth
    val width = (baseWidth * percent / 100f).roundToInt().coerceIn(ClusterMapTune.WIDTH_MIN, ClusterMapTune.WIDTH_MAX)
    val height = (widget.defaultHeight * percent / 100f).roundToInt().coerceIn(ClusterMapTune.HEIGHT_MIN, ClusterMapTune.HEIGHT_MAX)
    val startY = if (widget == ClusterWidget.LANE && !touched) ClusterWidget.TURN.defaultHeight + 10 else y
    val startX = if (widget == ClusterWidget.LANE && touched) x + width - 612 else x
    return ClusterOverlayTune(startX.coerceIn(-ClusterMapTune.OFFSET_LIMIT, ClusterMapTune.OFFSET_LIMIT),
        startY.coerceIn(-ClusterMapTune.OFFSET_LIMIT, ClusterMapTune.OFFSET_LIMIT), width, height)
}
