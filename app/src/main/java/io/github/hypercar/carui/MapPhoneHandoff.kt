package io.github.hypercar.carui

import io.github.hypercar.core.ClusterRecovery
import io.github.hypercar.core.ct
import io.github.hypercar.session.HyperCarRepo
import io.github.hypercar.shizuku.ShizukuTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Moves the live car map task to the phone so the driver can type and add waypoints. */
internal object MapPhoneHandoff {
    data class State(val onPhone: Boolean = false, val busy: Boolean = false, val message: String? = null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()
    val active: Boolean get() = mutable.value.onPhone
    private var carDisplayId = -1
    private var rootId = -1

    fun openOnPhone() = launchMove(toPhone = true)
    fun returnToCar() = launchMove(toPhone = false)

    private fun launchMove(toPhone: Boolean) {
        if (mutable.value.busy) return
        if (toPhone == mutable.value.onPhone) return
        mutable.value = mutable.value.copy(busy = true, message = ct("正在切换地图…", "Moving the map…"))
        scope.launch {
            val result = runCatching { if (toPhone) moveToPhone() else moveToCar() }
                .getOrElse { ct("切换失败", "Move failed") }
            mutable.value = mutable.value.copy(busy = false, message = result)
        }
    }

    private suspend fun moveToPhone(): String {
        if (!ShizukuTools.isReady) return ct("请先授权 Shizuku", "Authorize Shizuku first")
        val display = MapPreview.diagnosticDisplay()?.id ?: return ct("请先连接车机并打开地图", "Connect and open the map first")
        val task = findMapTask(display) ?: return ct("没有找到车机地图任务", "Car map task not found")
        MapPreview.setPhoneHandoff(true)
        val moved = moveStack(task.rootId, 0)
        val now = findMapTask(0)
        HyperCarRepo.log("MAP-HANDOFF: to phone display=$display root=${task.rootId} moved=$moved now=${now?.displayId}")
        if (!moved || now == null) {
            MapPreview.setPhoneHandoff(false)
            return ct("没能把地图切到手机", "Could not move the map to the phone")
        }
        carDisplayId = display
        rootId = task.rootId
        bringToFront()
        mutable.value = mutable.value.copy(onPhone = true)
        return ct("地图已到手机。设好导航后点切回车机。", "Map is on the phone. Tap return after starting navigation.")
    }

    private suspend fun moveToCar(): String {
        if (!ShizukuTools.isReady) return ct("请先授权 Shizuku", "Authorize Shizuku first")
        val display = MapPreview.diagnosticDisplay()?.id ?: carDisplayId
        if (display <= 0) {
            MapPreview.setPhoneHandoff(false)
            mutable.value = mutable.value.copy(onPhone = false)
            return ct("车机地图屏已关闭", "Car map display is closed")
        }
        val task = findMapTask(0) ?: rootId.takeIf { it > 0 }?.let { id ->
            MediaTaskWindow.snapshot()?.firstOrNull { it.rootId == id }
        } ?: return ct("没有找到手机上的地图任务", "Phone map task not found")
        val moved = moveStack(task.rootId, display)
        delay(400)
        val now = findMapTask(display)
        HyperCarRepo.log("MAP-HANDOFF: to car display=$display root=${task.rootId} moved=$moved now=${now?.displayId}")
        if (!moved || now == null) return ct("没能把地图切回车机", "Could not move the map back to the car")
        MapPreview.setPhoneHandoff(false)
        MapPreview.resumeCarMapAfterPhone()
        ClusterRecovery.request()
        mutable.value = mutable.value.copy(onPhone = false)
        rootId = -1
        return ct("地图已切回车机", "Map returned to the car")
    }

    private suspend fun findMapTask(displayId: Int): MediaTaskWindow.Task? {
        val tasks = MediaTaskWindow.snapshot() ?: return null
        return tasks.firstOrNull {
            it.displayId == displayId && it.packageName == MapProvider.AMAP.packageName &&
                (it.topClassName == "com.autonavi.map.activity.UcarMapActivity" ||
                    it.topClassName == "com.autonavi.map.activity.UcarSplashActivity" ||
                    it.topClassName?.contains("Search") == true)
        } ?: tasks.firstOrNull { it.displayId == displayId && it.packageName == MapProvider.AMAP.packageName }
    }

    private suspend fun moveStack(root: Int, displayId: Int): Boolean {
        val result = ShizukuTools.exec("am display move-stack $root $displayId", 4_000)
        return result.ok && !result.err.contains("Error") && !result.out.contains("Error")
    }

    private suspend fun bringToFront() {
        ShizukuTools.exec(
            "am start --display 0 --activity-single-top --activity-reorder-to-front " +
                "-a com.ucar.intent.action.UCAR -c com.ucar.intent.category.UCAR " +
                "-n ${MapProvider.AMAP.packageName}/com.autonavi.map.activity.UcarMapActivity " +
                "--ez isUcarMode true --ei screenMode 1 --ei displayId 0 " +
                "--ez isUCarNaviUseVerticalScreenLayout false",
            4_000,
        )
    }
}
