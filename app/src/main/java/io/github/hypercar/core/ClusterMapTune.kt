package io.github.hypercar.core

import io.github.hypercar.settings.SettingsStore

/** User微调 applied after the 738 fill layout. Defaults keep the official crop. */
internal data class ClusterMapTune(
    val fullDisplay: Boolean = false,
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val zoomPercent: Int = 100,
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
        )
    }
}
