package io.github.hypercar.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Per-bridge counters written by the forwarding thread and read once a second. */
internal class MapForwardStats {
    class Window(val source: Int, val forwarded: Int, val merged: Int, val medianMs: Int, val maxMs: Int,
                 val queueMs: Float, val swapMs: Float, val lockMs: Float)

    private var source = 0
    private var forwarded = 0
    private var merged = 0
    private var lastAt = 0L
    private val intervals = IntArray(256)
    private var intervalCount = 0
    private var maxInterval = 0
    private var queueNs = 0L
    private var swapNs = 0L
    private var lockNs = 0L
    private var lockCount = 0

    @Synchronized fun source(atNs: Long, coalesced: Boolean, waitedNs: Long) {
        source++
        if (coalesced) merged++
        if (lastAt != 0L && atNs >= lastAt) {
            val ms = ((atNs - lastAt) / 1_000_000L).coerceAtMost(600_000L).toInt()
            if (intervalCount < intervals.size) intervals[intervalCount++] = ms
            maxInterval = maxOf(maxInterval, ms)
        }
        lastAt = atNs
        lock(waitedNs)
    }

    @Synchronized fun forwarded(queuedNs: Long, swappedNs: Long) {
        forwarded++
        queueNs += queuedNs.coerceAtLeast(0)
        swapNs += swappedNs.coerceAtLeast(0)
    }

    @Synchronized fun lock(waitedNs: Long) {
        lockNs += waitedNs.coerceAtLeast(0)
        lockCount++
    }

    @Synchronized fun take(): Window {
        val sorted = intervals.copyOf(intervalCount).also { it.sort() }
        val window = Window(source, forwarded, merged,
            if (sorted.isEmpty()) 0 else sorted[sorted.size / 2], maxInterval,
            if (forwarded == 0) 0f else queueNs / 1e6f / forwarded,
            if (forwarded == 0) 0f else swapNs / 1e6f / forwarded,
            if (lockCount == 0) 0f else lockNs / 1e6f / lockCount)
        source = 0; forwarded = 0; merged = 0; intervalCount = 0; maxInterval = 0
        queueNs = 0; swapNs = 0; lockNs = 0; lockCount = 0
        return window
    }
}

/** Encoder-side counters. Totals last for the encoder's lifetime. */
internal class ClusterFrameMeter {
    class Window(val encoded: Int, val waitMs: Float, val captureMs: Float, val composeMs: Float,
                 val codecMs: Float, val busyMs: Float)

    private val sums = LongArray(5)
    @Volatile var encoded = 0
    @Volatile var skipped = 0L
    @Volatile var timeouts = 0L
    @Volatile var dropped = 0L
    @Volatile var fallbacks = 0L
    @Volatile var repeats = 0L
    private var mergedTotal = 0L
    private var nativeTotal = 0L

    @Synchronized fun add(stage: Int, ns: Long) { sums[stage] += ns.coerceAtLeast(0) }
    fun merged(n: Int): Long { mergedTotal += n; return mergedTotal }
    fun nativeDrops(n: Long): Long { nativeTotal += n; return nativeTotal }

    @Synchronized fun take(): Window {
        val ms = sums.map { it / 1e6f }
        val window = Window(encoded, ms[WAIT], ms[CAPTURE], ms[COMPOSE], ms[CODEC], ms[BUSY])
        sums.fill(0)
        encoded = 0
        return window
    }

    companion object {
        const val WAIT = 0
        const val CAPTURE = 1
        const val COMPOSE = 2
        const val CODEC = 3
        const val BUSY = 4
    }
}

internal enum class ClusterActivity(val tag: String) { IDLE("idle"), DRAG("drag"), DRIVE("drive") }

internal data class ClusterFrameStats(
    val targetFps: Int,
    val sourceFps: Float?,
    val forwardFps: Float?,
    val encodedFps: Float,
    val sentFps: Float,
    val feedbackFps: Float?,
    val medianMs: Int,
    val maxMs: Int,
    val skipped: Long,
    val waitMs: Float,
    val captureMs: Float,
    val composeMs: Float,
    val codecMs: Float,
    val sendMs: Float,
    val paceMs: Float,
    val gapMs: Float,
    val queueMs: Float,
    val swapMs: Float,
    val lockMs: Float,
    val timeouts: Long,
    val dropped: Long,
    val fallbacks: Long,
    val repeats: Long,
    val fullscreen: Boolean,
    val navigating: Boolean,
    val moving: Boolean?,
    val dragging: Boolean,
    val refreshHz: Float?,
    val thermal: Int?,
    val powerSave: Boolean?,
) {
    val activity get() = when {
        dragging -> ClusterActivity.DRAG
        moving == true -> ClusterActivity.DRIVE
        else -> ClusterActivity.IDLE
    }
}

internal enum class ClusterBottleneck { OK, SOURCE, FORWARD, CAPTURE, COMPOSE, CODEC, SEND, PACE, DROPS, OTHER }

internal fun clusterBottleneck(s: ClusterFrameStats): ClusterBottleneck {
    val target = s.targetFps.toFloat()
    if (s.sentFps >= target * 0.85f) return ClusterBottleneck.OK
    val source = s.sourceFps
    val forward = s.forwardFps
    if (source != null && forward != null && source > 3f && forward < source * 0.7f) return ClusterBottleneck.FORWARD
    if (s.encodedFps > 3f && s.sentFps < s.encodedFps * 0.7f) return ClusterBottleneck.DROPS
    val stages = listOf(ClusterBottleneck.SOURCE to s.waitMs, ClusterBottleneck.CAPTURE to s.captureMs,
        ClusterBottleneck.COMPOSE to s.composeMs, ClusterBottleneck.CODEC to s.codecMs,
        ClusterBottleneck.SEND to s.sendMs, ClusterBottleneck.PACE to s.paceMs, ClusterBottleneck.OTHER to s.gapMs)
    val top = stages.maxBy { it.second }
    if (top.first == ClusterBottleneck.SOURCE && s.queueMs + s.swapMs + s.lockMs > s.waitMs * 0.5f) return ClusterBottleneck.FORWARD
    return if (top.second <= 0f) ClusterBottleneck.OTHER else top.first
}

internal fun ClusterBottleneck.label(): String = when (this) {
    ClusterBottleneck.OK -> ct("帧率接近目标", "Frame rate is near target")
    ClusterBottleneck.SOURCE -> ct("瓶颈在地图来源出帧", "Limited by map source frames")
    ClusterBottleneck.FORWARD -> ct("瓶颈在转发到中控", "Limited by forwarding to the main screen")
    ClusterBottleneck.CAPTURE -> ct("瓶颈在仪表取图", "Limited by cluster capture")
    ClusterBottleneck.COMPOSE -> ct("瓶颈在仪表合成", "Limited by cluster composition")
    ClusterBottleneck.CODEC -> ct("瓶颈在仪表编码", "Limited by cluster encoding")
    ClusterBottleneck.SEND -> ct("瓶颈在网络发送", "Limited by network sending")
    ClusterBottleneck.PACE -> ct("受仪表限帧控制", "Held by cluster pacing")
    ClusterBottleneck.DROPS -> ct("瓶颈在发送前丢帧", "Frames dropped before sending")
    ClusterBottleneck.OTHER -> ct("瓶颈在帧间空档", "Time lost between frames")
}

internal fun one(value: Float) = String.format(Locale.US, "%.1f", value)

internal data class ClusterScenario(
    val fullscreen: Boolean, val activity: ClusterActivity, val seconds: Int,
    val sourceAvg: Float, val sourcePeak: Float, val clusterAvg: Float, val clusterPeak: Float,
)

internal class ClusterScenarioBook {
    private class Entry {
        var seconds = 0
        var source = 0f; var sourcePeak = 0f; var cluster = 0f; var clusterPeak = 0f
    }
    private val entries = linkedMapOf<Pair<Boolean, ClusterActivity>, Entry>()
    var peakSource = 0f
        private set
    var peakCluster = 0f
        private set

    fun add(s: ClusterFrameStats) {
        val source = s.sourceFps ?: 0f
        val e = entries.getOrPut(s.fullscreen to s.activity) { Entry() }
        e.seconds++
        e.source += source
        e.cluster += s.encodedFps
        e.sourcePeak = maxOf(e.sourcePeak, source)
        e.clusterPeak = maxOf(e.clusterPeak, s.encodedFps)
        peakSource = maxOf(peakSource, source)
        peakCluster = maxOf(peakCluster, s.encodedFps)
    }

    fun list() = entries.entries.sortedWith(compareBy({ it.key.first }, { it.key.second.ordinal })).map { (k, e) ->
        ClusterScenario(k.first, k.second, e.seconds, e.source / e.seconds, e.sourcePeak, e.cluster / e.seconds, e.clusterPeak)
    }
}

internal object ClusterDiagnostics {
    data class Report(val live: ClusterFrameStats, val peakSource: Float, val peakCluster: Float,
                      val scenarios: List<ClusterScenario>)

    private val mutable = MutableStateFlow<Report?>(null)
    val report: StateFlow<Report?> = mutable.asStateFlow()
    private var session: Long? = null
    private var book = ClusterScenarioBook()
    @Volatile private var lastTouchNs = 0L

    fun touched() { lastTouchNs = System.nanoTime() }
    fun dragging() = lastTouchNs != 0L && System.nanoTime() - lastTouchNs < 1_500_000_000L

    @Synchronized fun begin(id: Long) {
        if (session == id) return
        session = id
        book = ClusterScenarioBook()
        mutable.value = null
    }

    @Synchronized fun add(stats: ClusterFrameStats): Report {
        book.add(stats)
        return Report(stats, book.peakSource, book.peakCluster, book.list()).also { mutable.value = it }
    }

    fun logLine(r: Report): String {
        val s = r.live
        fun f(v: Float?) = v?.let(::one) ?: "none"
        return "CLUSTER-DIAG: target=${s.targetFps} fps src=${f(s.sourceFps)} fwd=${f(s.forwardFps)} enc=${one(s.encodedFps)} " +
            "sent=${one(s.sentFps)} rx=${f(s.feedbackFps)} peak=${one(r.peakSource)}/${one(r.peakCluster)} " +
            "interval=${s.medianMs}/${s.maxMs}ms skipped=${s.skipped} " +
            "fwd_ms queue=${one(s.queueMs)} swap=${one(s.swapMs)} lock=${one(s.lockMs)} " +
            "frame_ms wait=${one(s.waitMs)} capture=${one(s.captureMs)} compose=${one(s.composeMs)} codec=${one(s.codecMs)} " +
            "send=${one(s.sendMs)} pace=${one(s.paceMs)} gap=${one(s.gapMs)} " +
            "timeouts=${s.timeouts} dropped=${s.dropped} fallback=${s.fallbacks} repeats=${s.repeats} " +
            "mode=${if (s.fullscreen) "full" else "card"} nav=${s.navigating} moving=${s.moving ?: "unknown"} drag=${s.dragging} " +
            "hz=${f(s.refreshHz)} thermal=${s.thermal ?: "unknown"} saver=${s.powerSave ?: "unknown"} " +
            "verdict=${clusterBottleneck(s).name}"
    }

    fun scenarioLine(r: Report) = "CLUSTER-SCENES: " + r.scenarios.joinToString(" ") {
        "${if (it.fullscreen) "full" else "card"}_${it.activity.tag}=${it.seconds}s,src ${one(it.sourceAvg)}/${one(it.sourcePeak)}," +
            "enc ${one(it.clusterAvg)}/${one(it.clusterPeak)}"
    }
}
