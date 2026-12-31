package io.github.hypercar.core

import io.github.hypercar.carui.DisplayRect
import org.junit.Assert.*
import org.junit.Test

class ClusterWidgetsTest {
    private val layout = ClusterMapLayout(DisplayRect(0, 0, 1920, 900), DisplayRect(514, 192, 612, 526))

    private fun stats(source: Float, out: Float, wait: Float = 0f, codec: Float = 0f, drag: Boolean = false) =
        ClusterFrameStats(30, source, source, out, out, null, 0, 0, 0, wait, 0f, 0f, codec, 0f, 0f, 0f, 0f, 0f, 0f,
            0, 0, 0, 0, false, true, false, drag, null, null, null)

    @Test fun typedInputIsClamped() {
        assertEquals(-37, ClusterMapTune.parseInput(" -37 ", -1000, 1000))
        assertEquals(-5, ClusterMapTune.parseInput("－5", -1000, 1000))
        assertEquals(1000, ClusterMapTune.parseInput("5000", -1000, 1000))
        assertNull(ClusterMapTune.parseInput("-", -1000, 1000))
    }

    @Test fun widgetsUsePixelSizesAndLanesGrowLeft() {
        assertEquals(DisplayRect(524, 197, 300, 100),
            layout.widgetBounds(ClusterWidget.TURN, ClusterOverlayTune(10, 5, 300, 100)))
        assertEquals(718, layout.widgetBounds(ClusterWidget.REMAIN, ClusterOverlayTune()).bottom)
        assertEquals(826, layout.widgetBounds(ClusterWidget.ARRIVE, ClusterOverlayTune(offsetX = 312)).x)
        val box = layout.widgetBounds(ClusterWidget.LANE, ClusterOverlayTune())
        assertEquals(1126, box.right)
        val few = laneStripBounds(box, 2)
        val many = laneStripBounds(box, 5)
        assertEquals(box.right, few.right)
        assertEquals(box.right, many.right)
        assertTrue(many.x < few.x)
        assertEquals(box, laneStripBounds(box, 16))
    }

    @Test fun legacyScaleBecomesPixels() {
        assertEquals(ClusterOverlayTune(0, 140, 480, 84), legacyWidgetTune(ClusterWidget.LANE, 0, 0, 100, false))
        assertEquals(ClusterOverlayTune(20, 30, 630, 195), legacyWidgetTune(ClusterWidget.TURN, 20, 30, 150, true))
        assertEquals(ClusterOverlayTune(10, 0, 612, 84), legacyWidgetTune(ClusterWidget.LANE, 10, 0, 100, true))
        assertEquals(ClusterOverlayTune(-112, 0, 490, 67), legacyWidgetTune(ClusterWidget.LANE, 10, 0, 80, true))
    }

    @Test fun savedLanePixelsMoveByTen() {
        val first = layout.widgetBounds(ClusterWidget.LANE, ClusterOverlayTune(0, 0, 480, 84))
        val next = layout.widgetBounds(ClusterWidget.LANE, ClusterOverlayTune(10, 0, 480, 84))
        assertEquals(10, next.x - first.x)
        assertEquals(first.right + 10, next.right)
    }

    @Test fun textAndTripLayout() {
        assertEquals("350 m", clusterDistance(350))
        assertEquals("1.5 km", clusterDistance(1500))
        val items = listOf(300f, 300f, 150f, 400f)
        assertTrue(clusterLights(4).contains("4"))
        assertEquals(1, tripLayout(612, 72, items, 50f).rows)
        assertEquals(2, tripLayout(300, 160, items, 50f).rows)
        assertEquals(listOf(LaneBranch.STRAIGHT, LaneBranch.LEFT), laneBranches(2))
    }

    @Test fun diagnosticsFindTheBottleneckAndKeepScenarios() {
        assertEquals(ClusterBottleneck.OK, clusterBottleneck(stats(30f, 29f)))
        assertEquals(ClusterBottleneck.SOURCE, clusterBottleneck(stats(10f, 10f, wait = 90f, codec = 8f)))
        assertEquals(ClusterBottleneck.CODEC, clusterBottleneck(stats(30f, 12f, codec = 80f)))
        assertEquals(ClusterBottleneck.FORWARD, clusterBottleneck(stats(30f, 10f).copy(forwardFps = 10f)))
        val book = ClusterScenarioBook()
        book.add(stats(10f, 8f))
        book.add(stats(20f, 12f))
        book.add(stats(28f, 25f, drag = true))
        assertEquals(ClusterScenario(false, ClusterActivity.IDLE, 2, 15f, 20f, 10f, 12f), book.list().first())
        assertEquals(ClusterActivity.DRAG, book.list()[1].activity)
        assertEquals(28f, book.peakSource, 0.01f)
    }

    @Test fun forwardStatsMeasureIntervals() {
        val forward = MapForwardStats()
        forward.source(1_000_000, false, 0)
        forward.source(41_000_000, true, 0)
        forward.forwarded(5_000_000, 2_000_000)
        val w = forward.take()
        assertEquals(2, w.source)
        assertEquals(1, w.merged)
        assertEquals(40, w.medianMs)
        assertEquals(5f, w.queueMs, 0.01f)
        assertEquals(0, forward.take().source)
    }
}
