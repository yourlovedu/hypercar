package io.github.hypercar.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.text.TextPaint
import android.text.TextUtils
import io.github.hypercar.carui.DisplayRect
import io.github.hypercar.navigation.NavigationLane
import kotlin.math.roundToInt

internal class ClusterOverlay(val bitmap: Bitmap, val bounds: DisplayRect, val revision: Long) {
    fun drawOn(canvas: Canvas) = canvas.drawBitmap(bitmap, bounds.x.toFloat(), bounds.y.toFloat(), null)
}

/** Owned by the serial type-111 sampler. GL uploads finish before the next update. */
internal class ClusterGuidance : AutoCloseable {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()
    private var previous: ClusterGuidanceKey? = null
    var revision = 0L
        private set
    var banner: ClusterOverlay? = null
        private set
    var compass: ClusterOverlay? = null
        private set
    var lanes: ClusterOverlay? = null
        private set
    var trip: ClusterOverlay? = null
        private set

    private inline fun render(old: ClusterOverlay?, bounds: DisplayRect, draw: (Canvas) -> Unit): ClusterOverlay {
        val bitmap = old?.bitmap?.takeIf { it.width == bounds.width && it.height == bounds.height }
            ?: run {
                old?.bitmap?.recycle()
                Bitmap.createBitmap(bounds.width, bounds.height, Bitmap.Config.ARGB_8888).apply {
                    density = Bitmap.DENSITY_NONE
                }
            }
        bitmap.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bitmap)
        canvas.translate(-bounds.x.toFloat(), -bounds.y.toFloat())
        draw(canvas)
        return ClusterOverlay(bitmap, bounds, revision)
    }

    fun update(incoming: ClusterGuidanceKey?) {
        val key = incoming?.takeIf { it.layout.showGuidanceOverlay }
        val old = previous
        if (key == old) return
        revision++
        if (key == null) {
            close()
            return
        }
        val layout = key.layout
        val panel = if (key.night == false) 0xEAF4F7F9.toInt() else 0xEA10232B.toInt()
        val label = if (key.night == false) 0xFF13242C.toInt() else Color.WHITE
        if (key.lanesChanged(old)) {
            lanes = key.lanes.takeIf { it.isNotEmpty() }?.let { items ->
                val bounds = overlayBounds(layout.safe.x, layout.bannerTop.toInt(), layout.safe.width,
                    layout.bannerHeight.roundToInt().coerceAtLeast(1), key.tune.lanes)
                render(lanes, bounds) { canvas ->
                    paint.color = panel
                    canvas.drawRect(bounds.x.toFloat(), bounds.y.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), paint)
                    val count = items.size.coerceAtLeast(1)
                    val cell = bounds.width.toFloat() / count
                    paint.textAlign = Paint.Align.CENTER
                    paint.textSize = (bounds.height * if (count > 6) 0.42f else 0.55f).coerceAtLeast(10f)
                    val baseline = bounds.y + bounds.height * 0.5f - (paint.ascent() + paint.descent()) / 2
                    items.forEachIndexed { index, lane ->
                        paint.color = if (lane.recommended) 0xFF1F8A4C.toInt() else label
                        paint.alpha = if (lane.recommended) 255 else 140
                        canvas.drawText(laneSymbol(lane.foregroundDirection ?: lane.direction),
                            bounds.x + cell * (index + 0.5f), baseline, paint)
                    }
                    paint.alpha = 255
                    paint.textAlign = Paint.Align.LEFT
                }
            } ?: run {
                lanes?.bitmap?.recycle()
                null
            }
        }
        if (key.bannerChanged(old)) {
            val height = (layout.bannerHeight * 1.7f).roundToInt().coerceAtLeast(1)
            val bounds = overlayBounds(layout.safe.x, layout.bannerTop.toInt(), layout.safe.width, height, key.tune.turn)
            banner = render(banner, bounds) { canvas ->
                paint.color = panel
                canvas.drawRect(bounds.x.toFloat(), bounds.y.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), paint)
                val padding = bounds.height * 0.08f
                paint.color = label
                paint.textSize = bounds.height * 0.38f
                val first = listOfNotNull(key.arrow.takeIf { it.isNotEmpty() }, key.distance).joinToString("  ")
                val firstBaseline = bounds.y + bounds.height * 0.38f - (paint.ascent() + paint.descent()) / 2
                canvas.drawText(first, bounds.x + padding, firstBaseline, paint)
                paint.textSize = bounds.height * 0.28f
                val road = TextUtils.ellipsize(key.road, paint, bounds.width - padding * 2, TextUtils.TruncateAt.END)
                val secondBaseline = bounds.y + bounds.height * 0.74f - (paint.ascent() + paint.descent()) / 2
                canvas.drawText(road.toString(), bounds.x + padding, secondBaseline, paint)
            }
        }
        if (key.tripChanged(old)) {
            trip = key.trip?.let { text ->
                val height = layout.bannerHeight.roundToInt().coerceAtLeast(1)
                val top = layout.safe.bottom - height
                val bounds = overlayBounds(layout.safe.x, top, layout.safe.width, height, key.tune.trip)
                render(trip, bounds) { canvas ->
                    paint.color = panel
                    canvas.drawRect(bounds.x.toFloat(), bounds.y.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), paint)
                    paint.color = label
                    paint.textAlign = Paint.Align.CENTER
                    paint.textSize = bounds.height * 0.42f
                    val baseline = bounds.y + bounds.height * 0.5f - (paint.ascent() + paint.descent()) / 2
                    canvas.drawText(text, bounds.x + bounds.width / 2f, baseline, paint)
                    paint.textAlign = Paint.Align.LEFT
                }
            } ?: run {
                trip?.bitmap?.recycle()
                null
            }
        }
        if (key.course == null) {
            compass?.bitmap?.recycle()
            compass = null
        } else if (key.compassChanged(old)) {
            compass = render(compass, checkNotNull(layout.compassBounds())) { canvas ->
                val radius = layout.compassRadius
                val x = layout.safe.right - radius * 1.25f
                val y = layout.compassY
                paint.color = panel
                canvas.drawCircle(x, y, radius, paint)
                paint.color = label
                canvas.rotate(key.course.toFloat(), x, y)
                arrow.reset()
                arrow.moveTo(x, y - radius * 0.63f)
                arrow.lineTo(x + radius * 0.38f, y + radius * 0.39f)
                arrow.lineTo(x, y + radius * 0.18f)
                arrow.lineTo(x - radius * 0.38f, y + radius * 0.39f)
                arrow.close()
                canvas.drawPath(arrow, paint)
            }
        }
        previous = key
    }

    private fun overlayBounds(x: Int, y: Int, width: Int, height: Int, tune: ClusterOverlayTune): DisplayRect {
        val scale = tune.scalePercent / 100f
        return DisplayRect(
            x + tune.offsetX,
            y + tune.offsetY,
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
        )
    }

    override fun close() {
        banner?.bitmap?.recycle()
        compass?.bitmap?.recycle()
        lanes?.bitmap?.recycle()
        trip?.bitmap?.recycle()
        banner = null
        compass = null
        lanes = null
        trip = null
        previous = null
    }
}

private fun laneSymbol(action: Int): String = when (action) {
    0 -> "↑"; 1 -> "↰"; 2 -> "↰↑"; 3 -> "↱"; 4 -> "↑↱"; 5 -> "↶"
    6 -> "↰↱"; 7 -> "↰↑↱"; 8 -> "↷"; 9 -> "↑↶"; 10 -> "↑↷"; 11 -> "↰↶"; 12 -> "↱↷"
    else -> "·"
}
