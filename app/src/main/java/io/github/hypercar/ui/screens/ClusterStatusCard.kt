package io.github.hypercar.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hypercar.carui.MapPhoneHandoff
import io.github.hypercar.core.ClusterActivity
import io.github.hypercar.core.ClusterDiagnostics
import io.github.hypercar.core.ClusterMapStatus
import io.github.hypercar.core.ClusterRecovery
import io.github.hypercar.core.clusterBottleneck
import io.github.hypercar.core.ct
import io.github.hypercar.core.label
import io.github.hypercar.core.one
import io.github.hypercar.settings.SettingsRevision
import io.github.hypercar.settings.SettingsStore
import io.github.hypercar.ui.components.CapsuleButton
import io.github.hypercar.ui.components.GlassPanel
import io.github.hypercar.ui.theme.ElectricCyan
import io.github.hypercar.ui.theme.TextPrimary
import io.github.hypercar.ui.theme.TextSecondary
import java.util.Locale

@Composable
private fun Line(text: String) = Text(text, color = TextSecondary, style = MaterialTheme.typography.bodySmall)

private fun modeName(full: Boolean) = if (full) ct("全屏", "Fullscreen") else ct("卡片", "Card")
private fun yesNo(v: Boolean?) = when (v) { true -> ct("是", "yes"); false -> ct("否", "no"); null -> ct("未知", "unknown") }
private fun rate(v: Float?) = v?.let(::one) ?: ct("无", "n/a")

@Composable
internal fun ClusterStatusCard(connected: Boolean) {
    val status by ClusterMapStatus.snapshot.collectAsStateWithLifecycle()
    val report by ClusterDiagnostics.report.collectAsStateWithLifecycle()
    val recovery by ClusterRecovery.state.collectAsStateWithLifecycle()
    val handoff by MapPhoneHandoff.state.collectAsStateWithLifecycle()
    val available = remember(SettingsRevision.value) { clusterSettingsAvailable(SettingsStore.projectionTarget) }
    val current = status
    val active = connected && (current != null || available)
    if (!active && report == null) return
    GlassPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Text(ct("仪表地图", "Cluster map"), color = TextPrimary, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        if (active) {
            CapsuleButton(text = ct("恢复仪表盘", "Restore cluster"), onClick = { ClusterRecovery.request() },
                modifier = Modifier.fillMaxWidth(), enabled = !recovery.busy)
            recovery.message?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = TextPrimary, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            CapsuleButton(
                text = if (handoff.onPhone) ct("切回车机", "Return to car") else ct("在手机上导航", "Navigate on phone"),
                onClick = { if (handoff.onPhone) MapPhoneHandoff.returnToCar() else MapPhoneHandoff.openOnPhone() },
                modifier = Modifier.fillMaxWidth(), enabled = !handoff.busy)
            handoff.message?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = TextPrimary, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            if (current == null) {
                Line(ct("当前没有仪表视频输出", "No cluster video output"))
            } else {
                val declared = current.declaredMaxFps?.let { ct("车机协商 $it fps", "car $it fps") }
                    ?: ct("车机未声明帧率", "car undeclared")
                Line(ct("设置 ${current.settingFps} fps · $declared · 编码 ${current.encoderFps} fps · 实时 ${one(current.liveFps)} fps",
                    "Set ${current.settingFps} fps · $declared · encoder ${current.encoderFps} fps · live ${one(current.liveFps)} fps"))
                val v = current.view
                val s = current.safe
                val view = "${v.x},${v.y} ${v.width}×${v.height}"
                val safe = "${s.x},${s.y} ${s.width}×${s.height}"
                val canvas = "${current.canvasWidth}×${current.canvasHeight}"
                Line(ct("画布 $canvas · 可视区 $view · 安全区 $safe", "Canvas $canvas · view $view · safe $safe"))
                val mode = if (current.fullDisplay) ct("完整显示", "Fit") else ct("铺满裁切", "Fill")
                val crop = "(${current.cropLeft},${current.cropTop},${current.cropWidth},${current.cropHeight})"
                val zoom = String.format(Locale.US, "%.2f", current.zoom)
                val offset = "${current.offsetX.toInt()},${current.offsetY.toInt()}"
                Line(ct("$mode · 裁切 $crop · 缩放 $zoom · 偏移 $offset", "$mode · crop $crop · zoom $zoom · offset $offset"))
            }
        } else {
            Line(ct("上次连接的帧率记录", "Frame rates from the last connection"))
        }
        val r = report ?: return@GlassPanel
        val d = r.live
        Spacer(Modifier.height(8.dp))
        if (active && current != null) {
            Text(clusterBottleneck(d).label(), color = ElectricCyan, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            val chain = "${rate(d.sourceFps)} → ${rate(d.forwardFps)} → ${one(d.encodedFps)} → ${one(d.sentFps)} → ${rate(d.feedbackFps)}"
            Line(ct("帧率 来源 → 转发 → 编码 → 发送 → 车机反馈", "FPS source → forward → encode → send → car feedback"))
            Text(chain, color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
            Line(ct("来源间隔 中位 ${d.medianMs} ms / 最大 ${d.maxMs} ms · 累计跳帧 ${d.skipped}",
                "Source interval median ${d.medianMs} / max ${d.maxMs} ms · skipped ${d.skipped}"))
            Line(ct("转发 排队 ${one(d.queueMs)} · 提交 ${one(d.swapMs)} · 互等 ${one(d.lockMs)} ms",
                "Forward queue ${one(d.queueMs)} · swap ${one(d.swapMs)} · lock ${one(d.lockMs)} ms"))
            Line(ct("每帧 等地图 ${one(d.waitMs)} · 取图 ${one(d.captureMs)} · 合成 ${one(d.composeMs)} · 编码 ${one(d.codecMs)} ms",
                "Per frame wait ${one(d.waitMs)} · capture ${one(d.captureMs)} · compose ${one(d.composeMs)} · codec ${one(d.codecMs)} ms"))
            Line(ct("每帧 发送 ${one(d.sendMs)} · 限帧 ${one(d.paceMs)} · 空档 ${one(d.gapMs)} ms",
                "Per frame send ${one(d.sendMs)} · pacing ${one(d.paceMs)} · gap ${one(d.gapMs)} ms"))
            Line(ct("累计 编码超时 ${d.timeouts} · 发送前丢弃 ${d.dropped} · 慢速截图 ${d.fallbacks} · 450ms 重复帧 ${d.repeats}",
                "Total timeouts ${d.timeouts} · dropped ${d.dropped} · slow capture ${d.fallbacks} · 450ms repeats ${d.repeats}"))
            val motion = when (d.moving) { true -> ct("行驶", "moving"); false -> ct("静止", "stopped"); null -> ct("车速未知", "speed unknown") }
            val hz = d.refreshHz?.let { "${one(it)} Hz" } ?: ct("未知", "unknown")
            val heat = d.thermal?.toString() ?: ct("未知", "unknown")
            Line(ct("${modeName(d.fullscreen)} · 导航 ${yesNo(d.navigating)} · $motion · 拖动 ${yesNo(d.dragging)} · 虚拟屏 $hz · 发热 $heat · 省电 ${yesNo(d.powerSave)}",
                "${modeName(d.fullscreen)} · nav ${yesNo(d.navigating)} · $motion · drag ${yesNo(d.dragging)} · display $hz · thermal $heat · saver ${yesNo(d.powerSave)}"))
        }
        Line(ct("本次连接最高 来源 ${one(r.peakSource)} fps · 仪表 ${one(r.peakCluster)} fps",
            "Peak source ${one(r.peakSource)} fps · cluster ${one(r.peakCluster)} fps"))
        Spacer(Modifier.height(6.dp))
        Line(ct("分场景（平均/最高 fps）", "By scenario (avg/peak fps)"))
        for (scene in r.scenarios) {
            val what = when (scene.activity) {
                ClusterActivity.IDLE -> ct("静止", "idle")
                ClusterActivity.DRAG -> ct("拖动", "drag")
                ClusterActivity.DRIVE -> ct("行驶", "drive")
            }
            val src = "${one(scene.sourceAvg)}/${one(scene.sourcePeak)}"
            val out = "${one(scene.clusterAvg)}/${one(scene.clusterPeak)}"
            val name = "${modeName(scene.fullscreen)}·$what ${scene.seconds}s"
            Line(ct("$name：来源 $src，仪表 $out", "$name: source $src, cluster $out"))
        }
    }
}
