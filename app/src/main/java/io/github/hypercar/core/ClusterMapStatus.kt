package io.github.hypercar.core

import io.github.hypercar.carui.DisplayRect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Live cluster-map diagnostics for the phone home screen. */
internal object ClusterMapStatus {
    data class Timing(val avgMs: Int, val maxMs: Int)

    data class Snapshot(
        val settingFps: Int,
        val declaredMaxFps: Int?,
        val encoderFps: Int,
        val liveFps: Float,
        val canvasWidth: Int,
        val canvasHeight: Int,
        val view: DisplayRect,
        val safe: DisplayRect,
        val cropLeft: Int,
        val cropTop: Int,
        val cropWidth: Int,
        val cropHeight: Int,
        val zoom: Float,
        val offsetX: Float,
        val offsetY: Float,
        val fullDisplay: Boolean,
        val mapWait: Timing = Timing(0, 0),
        val compose: Timing = Timing(0, 0),
        val codec: Timing = Timing(0, 0),
        val capture: Timing = Timing(0, 0),
    )

    private val mutable = MutableStateFlow<Snapshot?>(null)
    val snapshot: StateFlow<Snapshot?> = mutable.asStateFlow()

    fun publish(value: Snapshot) {
        mutable.value = value
    }

    fun clear() {
        mutable.value = null
    }
}
