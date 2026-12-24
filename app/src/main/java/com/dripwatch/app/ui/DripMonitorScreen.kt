package com.dripwatch.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.dripwatch.app.detection.DripMetrics
import com.dripwatch.app.detection.MonitorStatus
import com.dripwatch.app.ui.components.CameraPreviewSurface
import com.dripwatch.app.ui.components.RoiOverlay
import com.dripwatch.app.ui.components.SettingsBottomSheet
import com.dripwatch.app.ui.components.SignalWaveformCard
import com.dripwatch.app.ui.theme.AmberWarn
import com.dripwatch.app.ui.theme.CoralAlert
import com.dripwatch.app.ui.theme.CyanAccent
import com.dripwatch.app.ui.theme.EmeraldOk
import com.dripwatch.app.ui.theme.HudSurface
import com.dripwatch.app.ui.theme.IceText
import com.dripwatch.app.ui.theme.ObsidianBg
import com.dripwatch.app.ui.theme.SlateMuted
import com.dripwatch.app.viewmodel.DripMonitorViewModel
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DripMonitorScreen(
    viewModel: DripMonitorViewModel
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var analyzerResetCounter by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // 1. Live camera preview or simulation canvas background
        if (uiState.isSimulationMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF0A1929), Color(0xFF06101B), ObsidianBg)
                        )
                    )
            )
        } else if (hasCameraPermission) {
            CameraPreviewSurface(
                roi = uiState.roi,
                config = uiState.config,
                isPaused = uiState.isPaused,
                isTorchEnabled = uiState.isTorchEnabled,
                linearZoom = uiState.linearZoom,
                resetTrigger = analyzerResetCounter,
                unlockTrigger = uiState.unlockTrigger,
                onFrameAnalyzed = viewModel::onCameraFrameAnalyzed,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CameraPermissionPrompt(
                onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onStartSimulation = { viewModel.toggleSimulationMode() }
            )
        }

        // 2. Interactive ROI targeting overlay (locked against accidental touches during shake lock)
        if (hasCameraPermission || uiState.isSimulationMode) {
            RoiOverlay(
                roi = uiState.roi,
                status = uiState.metrics.status,
                dropFlashCounter = uiState.dropFlashCounter,
                isLocked = uiState.isShakeLocked,
                isSimulationMode = uiState.isSimulationMode,
                simulatedRate = uiState.simulatedTargetRate,
                onRoiChanged = viewModel::updateRoi,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 3. Top HUD Bar
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    status = uiState.metrics.status,
                    isSimulation = uiState.isSimulationMode
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Quick toggle for Shake Auto-Lock (or tap to unlock when locked)
                    HudIconButton(
                        onClick = {
                            if (uiState.isShakeLocked) {
                                viewModel.unlockShakeLock()
                            } else {
                                viewModel.toggleShakeAutoLock()
                            }
                        },
                        active = uiState.config.enableShakeAutoLock || uiState.isShakeLocked,
                        activeColor = if (uiState.isShakeLocked) AmberWarn else CyanAccent
                    ) {
                        Icon(
                            imageVector = if (uiState.config.enableShakeAutoLock || uiState.isShakeLocked) {
                                Icons.Rounded.Lock
                            } else {
                                Icons.Rounded.LockOpen
                            },
                            contentDescription = "抖动自动锁定",
                            tint = when {
                                uiState.isShakeLocked -> AmberWarn
                                uiState.config.enableShakeAutoLock -> CyanAccent
                                else -> SlateMuted
                            },
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    if (!uiState.isSimulationMode && hasCameraPermission) {
                        HudIconButton(
                            onClick = { viewModel.toggleTorch() },
                            active = uiState.isTorchEnabled,
                            activeColor = AmberWarn
                        ) {
                            Icon(
                                imageVector = if (uiState.isTorchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                contentDescription = "补光灯",
                                tint = if (uiState.isTorchEnabled) AmberWarn else IceText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    HudIconButton(
                        onClick = { viewModel.toggleSimulationMode() },
                        active = uiState.isSimulationMode
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Science,
                            contentDescription = "模拟模式",
                            tint = if (uiState.isSimulationMode) CyanAccent else IceText,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    HudIconButton(onClick = { viewModel.resetRoiToDefault() }) {
                        Icon(
                            imageVector = Icons.Rounded.CenterFocusWeak,
                            contentDescription = "重置框选区",
                            tint = IceText,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    HudIconButton(onClick = { viewModel.setSettingsOpen(true) }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "参数设置",
                            tint = IceText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Alignment helper tip + simulated shake test trigger
            if (hasCameraPermission || uiState.isSimulationMode) {
                Row(
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            uiState.isShakeLocked -> "检测框与读数已锁定，防止抖动误触发"
                            uiState.isSimulationMode -> "演示模式：合成液滴信号运行中"
                            else -> "拖动检测框对准滴管液滴下落区，右下圆点调大小"
                        },
                        color = if (uiState.isShakeLocked) AmberWarn else IceText.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )

                    if (uiState.isSimulationMode && !uiState.isPaused) {
                        FilledTonalButton(
                            onClick = { viewModel.triggerSimulatedShake() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Vibration,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "测试抖动", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // 4. Bottom Telemetry & Controls HUD
        if (hasCameraPermission || uiState.isSimulationMode) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(HudSurface)
                    .border(
                        width = 1.dp,
                        color = if (uiState.isShakeLocked) {
                            AmberWarn.copy(alpha = 0.55f)
                        } else {
                            Color.White.copy(alpha = 0.10f)
                        },
                        shape = RoundedCornerShape(22.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Active Shake Auto-Lock Banner with stability recovery bar & manual unlock
                if (uiState.isShakeLocked) {
                    ShakeAutoLockBanner(
                        autoUnlockEnabled = uiState.config.shakeLockAutoUnlock,
                        settleSeconds = uiState.config.shakeSettleSeconds,
                        settleProgress = uiState.shakeSettleProgress,
                        onUnlock = { viewModel.unlockShakeLock() }
                    )
                }

                // Hero metrics: Drops/min and mL/h
                MetricsHeroRow(
                    metrics = uiState.metrics,
                    targetMin = uiState.config.targetMinRate,
                    targetMax = uiState.config.targetMaxRate,
                    dropFactor = uiState.config.dropFactor
                )

                // Secondary metrics strip
                SecondaryMetricsStrip(metrics = uiState.metrics)

                // Real-time optical waveform
                SignalWaveformCard(
                    samples = uiState.waveform,
                    fps = uiState.fps,
                    stabilityScore = uiState.metrics.stabilityScore
                )

                // Compact zoom control (when live camera active)
                if (!uiState.isSimulationMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "变焦",
                            color = SlateMuted,
                            fontSize = 11.sp
                        )
                        Slider(
                            value = uiState.linearZoom,
                            onValueChange = viewModel::updateZoom,
                            modifier = Modifier
                                .weight(1f)
                                .height(24.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = CyanAccent,
                                activeTrackColor = CyanAccent
                            )
                        )
                        Text(
                            text = String.format(Locale.US, "%.1fx", 1f + uiState.linearZoom * 3f),
                            color = IceText,
                            fontSize = 11.sp,
                            modifier = Modifier.width(34.dp),
                            textAlign = TextAlign.End
                        )
                    }
                }

                // Bottom action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.togglePause() },
                        modifier = Modifier.weight(1.1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (uiState.isPaused) EmeraldOk else CyanAccent,
                            contentColor = ObsidianBg
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (uiState.isPaused) "继续" else "暂停",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    FilledTonalButton(
                        onClick = { viewModel.recordManualDrop() },
                        modifier = Modifier.weight(1.1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "手动记滴", fontSize = 13.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            analyzerResetCounter++
                            viewModel.resetSession()
                        },
                        modifier = Modifier.weight(0.85f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(text = "重置", fontSize = 13.sp)
                    }
                }
            }
        }

        // 5. Settings Bottom Sheet
        if (uiState.isSettingsOpen) {
            SettingsBottomSheet(
                config = uiState.config,
                isSimulationMode = uiState.isSimulationMode,
                simulatedRate = uiState.simulatedTargetRate,
                onUpdateConfig = viewModel::updateConfig,
                onToggleSimulation = viewModel::toggleSimulationMode,
                onUpdateSimulatedRate = viewModel::updateSimulatedRate,
                onDismiss = { viewModel.setSettingsOpen(false) }
            )
        }
    }
}

@Composable
private fun ShakeAutoLockBanner(
    autoUnlockEnabled: Boolean,
    settleSeconds: Float,
    settleProgress: Float,
    onUnlock: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AmberWarn.copy(alpha = 0.14f))
            .border(1.dp, AmberWarn.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = AmberWarn,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = "抖动已自动锁定",
                        color = AmberWarn,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val subtitle = when {
                        !autoUnlockEnabled -> "稳住手机后点击右侧按钮手动解锁"
                        settleProgress > 0.02f -> {
                            val remain = (settleSeconds * (1f - settleProgress)).coerceAtLeast(0.1f)
                            String.format(Locale.US, "画面已稳定，约 %.1f 秒后自动恢复", remain)
                        }
                        else -> "请稳住手机，保持稳定后将自动解锁"
                    }
                    Text(
                        text = subtitle,
                        color = IceText.copy(alpha = 0.85f),
                        fontSize = 11.sp
                    )
                }
            }

            Button(
                onClick = onUnlock,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AmberWarn,
                    contentColor = ObsidianBg
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "立即解锁",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (autoUnlockEnabled) {
            LinearProgressIndicator(
                progress = { settleProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = AmberWarn,
                trackColor = Color.White.copy(alpha = 0.14f)
            )
        }
    }
}

@Composable
private fun StatusPill(
    status: MonitorStatus,
    isSimulation: Boolean
) {
    val (label, color) = when (status) {
        MonitorStatus.CALIBRATING -> "背景校准中…" to CyanAccent
        MonitorStatus.WAITING -> "等待液滴下落" to CyanAccent
        MonitorStatus.NORMAL -> "滴速正常" to EmeraldOk
        MonitorStatus.TOO_FAST -> "警告：滴速过快" to CoralAlert
        MonitorStatus.TOO_SLOW -> "提醒：滴速过慢" to AmberWarn
        MonitorStatus.STALLED -> "报警：疑似停滴/滴完" to CoralAlert
        MonitorStatus.UNSTABLE_CAMERA -> "画面抖动，请稳住手机" to AmberWarn
        MonitorStatus.SHAKE_LOCKED -> "抖动已自动锁定" to AmberWarn
        MonitorStatus.PAUSED -> "监测已暂停" to SlateMuted
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .border(1.dp, color.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (status == MonitorStatus.SHAKE_LOCKED) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
        Text(
            text = if (isSimulation) "[模拟] $label" else label,
            color = IceText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun HudIconButton(
    onClick: () -> Unit,
    active: Boolean = false,
    activeColor: Color = CyanAccent,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(
                if (active) activeColor.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.55f)
            )
            .border(
                width = 1.dp,
                color = if (active) activeColor.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.14f),
                shape = CircleShape
            )
    ) {
        content()
    }
}

@Composable
private fun MetricsHeroRow(
    metrics: DripMetrics,
    targetMin: Int,
    targetMax: Int,
    dropFactor: Int
) {
    val rateColor = when (metrics.status) {
        MonitorStatus.NORMAL -> EmeraldOk
        MonitorStatus.TOO_FAST, MonitorStatus.STALLED -> CoralAlert
        MonitorStatus.TOO_SLOW, MonitorStatus.SHAKE_LOCKED -> AmberWarn
        else -> IceText
    }
    val rateText = if (metrics.dropsPerMinute > 0.1f) {
        metrics.dropsPerMinute.roundToInt().toString()
    } else {
        "--"
    }
    val mlPerHourText = if (metrics.mlPerHour > 0.1f) {
        String.format(Locale.US, "%.0f", metrics.mlPerHour)
    } else {
        "--"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = rateText,
                    color = rateColor,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "滴/分",
                    color = SlateMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            Text(
                text = "目标区间 $targetMin–$targetMax 滴/分 · 系数 ${dropFactor}滴/mL",
                color = SlateMuted,
                fontSize = 11.sp
            )
        }

        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = mlPerHourText,
                    color = CyanAccent,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "mL/h",
                    color = SlateMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            val etaText = formatEta(metrics.estimatedRemainingMinutes)
            Text(
                text = "预计剩余 $etaText",
                color = IceText.copy(alpha = 0.85f),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun SecondaryMetricsStrip(metrics: DripMetrics) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        MiniStat(label = "累计液滴", value = "${metrics.totalDrops} 滴")
        MiniStat(
            label = "已输约",
            value = String.format(Locale.US, "%.1f mL", metrics.infusedVolumeMl)
        )
        MiniStat(
            label = "滴液间隔",
            value = metrics.lastIntervalMs?.let { String.format(Locale.US, "%.2f s", it / 1000f) } ?: "--"
        )
        MiniStat(
            label = "距上次",
            value = metrics.secondsSinceLastDrop?.let { String.format(Locale.US, "%.1f s", it) } ?: "--"
        )
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, color = SlateMuted, fontSize = 10.sp)
        Text(
            text = value,
            color = IceText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun CameraPermissionPrompt(
    onRequestPermission: () -> Unit,
    onStartSimulation: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.WaterDrop,
                contentDescription = null,
                tint = CyanAccent,
                modifier = Modifier.size(56.dp)
            )
            Text(
                text = "需要相机权限以实时监测吊瓶滴速",
                color = IceText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = "所有图像仅在手机本地实时分析，不会录像、保存或上传任何画面。",
                color = SlateMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CyanAccent,
                    contentColor = ObsidianBg
                )
            ) {
                Text("授予相机权限", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = onStartSimulation) {
                Text("先体验演示模拟模式")
            }
        }
    }
}

private fun formatEta(minutes: Float?): String {
    if (minutes == null || minutes <= 0f) return "--"
    val totalMin = minutes.roundToInt()
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}小时${m}分" else "${m}分钟"
}
