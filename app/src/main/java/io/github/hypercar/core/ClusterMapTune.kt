package io.github.hypercar.core

import io.github.hypercar.settings.SettingsStore

internal data class ClusterOverlayTune(
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val scalePercent: Int = 100,
)

/** User微调 applied after the 740 fill layout. Defaults keep the official crop. */
internal data class ClusterMapTune(
    val fullDisplay: Boolean = false,
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val zoomPercent: Int = 100,
    val lanes: ClusterOverlayTune = ClusterOverlayTune(),
    val turn: ClusterOverlayTune = ClusterOverlayTune(),
    val trip: ClusterOverlayTune = ClusterOverlayTune(),
) {
    val usesSourceFit: Boolean
        get() = fullDisplay || offsetX != 0 || offsetY != 0 || zoomPercent != 100

    companion object {
        val DEFAULT = ClusterMapTune()

        fun current(): ClusterMapTune = ClusterMapTune(
            fullDisplay = SettingsStore.clusterFullDisplay,
            offsetX = SettingsStore.clusterOffsetX,
            offsetY = SettingsStore.clusterOffsetY,
            zoomPercent = SettingsStore.clusterZoomPercent,
            lanes = ClusterOverlayTune(
                SettingsStore.clusterLaneOffsetX, SettingsStore.clusterLaneOffsetY, SettingsStore.clusterLaneScale,
            ),
            turn = ClusterOverlayTune(
                SettingsStore.clusterTurnOffsetX, SettingsStore.clusterTurnOffsetY, SettingsStore.clusterTurnScale,
            ),
            trip = ClusterOverlayTune(
                SettingsStore.clusterTripOffsetX, SettingsStore.clusterTripOffsetY, SettingsStore.clusterTripScale,
            ),
        )
    }
}
