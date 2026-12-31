package io.github.hypercar.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.hypercar.core.ClusterMapTune
import io.github.hypercar.core.ClusterOverlayTune
import io.github.hypercar.core.ClusterWidget
import io.github.hypercar.core.ct
import io.github.hypercar.headunit.HeadUnitProfiles
import io.github.hypercar.session.HyperCarRepo
import io.github.hypercar.settings.ProjectionTarget
import io.github.hypercar.settings.SettingsRevision
import io.github.hypercar.settings.SettingsStore
import io.github.hypercar.ui.components.AdaptiveChoiceGroup
import io.github.hypercar.ui.components.GlassPanel
import io.github.hypercar.ui.components.SectionLabel
import io.github.hypercar.ui.theme.ElectricCyan
import io.github.hypercar.ui.theme.TextPrimary
import io.github.hypercar.ui.theme.TextSecondary

private val clusterProfiles = setOf(
    HeadUnitProfiles.BMW_ID6.id,
    HeadUnitProfiles.BMW_ID85.id,
    HeadUnitProfiles.BMW_ID9.id,
    HeadUnitProfiles.MOTORCYCLE_ID,
    HeadUnitProfiles.WIRELESS_BOX_ID,
)

internal fun clusterSettingsAvailable(target: ProjectionTarget): Boolean =
    target == ProjectionTarget.CarPlay && HeadUnitProfiles.selection().profile?.id in clusterProfiles

@Composable
internal fun ClusterSettingsSection(connected: Boolean) {
    val revision = SettingsRevision.value
    val fps = remember(revision) { SettingsStore.clusterFps }
    val tune = remember(revision) { ClusterMapTune.current() }

    ClusterGroup(ct("帧率", "Frame rate"), resetEnabled = !connected, onReset = {
        if (!HyperCarRepo.hasCurrentSession) SettingsStore.clusterFps = SettingsStore.DEFAULT_CLUSTER_FPS
    }) {
        AdaptiveChoiceGroup(
            title = ct("仪表地图帧率", "Cluster map frame rate"),
            hint = ct("默认 30 FPS。车机声明了更低上限时以车机为准。断开连接后可调整。",
                "Default 30 FPS, capped by the head unit. Adjust while disconnected."),
            options = SettingsStore.CLUSTER_FPS_OPTIONS.map { it to "$it" },
            selected = fps, enabled = { !connected },
            onSelect = {
                if (it != fps && !HyperCarRepo.hasCurrentSession) {
                    SettingsStore.clusterFps = it
                    SettingsRevision.bump()
                }
            },
        )
    }

    Text(ct("单位为像素。正值向右或向下移动，加减每次 10，点数字可直接输入。连接中调整立即生效。",
        "Values are pixels. Positive moves right or down. Buttons step by 10; tap a number to type it. Changes apply immediately."),
        color = TextSecondary, style = MaterialTheme.typography.bodySmall)

    ClusterGroup(ct("地图画面", "Map"), onReset = {
        SettingsStore.clusterFullDisplay = false
        SettingsStore.clusterOffsetX = 0
        SettingsStore.clusterOffsetY = 0
        SettingsStore.clusterZoomPercent = 100
    }) {
        SwitchRow(
            title = ct("完整显示", "Show full map"),
            subtitle = ct("关闭时铺满裁切。打开后完整放下地图，允许黑边。", "Off fills and crops. On fits the whole map with black bars."),
            checked = tune.fullDisplay,
            onCheckedChange = {
                SettingsStore.clusterFullDisplay = it
                SettingsRevision.bump()
            },
        )
        OffsetRow(ct("左右位置", "Horizontal"), tune.offsetX) { SettingsStore.clusterOffsetX = it }
        OffsetRow(ct("上下位置", "Vertical"), tune.offsetY) { SettingsStore.clusterOffsetY = it }
        NumberRow(ct("缩放", "Zoom"), tune.zoomPercent, SettingsStore.CLUSTER_ZOOM_MIN, SettingsStore.CLUSTER_ZOOM_MAX,
            SettingsStore.CLUSTER_ZOOM_STEP, suffix = "%") { SettingsStore.clusterZoomPercent = it }
    }

    WidgetGroup(ClusterWidget.TURN, ct("转向信息", "Turn guidance"), null, tune.turn)
    WidgetGroup(ClusterWidget.LANE, ct("车道指示", "Lanes"),
        ct("以右边缘为基准，车道变多时向左延伸。宽度是最大宽度。", "Anchored on the right. Width is the maximum."), tune.lanes)
    WidgetGroup(ClusterWidget.REMAIN, ct("剩余行程", "Remaining trip"),
        ct("第一行还有多远，第二行还要多长时间。", "First line distance left, second line time left."), tune.remain)
    WidgetGroup(ClusterWidget.ARRIVE, ct("到达信息", "Arrival"),
        ct("第一行红绿灯个数，第二行到达时间。", "First line traffic lights, second line arrival time."), tune.arrive)
}

@Composable
private fun WidgetGroup(widget: ClusterWidget, title: String, hint: String?, tune: ClusterOverlayTune) {
    fun save(next: ClusterOverlayTune) = SettingsStore.setClusterWidget(widget, next)
    ClusterGroup(title, onReset = { SettingsStore.setClusterWidget(widget, null) }) {
        if (hint != null) Text(hint, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        OffsetRow(ct("左右位置", "Horizontal"), tune.offsetX) { save(tune.copy(offsetX = it)) }
        OffsetRow(ct("上下位置", "Vertical"), tune.offsetY) { save(tune.copy(offsetY = it)) }
        NumberRow(ct("宽度", "Width"), tune.widthFor(widget), ClusterMapTune.WIDTH_MIN, ClusterMapTune.WIDTH_MAX, 10) {
            save(tune.copy(width = it))
        }
        NumberRow(ct("高度", "Height"), tune.heightFor(widget), ClusterMapTune.HEIGHT_MIN, ClusterMapTune.HEIGHT_MAX, 10) {
            save(tune.copy(height = it))
        }
    }
}

@Composable
private fun ClusterGroup(title: String, resetEnabled: Boolean = true, onReset: () -> Unit, content: @Composable () -> Unit) {
    SectionLabel(title)
    GlassPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        content()
        TextButton(enabled = resetEnabled, modifier = Modifier.align(Alignment.End), onClick = {
            onReset()
            SettingsRevision.bump()
        }) { Text(ct("恢复默认", "Reset")) }
    }
}

@Composable
private fun OffsetRow(title: String, value: Int, onChange: (Int) -> Unit) =
    NumberRow(title, value, -ClusterMapTune.OFFSET_LIMIT, ClusterMapTune.OFFSET_LIMIT, ClusterMapTune.OFFSET_STEP,
        onChange = onChange)

@Composable
private fun NumberRow(title: String, value: Int, min: Int, max: Int, step: Int, suffix: String = "", onChange: (Int) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    fun apply(next: Int) {
        onChange(next.coerceIn(min, max))
        SettingsRevision.bump()
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = TextPrimary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        TextButton(enabled = value > min, onClick = { apply(value - step) }) { Text("−") }
        Text("$value$suffix", color = TextPrimary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 64.dp)
                .border(1.dp, ElectricCyan.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .clickable { editing = true }
                .padding(horizontal = 8.dp, vertical = 8.dp))
        TextButton(enabled = value < max, onClick = { apply(value + step) }) { Text("+") }
    }
    if (editing) NumberDialog(title, value, min, max, onDismiss = { editing = false }) {
        apply(it)
        editing = false
    }
}

@Composable
private fun NumberDialog(title: String, value: Int, min: Int, max: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var field by remember { mutableStateOf(value.toString().let { TextFieldValue(it, TextRange(0, it.length)) }) }
    val focus = remember { FocusRequester() }
    val parsed = ClusterMapTune.parseInput(field.text, min, max)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = field,
                    onValueChange = { if (it.text.length <= 8) field = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { parsed?.let(onConfirm) }),
                )
                Text(ct("范围 $min ～ $max，超出时取边界值。", "Range $min to $max. Values outside are clamped."),
                    style = MaterialTheme.typography.bodySmall)
                if (min < 0) {
                    TextButton(onClick = {
                        val now = field.text.trim()
                        val flipped = if (now.startsWith("-")) now.drop(1) else "-$now"
                        field = TextFieldValue(flipped, TextRange(flipped.length))
                    }) { Text(ct("切换正负号 +/−", "Toggle sign +/−")) }
                }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null, onClick = { parsed?.let(onConfirm) }) { Text(ct("确定", "OK")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(ct("取消", "Cancel")) } },
    )
}
