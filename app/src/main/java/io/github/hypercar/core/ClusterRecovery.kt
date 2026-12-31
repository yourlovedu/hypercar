package io.github.hypercar.core

import android.os.SystemClock
import io.github.hypercar.navigation.AmapLinkNavigation
import io.github.hypercar.navigation.AmapLinkProbe
import io.github.hypercar.session.HyperCarRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Manual "restore cluster" action. Result codes match MANUAL_* in cluster_screen.rs. */
internal object ClusterRecovery {
    data class State(val busy: Boolean = false, val message: String? = null)

    private const val PENDING = 1
    private const val REFRESHED = 2
    private const val REBUILDING = 3
    private const val SUGGESTED = 4
    private const val MAIN_BUSY = 5
    private const val NO_MAP = 6
    private const val UNAVAILABLE = 7
    private const val RESTORED = 8
    private const val FAILED = 9
    private const val DEBOUNCE_MS = 3_000L
    private const val ESCALATE_MS = 30_000L
    private const val WAIT_MS = 8_000L
    private const val CONFIRM_MS = 2_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()
    @Volatile var generation = 0L
        private set
    private var lastPress = 0L
    @Volatile private var refreshedAt = 0L

    fun nativeStats(): LongArray = runCatching { LongArray(5) { RustCoreBridge.nativeClusterStat(it) } }
        .getOrElse { longArrayOf(0, 0, 0, 0, -1) }

    private fun code() = runCatching { RustCoreBridge.nativeClusterStat(6).toInt() }.getOrDefault(UNAVAILABLE)

    @Synchronized fun request() {
        val now = SystemClock.elapsedRealtime()
        if (mutable.value.busy || lastPress != 0L && now - lastPress < DEBOUNCE_MS) return
        lastPress = now
        val rebuild = refreshedAt != 0L && now - refreshedAt < ESCALATE_MS
        refreshedAt = 0L
        mutable.value = State(true, ct("正在恢复…", "Restoring…"))
        scope.launch {
            val result = runCatching { run(rebuild) }.getOrElse { FAILED }
            HyperCarRepo.log("CLUSTER-MANUAL: result=$result rebuild=$rebuild")
            if (result == REFRESHED) refreshedAt = SystemClock.elapsedRealtime()
            mutable.value = State(false, message(result))
        }
    }

    private suspend fun run(rebuild: Boolean): Int {
        val first = recover(rebuild)
        if (rebuild || first != REFRESHED) return first
        val before = nativeStats()
        val deadline = SystemClock.elapsedRealtime() + CONFIRM_MS
        var sent = before[0]
        var feedback = before[4]
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(200)
            val now = nativeStats()
            sent = now[0]
            feedback = now[4]
            if (sent > before[0] && feedback >= 0) break
        }
        HyperCarRepo.log("CLUSTER-MANUAL: refresh sent=${before[0]}->$sent feedback=$feedback")
        if (sent > before[0] && feedback >= 0) return REFRESHED
        mutable.value = State(true, ct("重发后仍无确认画面，正在重建仪表视频…",
            "No confirmed picture after resend. Rebuilding cluster video…"))
        HyperCarRepo.log("CLUSTER-MANUAL: auto rebuild after refresh sent=${sent > before[0]} feedback=$feedback")
        return recover(true)
    }

    private suspend fun recover(rebuild: Boolean): Int {
        val now = SystemClock.elapsedRealtime()
        val before = AmapLinkNavigation.held.describe(now)
        val link = AmapLinkProbe.refresh(HyperCarRepo.clusterContext, manual = true)
        generation++
        HyperCarRepo.log("CLUSTER-MANUAL: pressed rebuild=$rebuild streaming=${ClusterMapStatus.snapshot.value != null} " +
            "allowed=${HyperCarRepo.instrumentMapAllowed} nav=[$before] link=$link")
        if (!RustCoreBridge.nativeRecoverCluster(rebuild)) return UNAVAILABLE
        val deadline = now + WAIT_MS
        var last = PENDING
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(200)
            last = code()
            when (last) {
                PENDING -> Unit
                REBUILDING -> mutable.value = State(true, ct("正在重建仪表视频…", "Rebuilding cluster video…"))
                SUGGESTED -> mutable.value = State(true, ct("已请求车机显示地图，等待响应…", "Asked the car to show the map…"))
                else -> return last
            }
        }
        return last
    }

    private fun message(code: Int): String = when (code) {
        REFRESHED -> ct("已重新发出仪表画面", "Cluster picture resent")
        RESTORED -> ct("仪表视频已恢复", "Cluster video restored")
        SUGGESTED -> ct("车机未响应，请在仪表上切到其他页再切回", "No response. Switch to another cluster page and back.")
        MAIN_BUSY -> ct("主屏正被车机占用，请稍后再试", "The car is using the main screen. Try again later.")
        NO_MAP -> ct("地图画面尚未就绪，请先在中控打开地图", "Map not ready. Open the map on the main screen first.")
        UNAVAILABLE -> ct("本次连接没有可用的仪表视频通道", "No cluster video channel in this connection")
        PENDING, REBUILDING -> ct("恢复尚未完成，请稍后再看或再试一次", "Still restoring. Check again shortly.")
        else -> ct("恢复失败，请在仪表上切到其他页再切回", "Restore failed. Switch cluster pages and back.")
    }
}
