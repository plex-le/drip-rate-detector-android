package com.dripwatch.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dripwatch.app.detection.DetectionConfig
import com.dripwatch.app.ui.theme.AmberWarn
import com.dripwatch.app.ui.theme.CyanAccent
import com.dripwatch.app.ui.theme.HudCard
import com.dripwatch.app.ui.theme.IceText
import com.dripwatch.app.ui.theme.SlateMuted
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsBottomSheet(
    config: DetectionConfig,
    isSimulationMode: Boolean,
    simulatedRate: Int,
    onUpdateConfig: ((DetectionConfig) -> DetectionConfig) -> Unit,
    onToggleSimulation: () -> Unit,
    onUpdateSimulatedRate: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HudCard
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "监测参数设置",
                color = IceText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )

            // 1. Drop factor
            SectionTitle("输液器点滴系数 (滴/mL)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    10 to "10 (输血/大滴)",
                    15 to "15 (普通)",
                    20 to "20 (常用成人)",
                    60 to "60 (微滴/儿科)"
                ).forEach { (factor, label) ->
                    FilterChip(
                        selected = config.dropFactor == factor,
                        onClick = { onUpdateConfig { it.copy(dropFactor = factor) } },
                        label = { Text(label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CyanAccent.copy(alpha = 0.22f),
                            selectedLabelColor = CyanAccent
                        )
                    )
                }
            }

            // 2. Target drip rate range
            SectionTitle("目标滴速范围：${config.targetMinRate} – ${config.targetMaxRate} 滴/分")
            RangeSlider(
                value = config.targetMinRate.toFloat()..config.targetMaxRate.toFloat(),
                onValueChange = { range ->
                    val minR = range.start.roundToInt().coerceIn(5, 160)
                    val maxR = range.endInclusive.roundToInt().coerceAtLeast(minR + 5).coerceAtMost(180)
                    onUpdateConfig { it.copy(targetMinRate = minR, targetMaxRate = maxR) }
                },
                valueRange = 5f..180f
            )

            // 3. Remaining volume for ETA
            val volLabel = if (config.remainingVolumeMl <= 0f) "关闭" else "${config.remainingVolumeMl.roundToInt()} mL"
            SectionTitle("当前药液总量/剩余量：$volLabel")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0f to "关闭", 100f to "100mL", 250f to "250mL", 500f to "500mL").forEach { (vol, label) ->
                    FilterChip(
                        selected = config.remainingVolumeMl.roundToInt() == vol.roundToInt(),
                        onClick = { onUpdateConfig { it.copy(remainingVolumeMl = vol) } },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }
            Slider(
                value = config.remainingVolumeMl,
                onValueChange = { v ->
                    onUpdateConfig { it.copy(remainingVolumeMl = (v / 10f).roundToInt() * 10f) }
                },
                valueRange = 0f..1000f
            )

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // 4. Detection sensitivity & refractory period
            SectionTitle("光学检测灵敏度：${(config.sensitivity * 100).roundToInt()}%")
            Slider(
                value = config.sensitivity,
                onValueChange = { s -> onUpdateConfig { it.copy(sensitivity = s) } },
                valueRange = 0.1f..0.95f
            )

            SectionTitle("防重计冷却间隔：${config.refractoryPeriodMs} ms")
            Slider(
                value = config.refractoryPeriodMs.toFloat(),
                onValueChange = { ms ->
                    onUpdateConfig { it.copy(refractoryPeriodMs = (ms / 10f).roundToInt() * 10L) }
                },
                valueRange = 150f..450f
            )

            SectionTitle("停滴/堵塞报警超时：${config.stallTimeoutSec} 秒")
            Slider(
                value = config.stallTimeoutSec.toFloat(),
                onValueChange = { sec ->
                    onUpdateConfig { it.copy(stallTimeoutSec = sec.roundToInt()) }
                },
                valueRange = 5f..30f
            )

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // 5. Shake Auto-Lock
            ToggleRow(
                title = "抖动自动锁定",
                subtitle = "检测到手机晃动时自动锁定检测框与当前读数，防止误计数和误报警",
                checked = config.enableShakeAutoLock,
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(enableShakeAutoLock = enabled) } }
            )
            if (config.enableShakeAutoLock) {
                ToggleRow(
                    title = "画面稳定后自动解锁",
                    subtitle = "关闭后需在主界面点击“立即解锁”手动恢复监测",
                    checked = config.shakeLockAutoUnlock,
                    onCheckedChange = { auto -> onUpdateConfig { it.copy(shakeLockAutoUnlock = auto) } }
                )
                if (config.shakeLockAutoUnlock) {
                    SectionTitle(
                        text = String.format(
                            java.util.Locale.US,
                            "自动解锁稳定时长：%.1f 秒",
                            config.shakeSettleSeconds
                        )
                    )
                    Slider(
                        value = config.shakeSettleSeconds,
                        onValueChange = { sec ->
                            val snapped = (sec * 2f).roundToInt() / 2f
                            onUpdateConfig { it.copy(shakeSettleSeconds = snapped.coerceIn(1.0f, 5.0f)) }
                        },
                        valueRange = 1.0f..5.0f
                    )
                }
                SectionTitle("抖动触发灵敏度：${(config.shakeSensitivity * 100).roundToInt()}%")
                Slider(
                    value = config.shakeSensitivity,
                    onValueChange = { s -> onUpdateConfig { it.copy(shakeSensitivity = s) } },
                    valueRange = 0.1f..0.95f
                )
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // 6. Alerts
            ToggleRow(
                title = "异常声音提示",
                subtitle = "停滴、过快或过慢时发出提示音",
                checked = config.enableSoundAlert,
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(enableSoundAlert = enabled) } }
            )
            ToggleRow(
                title = "异常震动提醒",
                subtitle = "检测到异常状态时震动提醒",
                checked = config.enableVibration,
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(enableVibration = enabled) } }
            )

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // 6. Demo Simulation Mode
            ToggleRow(
                title = "演示模拟模式",
                subtitle = "无需真实吊瓶，生成模拟液滴信号测试界面与报警",
                checked = isSimulationMode,
                onCheckedChange = { onToggleSimulation() }
            )
            if (isSimulationMode) {
                SectionTitle("模拟滴速：$simulatedRate 滴/分")
                Slider(
                    value = simulatedRate.toFloat(),
                    onValueChange = { onUpdateSimulatedRate(it.roundToInt()) },
                    valueRange = 10f..140f
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "免责声明：本应用仅通过手机摄像头光学变化辅助估算滴速，受光线、抖动、气泡等因素影响，测量结果仅供参考，严禁替代专业医疗监护设备及医护人员判断。",
                color = AmberWarn.copy(alpha = 0.85f),
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = IceText,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, color = IceText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = SlateMuted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
