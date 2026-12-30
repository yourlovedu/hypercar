package io.github.hypercar.navigation

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ClusterHeldGuidanceTest {
    private val held = ClusterHeldGuidance(wallClockMillis = { 1_000_000L })

    private fun guide(now: Long, meters: Int = 300, segment: Int = 1, icon: Int = 2) = held.accept(4, JSONObject()
        .put("pathID", 77).put("curSegIdx", segment).put("curManeuverID", icon).put("segmentRemainDist", meters)
        .put("nextRouteName", "人民路").put("routeRemainDist", 5200).put("routeRemainTime", 600)
        .put("routeRemainLightCount", 4), now)

    private fun lanes(now: Long) = held.accept(14, JSONObject().put("laneCount", 2)
        .put("backLane", JSONArray(listOf(1, 0))).put("frontLane", JSONArray(listOf(1, 255))), now)

    @Test fun guidanceSurvivesLongGapsAndAsksForRefresh() {
        guide(1_000)
        lanes(1_100)
        val info = checkNotNull(held.snapshot(600_000))
        assertEquals(ClusterTurnInfo(ClusterIcon.LEFT, 300, "人民路"), info.turn)
        assertEquals(listOf(true, false), info.lanes.map { it.recommended })
        assertEquals(ClusterTripInfo(5200, 600, 4, 1_600), info.trip)
        assertFalse(held.takeRefresh(5_000))
        assertTrue(held.takeRefresh(11_000))
        assertFalse(held.takeRefresh(12_000))
    }

    @Test fun lanesEndAtTheNextJunctionOrWhenHidden() {
        guide(1_000)
        lanes(1_100)
        guide(2_000, meters = 200)
        assertEquals(2, held.snapshot(2_000)!!.lanes.size)
        guide(5_000, meters = 800, segment = 2)
        assertTrue(held.snapshot(5_000)!!.lanes.isEmpty())
        lanes(6_000)
        held.accept(15, null, 6_100)
        assertTrue(held.snapshot(6_100)!!.lanes.isEmpty())
    }

    @Test fun earlyLanesBelongToTheNextJunction() {
        guide(1_000)
        lanes(5_000)
        guide(5_100, meters = 800, segment = 2)
        assertEquals(2, held.snapshot(5_100)!!.lanes.size)
    }

    @Test fun endingTheRouteClearsGuidance() {
        guide(1_000)
        held.accept(200, null, 2_000)
        assertNull(held.snapshot(2_000))
        guide(2_500)
        assertNull(held.snapshot(2_500))
        guide(5_000)
        assertNotNull(held.snapshot(5_000))
        assertNull(held.snapshot(6_000, ClusterRouteObservation(null, null, 5_500)))
    }

    @Test fun iconsCoverAmapManeuvers() {
        assertEquals(ClusterIcon.RIGHT, ClusterIcon.fromAmap(3))
        assertEquals(ClusterIcon.DESTINATION, ClusterIcon.fromAmap(15))
        assertEquals(ClusterIcon.UTURN_RIGHT, ClusterIcon.fromAmap(19))
        assertEquals(ClusterIcon.GENERIC, ClusterIcon.fromAmap(999))
    }
}
