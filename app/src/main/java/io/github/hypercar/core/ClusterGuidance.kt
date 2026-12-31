package io.github.hypercar.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import io.github.hypercar.carui.DisplayRect
import io.github.hypercar.navigation.ClusterIcon
import io.github.hypercar.navigation.ClusterTurnInfo
import io.github.hypercar.navigation.NavigationLane
import kotlin.math.hypot

internal class ClusterOverlay(val bitmap: Bitmap, val bounds: DisplayRect, val revision: Long) {
    fun drawOn(canvas: Canvas) = canvas.drawBitmap(bitmap, bounds.x.toFloat(), bounds.y.toFloat(), null)
}

/** Owned by the serial type-111 sampler. GL uploads finish before the next update. */
internal class ClusterGuidance : AutoCloseable {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.BUTT
    }
    private val arrow = Path()
    private val rect = RectF()
    private var previous: ClusterGuidanceKey? = null
    var revision = 0L
        private set
    var banner: ClusterOverlay? = null
        private set
    var compass: ClusterOverlay? = null
        private set
    var lanes: ClusterOverlay? = null
        private set
    var remain: ClusterOverlay? = null
        private set
    var arrive: ClusterOverlay? = null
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

    private fun drop(old: ClusterOverlay?): ClusterOverlay? {
        old?.bitmap?.recycle()
        return null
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
        val day = key.night == false
        val panel = if (day) 0xF0F4F7F9.toInt() else 0xEE141C24.toInt()
        val label = if (day) 0xFF13242C.toInt() else Color.WHITE
        val dim = if (day) 0xFFA9B4BC.toInt() else 0xFF5C6873.toInt()

        if (key.lanesChanged(old)) {
            lanes = if (key.lanes.isEmpty()) drop(lanes) else {
                val box = layout.widgetBounds(ClusterWidget.LANE, key.tune.lanes)
                val bounds = laneStripBounds(box, key.lanes.size)
                render(lanes, bounds) { drawLanes(it, bounds, key.lanes) }
            }
        }
        if (key.bannerChanged(old)) {
            val turn = key.turn
            banner = if (turn == null) drop(banner) else {
                val bounds = layout.widgetBounds(ClusterWidget.TURN, key.tune.turn)
                render(banner, bounds) { drawTurn(it, bounds, turn, panel, label, dim) }
            }
        }
        if (key.tripChanged(old)) {
            val text = key.trip
            remain = if (text?.distance == null && text?.duration == null) drop(remain) else {
                val bounds = layout.widgetBounds(ClusterWidget.REMAIN, key.tune.remain)
                render(remain, bounds) { drawRemain(it, bounds, checkNotNull(text), panel, label) }
            }
            arrive = if (text?.lights == null && text?.arrival == null) drop(arrive) else {
                val bounds = layout.widgetBounds(ClusterWidget.ARRIVE, key.tune.arrive)
                render(arrive, bounds) { drawArrive(it, bounds, checkNotNull(text), panel, label) }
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
                fill.color = panel
                canvas.drawCircle(x, y, radius, fill)
                fill.color = label
                canvas.rotate(key.course.toFloat(), x, y)
                arrow.reset()
                arrow.moveTo(x, y - radius * 0.63f)
                arrow.lineTo(x + radius * 0.38f, y + radius * 0.39f)
                arrow.lineTo(x, y + radius * 0.18f)
                arrow.lineTo(x - radius * 0.38f, y + radius * 0.39f)
                arrow.close()
                canvas.drawPath(arrow, fill)
            }
        }
        previous = key
    }

    private fun drawPanel(canvas: Canvas, b: DisplayRect, color: Int, radius: Float) {
        fill.color = color
        rect.set(b.x.toFloat(), b.y.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        canvas.drawRoundRect(rect, radius, radius, fill)
    }

    private fun baseline(centerY: Float) = centerY - (paint.ascent() + paint.descent()) / 2

    private fun fitText(text: String, size: Float, available: Float, floor: Float = 0f) {
        paint.textSize = size
        val measured = paint.measureText(text)
        if (measured > available && measured > 0f) paint.textSize = maxOf(size * floor, size * available / measured, 1f)
    }

    private fun drawTurn(canvas: Canvas, b: DisplayRect, turn: ClusterTurnInfo, panel: Int, label: Int, dim: Int) {
        val w = b.width.toFloat()
        val h = b.height.toFloat()
        val unit = minOf(h, w / 2.6f)
        drawPanel(canvas, b, panel, unit * 0.16f)
        val pad = unit * 0.1f
        val icon = unit * 0.8f
        val left = b.x + pad
        val top = b.y + (h - icon) / 2
        val saved = canvas.save()
        canvas.translate(left, top)
        canvas.scale(icon / 100f, icon / 100f)
        drawIcon(canvas, turn.icon, label, dim)
        canvas.restoreToCount(saved)

        val textLeft = left + icon + pad
        val available = (b.right - pad - textLeft).coerceAtLeast(1f)
        val distance = turn.meters?.let(::clusterDistance)
        val middle = b.y + h / 2
        paint.color = label
        paint.textAlign = Paint.Align.LEFT
        if (distance != null) {
            paint.typeface = Typeface.DEFAULT_BOLD
            val number = distance.substringBefore(' ')
            val suffix = " " + distance.substringAfter(' ')
            var size = unit * 0.42f
            paint.textSize = size
            val total = paint.measureText(number) + paint.measureText(suffix) * 0.62f
            if (total > available) size *= available / total
            paint.textSize = size
            val y = baseline(if (turn.road.isEmpty()) middle else middle - unit * 0.15f)
            canvas.drawText(number, textLeft, y, paint)
            val offset = paint.measureText(number)
            paint.textSize = size * 0.62f
            canvas.drawText(suffix, textLeft + offset, y, paint)
        }
        paint.typeface = Typeface.DEFAULT
        if (turn.road.isNotEmpty()) {
            fitText(turn.road, unit * (if (distance == null) 0.3f else 0.25f), available, floor = 0.75f)
            val road = TextUtils.ellipsize(turn.road, paint, available, TextUtils.TruncateAt.END).toString()
            canvas.drawText(road, textLeft, baseline(if (distance == null) middle else middle + unit * 0.25f), paint)
        }
    }

    private fun drawLanes(canvas: Canvas, b: DisplayRect, items: List<NavigationLane>) {
        val h = b.height.toFloat()
        val pad = minOf(h * 0.2f, b.width * 0.06f)
        val cell = (b.width - pad * 2) / items.size
        val size = minOf(h * 0.78f, cell * 0.98f).coerceAtLeast(1f)
        drawPanel(canvas, b, 0xF01B6FE0.toInt(), h * 0.2f)
        items.forEachIndexed { index, lane ->
            val x = b.x + pad + cell * index
            if (index > 0) {
                fill.color = 0x55FFFFFF
                val line = maxOf(1f, h * 0.012f)
                canvas.drawRect(x - line, b.y + h * 0.22f, x + line, b.y + h * 0.78f, fill)
            }
            val saved = canvas.save()
            canvas.translate(x + (cell - size) / 2, b.y + (h - size) / 2)
            canvas.scale(size / 100f, size / 100f)
            drawLane(canvas, lane)
            canvas.restoreToCount(saved)
        }
    }

    private fun drawLane(canvas: Canvas, lane: NavigationLane) {
        val bright = Color.WHITE
        val gray = 0xFF9DB9DE.toInt()
        val selected = when {
            !lane.recommended -> emptyList()
            lane.foregroundDirection != null -> laneBranches(lane.foregroundDirection)
            else -> laneBranches(lane.direction)
        }
        val all = (laneBranches(lane.direction) + selected).distinct()
        if (all.isEmpty()) {
            fill.color = if (lane.recommended) bright else gray
            rect.set(30f, 18f, 70f, 82f)
            canvas.drawRoundRect(rect, 8f, 8f, fill)
            return
        }
        val goesLeft = LaneBranch.LEFT in all || LaneBranch.UTURN in all
        val goesRight = LaneBranch.RIGHT in all || LaneBranch.UTURN_RIGHT in all
        val stem = when {
            goesLeft && !goesRight -> 66f
            goesRight && !goesLeft -> 34f
            else -> 50f
        }
        val reach = if (goesLeft && goesRight) 0.8f else 1f
        val thick = if (all.size > 1) 11f else 13f
        for (branch in all) if (branch !in selected) drawBranch(canvas, branch, stem, reach, thick, gray)
        for (branch in all) if (branch in selected) drawBranch(canvas, branch, stem, reach, thick, bright)
    }

    private fun drawBranch(canvas: Canvas, branch: LaneBranch, stem: Float, reach: Float, thick: Float, color: Int) {
        val saved = canvas.save()
        if (branch == LaneBranch.RIGHT || branch == LaneBranch.UTURN_RIGHT) canvas.scale(-1f, 1f, stem, 50f)
        val room = if (branch == LaneBranch.RIGHT || branch == LaneBranch.UTURN_RIGHT) 100f - stem else stem
        val span = minOf(room - 4f, 62f * reach)
        when (branch) {
            LaneBranch.STRAIGHT -> drawArrow(canvas, color, thick, stem, 94f, stem, 6f)
            LaneBranch.LEFT, LaneBranch.RIGHT -> drawArrow(canvas, color, thick, stem, 94f, stem, 42f, stem - span, 42f)
            LaneBranch.UTURN, LaneBranch.UTURN_RIGHT -> {
                val back = stem - minOf(span - 8f, 40f)
                drawUturn(canvas, color, thick, stem, back, 94f, 40f, 86f)
            }
        }
        canvas.restoreToCount(saved)
    }

    /** Polyline ending in a filled head whose tip is the last point. */
    private fun drawArrow(canvas: Canvas, color: Int, thick: Float, vararg points: Float) {
        val n = points.size
        val tipX = points[n - 2]
        val tipY = points[n - 1]
        val dx = tipX - points[n - 4]
        val dy = tipY - points[n - 3]
        val length = hypot(dx, dy).coerceAtLeast(0.01f)
        val ux = dx / length
        val uy = dy / length
        val head = minOf(thick * 2.1f, length * 0.75f)
        val half = thick * 1.35f
        val baseX = tipX - ux * head
        val baseY = tipY - uy * head
        stroke.color = color
        stroke.strokeWidth = thick
        arrow.reset()
        arrow.moveTo(points[0], points[1])
        var i = 2
        while (i < n - 2) {
            arrow.lineTo(points[i], points[i + 1])
            i += 2
        }
        arrow.lineTo(baseX + ux, baseY + uy)
        canvas.drawPath(arrow, stroke)
        drawHead(canvas, color, tipX, tipY, ux, uy, head, half)
    }

    private fun drawHead(canvas: Canvas, color: Int, x: Float, y: Float, ux: Float, uy: Float, head: Float, half: Float) {
        val baseX = x - ux * head
        val baseY = y - uy * head
        fill.color = color
        arrow.reset()
        arrow.moveTo(x, y)
        arrow.lineTo(baseX - uy * half, baseY + ux * half)
        arrow.lineTo(baseX + uy * half, baseY - ux * half)
        arrow.close()
        canvas.drawPath(arrow, fill)
    }

    private fun drawUturn(canvas: Canvas, color: Int, thick: Float, from: Float, to: Float, bottom: Float, bend: Float, tip: Float) {
        val radius = (from - to) / 2
        val head = thick * 1.9f
        stroke.color = color
        stroke.strokeWidth = thick
        arrow.reset()
        arrow.moveTo(from, bottom)
        arrow.lineTo(from, bend)
        rect.set(to, bend - radius, from, bend + radius)
        arrow.arcTo(rect, 0f, -180f, false)
        arrow.lineTo(to, tip - head + 1f)
        canvas.drawPath(arrow, stroke)
        drawHead(canvas, color, to, tip, 0f, 1f, head, thick * 1.3f)
    }

    private fun drawIcon(canvas: Canvas, icon: ClusterIcon, color: Int, dim: Int) {
        val t = 13f
        val mirror = icon == ClusterIcon.RIGHT || icon == ClusterIcon.SLIGHT_RIGHT ||
            icon == ClusterIcon.SHARP_RIGHT || icon == ClusterIcon.KEEP_RIGHT || icon == ClusterIcon.UTURN_RIGHT
        val saved = canvas.save()
        if (mirror) canvas.scale(-1f, 1f, 50f, 50f)
        when (icon) {
            ClusterIcon.STRAIGHT -> drawArrow(canvas, color, 15f, 50f, 94f, 50f, 6f)
            ClusterIcon.LEFT, ClusterIcon.RIGHT -> drawArrow(canvas, color, 15f, 68f, 94f, 68f, 36f, 8f, 36f)
            ClusterIcon.SLIGHT_LEFT, ClusterIcon.SLIGHT_RIGHT -> drawArrow(canvas, color, 15f, 64f, 94f, 64f, 56f, 22f, 12f)
            ClusterIcon.SHARP_LEFT, ClusterIcon.SHARP_RIGHT -> drawArrow(canvas, color, 14f, 74f, 94f, 74f, 22f, 18f, 72f)
            ClusterIcon.KEEP_LEFT, ClusterIcon.KEEP_RIGHT -> {
                drawArrow(canvas, dim, 11f, 54f, 94f, 54f, 62f, 80f, 24f)
                drawArrow(canvas, color, 14f, 54f, 94f, 54f, 62f, 26f, 10f)
            }
            ClusterIcon.UTURN, ClusterIcon.UTURN_RIGHT -> drawUturn(canvas, color, 14f, 72f, 32f, 94f, 36f, 84f)
            ClusterIcon.ROUNDABOUT -> drawRoundabout(canvas, color, dim, t, 0)
            ClusterIcon.ROUNDABOUT_EXIT -> drawRoundabout(canvas, color, dim, t, 1)
            ClusterIcon.ROUNDABOUT_LEFT -> drawRoundabout(canvas, color, dim, t, 2)
            ClusterIcon.ROUNDABOUT_RIGHT -> drawRoundabout(canvas, color, dim, t, 3)
            ClusterIcon.ROUNDABOUT_STRAIGHT -> drawRoundabout(canvas, color, dim, t, 4)
            ClusterIcon.ROUNDABOUT_UTURN -> drawRoundabout(canvas, color, dim, t, 5)
            ClusterIcon.DESTINATION -> {
                fill.color = color
                canvas.drawRect(26f, 10f, 36f, 92f, fill)
                arrow.reset()
                arrow.moveTo(34f, 12f)
                arrow.lineTo(84f, 30f)
                arrow.lineTo(34f, 50f)
                arrow.close()
                canvas.drawPath(arrow, fill)
            }
            ClusterIcon.WAYPOINT -> {
                fill.color = color
                canvas.drawCircle(50f, 38f, 28f, fill)
                arrow.reset()
                arrow.moveTo(27f, 54f)
                arrow.lineTo(50f, 94f)
                arrow.lineTo(73f, 54f)
                arrow.close()
                canvas.drawPath(arrow, fill)
                fill.color = dim
                canvas.drawCircle(50f, 38f, 11f, fill)
            }
            ClusterIcon.SERVICE -> {
                stroke.color = color
                stroke.strokeWidth = 9f
                rect.set(10f, 10f, 90f, 90f)
                canvas.drawRoundRect(rect, 14f, 14f, stroke)
                paint.color = color
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textSize = 58f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText("P", 50f, baseline(50f), paint)
                paint.textAlign = Paint.Align.LEFT
            }
            ClusterIcon.TOLL -> {
                fill.color = color
                canvas.drawRect(6f, 16f, 94f, 32f, fill)
                canvas.drawRect(14f, 30f, 28f, 90f, fill)
                canvas.drawRect(72f, 30f, 86f, 90f, fill)
                drawArrow(canvas, color, 10f, 50f, 92f, 50f, 42f)
            }
            ClusterIcon.TUNNEL -> {
                stroke.color = color
                stroke.strokeWidth = 12f
                arrow.reset()
                arrow.moveTo(14f, 90f)
                arrow.lineTo(14f, 50f)
                rect.set(14f, 14f, 86f, 86f)
                arrow.arcTo(rect, 180f, 180f, false)
                arrow.lineTo(86f, 90f)
                canvas.drawPath(arrow, stroke)
                fill.color = color
                canvas.drawRect(46f, 50f, 54f, 66f, fill)
                canvas.drawRect(45f, 74f, 55f, 92f, fill)
            }
            ClusterIcon.GENERIC -> {
                fill.color = color
                arrow.reset()
                arrow.moveTo(50f, 10f)
                arrow.lineTo(84f, 88f)
                arrow.lineTo(50f, 70f)
                arrow.lineTo(16f, 88f)
                arrow.close()
                canvas.drawPath(arrow, fill)
            }
        }
        canvas.restoreToCount(saved)
    }

    private fun drawRoundabout(canvas: Canvas, color: Int, dim: Int, t: Float, kind: Int) {
        val cx = 50f
        val cy = if (kind == 4) 56f else 50f
        val r = 19f
        stroke.color = dim
        stroke.strokeWidth = t - 3f
        canvas.drawCircle(cx, cy, r, stroke)
        val sweep = when (kind) { 1 -> -120f; 2 -> -270f; 3 -> -90f; 4 -> -180f; 5 -> -290f; else -> -200f }
        val start = 90f
        stroke.color = color
        stroke.strokeWidth = t - 2f
        arrow.reset()
        arrow.moveTo(cx, 98f)
        arrow.lineTo(cx, cy + r)
        rect.set(cx - r, cy - r, cx + r, cy + r)
        arrow.arcTo(rect, start, sweep, false)
        canvas.drawPath(arrow, stroke)
        when (kind) {
            1 -> drawArrow(canvas, color, t - 2f, cx + r * 0.8f, cy - r * 0.45f, 94f, 14f)
            2 -> drawArrow(canvas, color, t - 2f, cx - r + 4f, cy, 2f, cy)
            3 -> drawArrow(canvas, color, t - 2f, cx + r - 4f, cy, 98f, cy)
            4 -> drawArrow(canvas, color, t - 2f, cx, cy - r + 4f, cx, 2f)
            5 -> drawArrow(canvas, color, t - 2f, cx - r * 0.94f, cy + r * 0.3f, cx - r - 6f, 96f)
            else -> drawHead(canvas, color, cx - 26f, cy - r + 12f, -0.9f, 0.44f, 24f, 15f)
        }
    }

    private class TripItem(val text: String, val light: Boolean = false)

    private fun drawRemain(canvas: Canvas, b: DisplayRect, text: ClusterTripText, panel: Int, label: Int) {
        drawStack(canvas, b, listOfNotNull(text.distance?.let { TripItem(it) }, text.duration?.let { TripItem(it) }),
            panel, label)
    }

    private fun drawArrive(canvas: Canvas, b: DisplayRect, text: ClusterTripText, panel: Int, label: Int) {
        drawStack(canvas, b, listOfNotNull(
            text.lights?.let { TripItem(clusterLights(it), light = true) },
            text.arrival?.let { TripItem(it) },
        ), panel, label)
    }

    private fun drawStack(canvas: Canvas, b: DisplayRect, items: List<TripItem>, panel: Int, label: Int) {
        if (items.isEmpty()) return
        drawPanel(canvas, b, panel, minOf(b.height * 0.22f, 24f))
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        val row = b.height.toFloat() / items.size
        items.forEachIndexed { index, item ->
            val centerY = b.y + row * (index + 0.5f)
            val icon = if (item.light) row * 0.42f else 0f
            fitText(item.text, row * 0.42f, (b.width * 0.88f - icon).coerceAtLeast(1f), floor = 0.7f)
            val textWidth = paint.measureText(item.text)
            val total = textWidth + icon
            var x = b.x + (b.width - total) / 2
            if (item.light) {
                drawLight(canvas, x + icon * 0.4f, centerY, paint.textSize)
                x += icon
            }
            paint.color = label
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(item.text, x, baseline(centerY), paint)
            paint.textAlign = Paint.Align.CENTER
        }
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = Typeface.DEFAULT
    }

    private fun drawLight(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val halfW = size * 0.24f
        val halfH = size * 0.56f
        fill.color = 0xFF3A434C.toInt()
        rect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        canvas.drawRoundRect(rect, halfW * 0.6f, halfW * 0.6f, fill)
        val r = size * 0.14f
        fill.color = 0xFFFF4D4F.toInt()
        canvas.drawCircle(cx, cy - size * 0.33f, r, fill)
        fill.color = 0xFFFFC53D.toInt()
        canvas.drawCircle(cx, cy, r, fill)
        fill.color = 0xFF3DDC84.toInt()
        canvas.drawCircle(cx, cy + size * 0.33f, r, fill)
    }

    override fun close() {
        banner?.bitmap?.recycle()
        compass?.bitmap?.recycle()
        lanes?.bitmap?.recycle()
        remain?.bitmap?.recycle()
        arrive?.bitmap?.recycle()
        banner = null
        compass = null
        lanes = null
        remain = null
        arrive = null
        previous = null
    }
}
