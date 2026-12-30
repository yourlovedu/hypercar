package io.github.hypercar.navigation

import org.json.JSONObject

internal enum class ClusterIcon {
    STRAIGHT, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, SHARP_LEFT, SHARP_RIGHT, KEEP_LEFT, KEEP_RIGHT,
    UTURN, UTURN_RIGHT, ROUNDABOUT, ROUNDABOUT_EXIT, ROUNDABOUT_LEFT, ROUNDABOUT_RIGHT,
    ROUNDABOUT_STRAIGHT, ROUNDABOUT_UTURN, WAYPOINT, SERVICE, TOLL, TUNNEL, DESTINATION, GENERIC;

    companion object {
        fun fromAmap(id: Int): ClusterIcon = when (id) {
            10 -> WAYPOINT
            13 -> SERVICE
            14 -> TOLL
            15 -> DESTINATION
            16 -> TUNNEL
            19 -> UTURN_RIGHT
            65 -> KEEP_LEFT
            66 -> KEEP_RIGHT
            else -> amapManeuvers[id]?.let(::fromTurn) ?: GENERIC
        }

        fun fromCue(cue: NavigationCue): ClusterIcon {
            val turn = NavigationTurn.entries.firstOrNull { cue.generatedTurnLabel != null && it.label == cue.generatedTurnLabel }
                ?: NavigationTurn.entries.firstOrNull { cue.maneuver != null && it.wireType == cue.maneuver }
            return turn?.let(::fromTurn) ?: GENERIC
        }

        private fun fromTurn(turn: NavigationTurn) = when (turn) {
            NavigationTurn.LEFT -> LEFT
            NavigationTurn.RIGHT -> RIGHT
            NavigationTurn.STRAIGHT, NavigationTurn.CONTINUE, NavigationTurn.START -> STRAIGHT
            NavigationTurn.UTURN -> UTURN
            NavigationTurn.ROUNDABOUT_ENTER -> ROUNDABOUT
            NavigationTurn.ROUNDABOUT_EXIT -> ROUNDABOUT_EXIT
            NavigationTurn.ROUNDABOUT_LEFT -> ROUNDABOUT_LEFT
            NavigationTurn.ROUNDABOUT_RIGHT -> ROUNDABOUT_RIGHT
            NavigationTurn.ROUNDABOUT_STRAIGHT -> ROUNDABOUT_STRAIGHT
            NavigationTurn.ROUNDABOUT_UTURN -> ROUNDABOUT_UTURN
            NavigationTurn.DESTINATION -> DESTINATION
            NavigationTurn.KEEP_LEFT -> KEEP_LEFT
            NavigationTurn.KEEP_RIGHT -> KEEP_RIGHT
            NavigationTurn.SHARP_LEFT -> SHARP_LEFT
            NavigationTurn.SHARP_RIGHT -> SHARP_RIGHT
            NavigationTurn.SLIGHT_LEFT -> SLIGHT_LEFT
            NavigationTurn.SLIGHT_RIGHT -> SLIGHT_RIGHT
        }
    }
}

internal data class ClusterTurnInfo(val icon: ClusterIcon, val meters: Long?, val road: String)

internal data class ClusterTripInfo(
    val meters: Long?, val seconds: Long?, val lights: Int?, val arrivalEpochSeconds: Long?,
) {
    val isEmpty get() = meters == null && seconds == null && lights == null && arrivalEpochSeconds == null
}

internal data class ClusterGuidanceInfo(
    val turn: ClusterTurnInfo?,
    val lanes: List<NavigationLane>,
    val trip: ClusterTripInfo?,
) {
    companion object {
        fun fromCue(cue: NavigationCue, fallbackRoad: String): ClusterGuidanceInfo {
            val road = cue.nextRoad.ifBlank { cue.currentRoad }.ifBlank { fallbackRoad }
            val turn = if (cue.maneuver != null || cue.distanceMeters != null || road.isNotBlank())
                ClusterTurnInfo(ClusterIcon.fromCue(cue), cue.distanceMeters, road) else null
            val trip = ClusterTripInfo(cue.remainingDistanceMeters, cue.remainingTimeSeconds, null,
                cue.estimatedArrivalEpochSeconds?.takeIf { it > 0 })
            return ClusterGuidanceInfo(turn, cue.lanes, trip.takeUnless { it.isEmpty })
        }
    }
}

/** Instrument-only copy of AMap Link guidance. HUD consumers keep their own expiry rules. */
internal class ClusterHeldGuidance(
    private val log: (String) -> Unit = {},
    private val wallClockMillis: () -> Long = System::currentTimeMillis,
) {
    private data class Junction(val path: Long?, val segment: Int?, val icon: Int?, val meters: Long?,
                                val next: String, val current: String)

    private var junction: Junction? = null
    private var trip: ClusterTripInfo? = null
    private var lanes = emptyList<NavigationLane>()
    private var lanesAt = 0L
    private var lanesBound = false
    private var updatedAt = 0L
    private var endedAt: Long? = null
    private var refreshAt: Long? = null
    private var refreshCount = 0
    private var progressedAt: Long? = null
    private var fieldsLogged = false
    private val unknownIcons = mutableSetOf<Int>()
    private val seenTypes = mutableSetOf<Int>()

    @Synchronized fun clear() {
        junction = null
        trip = null
        clearLanes()
        endedAt = null
        refreshAt = null
        refreshCount = 0
        progressedAt = null
    }

    private fun clearLanes() {
        lanes = emptyList()
        lanesBound = false
    }

    private fun end(now: Long) {
        clear()
        endedAt = now
    }

    @Synchronized fun accept(type: Int, data: JSONObject?, now: Long) {
        when (type) {
            1, 2 -> {
                val path = pathId(data?.opt(if (type == 1) "highlightPathID" else "highlightRoute"))
                val current = junction?.path
                if (path != null && current != null && path != current) clearLanes()
            }
            4 -> if (data != null) guidance(data, now)
            5 -> {
                val icon = number(data?.opt("maneuverID"), 65535)?.toInt() ?: return
                val current = junction ?: return
                if (current.icon != icon) {
                    // The matching distance and road follow in the next type 4.
                    junction = current.copy(icon = icon, meters = null, next = "")
                    if (lanesBound) clearLanes()
                }
            }
            14 -> if (data != null) readLanes(data, now)
            15 -> clearLanes()
            100, 200 -> end(now)
            else -> if (type >= 0 && seenTypes.size < 40 && seenTypes.add(type)) log("CLUSTER-NAV: other type=$type")
        }
    }

    private fun guidance(info: JSONObject, now: Long) {
        if (endedAt?.let { now - it in 0 until END_SETTLE_MS } == true) return
        val icon = number(info.opt("curManeuverID"), 65535)?.toInt()
        val meters = number(info.opt("segmentRemainDist"), MAX)
        val remaining = number(info.opt("routeRemainDist"), MAX)
        val seconds = number(info.opt("routeRemainTime"), MAX)
        val lightKey = LIGHT_KEYS.firstOrNull { number(info.opt(it), 9999) != null }
        val lights = lightKey?.let { number(info.opt(it), 9999)?.toInt() }
        if (!fieldsLogged) {
            fieldsLogged = true
            val names = info.keys().asSequence().filter { it.matches(FIELD_NAME) }.sorted().take(80).joinToString(",")
            log("CLUSTER-NAV: lights=${lightKey ?: "missing"} fields=$names")
        }
        if (meters == null && remaining == null && seconds == null) return
        if (junction == null && meters == null) return
        if (icon != null && ClusterIcon.fromAmap(icon) == ClusterIcon.GENERIC &&
            unknownIcons.size < 20 && unknownIcons.add(icon)) log("CLUSTER-NAV: unknown icon=$icon")

        val path = pathId(info.opt("pathID"))
        val segment = number(info.opt("curSegIdx"), Int.MAX_VALUE.toLong())?.toInt()
        val next = text(info, "nextRouteName")
        val current = text(info, "curRouteName")
        val old = junction
        val same = old != null && sameJunction(old, path, segment, icon, meters, next)
        if (old != null && !same && lanesBound &&
            !(now - lanesAt in 0..LANE_EARLY_MS && (path == null || old.path == null || path == old.path))) clearLanes()
        if (lanes.isNotEmpty()) lanesBound = true

        val kept = old?.takeIf { same }
        junction = Junction(path ?: old?.path, segment ?: kept?.segment, icon ?: kept?.icon, meters ?: kept?.meters,
            if (next.isEmpty() && kept != null && meters == null) kept.next else next,
            current.ifEmpty { kept?.current.orEmpty() })

        val previous = trip
        val left = previous?.meters
        if (left != null && remaining != null && left - remaining in 1L..500L) progressedAt = now
        val arrival = seconds?.takeIf { it > 0 }?.let { wallClockMillis() / 1000 + it }
        trip = ClusterTripInfo(remaining ?: previous?.meters, seconds ?: previous?.seconds,
            lights ?: previous?.lights, arrival ?: previous?.arrivalEpochSeconds)
        updatedAt = now
        endedAt = null
        refreshAt = null
        refreshCount = 0
    }

    private fun sameJunction(old: Junction, path: Long?, segment: Int?, icon: Int?, meters: Long?, next: String): Boolean {
        if (path != null && old.path != null && path != old.path) return false
        if (segment != null && old.segment != null) return segment == old.segment
        if (icon != null && old.icon != null && icon != old.icon) return false
        if (next.isNotEmpty() && old.next.isNotEmpty() && next != old.next) return false
        val before = old.meters
        return before == null || meters == null || meters - before < 50
    }

    private fun readLanes(info: JSONObject, now: Long) {
        if (junction == null && endedAt?.let { now - it in 0 until END_SETTLE_MS } == true) return
        val count = number(info.opt("laneCount"), 16)?.toInt() ?: return
        if (count == 0) { clearLanes(); return }
        val back = info.optJSONArray("backLane") ?: return
        val front = info.optJSONArray("frontLane") ?: return
        if (back.length() != count || front.length() != count) return
        val parsed = (0 until count).map { index ->
            val direction = number(back.opt(index), 255)?.toInt() ?: return
            val selected = number(front.opt(index), 255)?.toInt() ?: return
            NavigationLane(direction, selected in 0..12, selected.takeIf { it in 0..12 })
        }
        lanes = parsed
        lanesAt = now
        lanesBound = junction != null
    }

    /** Returns held guidance, ending it when a newer notification reports the route is over. */
    @Synchronized fun snapshot(now: Long, notification: ClusterRouteObservation? = null): ClusterGuidanceInfo? {
        val current = junction ?: return null
        if (notification != null) {
            val stopped = notification.endedAt?.takeIf { it >= updatedAt }
            val removed = notification.removedAt?.takeIf { it >= updatedAt && now - it >= REMOVED_GRACE_MS }
            if (stopped != null || removed != null) {
                end(now)
                return null
            }
        }
        val turn = ClusterTurnInfo(current.icon?.let(ClusterIcon::fromAmap) ?: ClusterIcon.GENERIC,
            current.meters, current.next.ifEmpty { current.current })
        return ClusterGuidanceInfo(turn, lanes, trip?.takeUnless { it.isEmpty })
    }

    /** True when held guidance has gone stale and a refresh request is due. */
    @Synchronized fun takeRefresh(now: Long): Boolean {
        if (junction == null || now - updatedAt < STALE_MS) return false
        val wait = if (refreshCount < 3) STALE_MS else SLOW_REFRESH_MS
        if (refreshAt?.let { now - it < wait } == true) return false
        refreshAt = now
        refreshCount++
        return true
    }

    /** Motion inferred from route progress, used only for frame-rate diagnostics. */
    @Synchronized fun moving(now: Long): Boolean? =
        if (junction == null) null else progressedAt?.let { now - it < 6_000L } ?: false

    @Synchronized fun describe(now: Long): String =
        if (junction == null) "none" else "ageMs=${now - updatedAt} icon=${junction?.icon} lanes=${lanes.size} " +
            "lights=${trip?.lights != null}"

    private fun text(info: JSONObject, key: String) =
        (info.opt(key) as? String).orEmpty().replace('\u0000', ' ').trim().take(100)

    private fun pathId(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        is String -> value.toLongOrNull()
        else -> null
    }?.takeIf { it > 0 }

    private fun number(value: Any?, maximum: Long): Long? {
        if (value !is Number) return null
        val d = value.toDouble()
        return value.toLong().takeIf { d.isFinite() && d == it.toDouble() && it in 0..maximum }
    }

    private companion object {
        const val MAX = 0xffffffffL
        const val END_SETTLE_MS = 2_000L
        const val LANE_EARLY_MS = 300L
        const val STALE_MS = 10_000L
        const val SLOW_REFRESH_MS = 60_000L
        const val REMOVED_GRACE_MS = 20_000L
        val LIGHT_KEYS = listOf("routeRemainLightCount", "remainLightCount", "routeRemainTrafficLightCount")
        val FIELD_NAME = Regex("[A-Za-z_][A-Za-z_]{0,40}")
    }
}
