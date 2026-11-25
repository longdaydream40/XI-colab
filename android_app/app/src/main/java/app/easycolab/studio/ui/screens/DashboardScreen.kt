package app.easycolab.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easycolab.studio.model.HumanLabels
import app.easycolab.studio.model.SessionPhase
import app.easycolab.studio.ui.theme.GlassBadge
import app.easycolab.studio.ui.theme.GlassCard
import app.easycolab.studio.ui.theme.GlassPrimaryButton
import app.easycolab.studio.ui.theme.GlassSecondaryButton
import app.easycolab.studio.ui.theme.GlassSectionHeader
import app.easycolab.studio.ui.theme.LocalGlassPalette
import app.easycolab.studio.viewmodel.AppDestination
import app.easycolab.studio.viewmodel.ComfyUiState
import app.easycolab.studio.viewmodel.ComfyViewModel
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    isWideLayout: Boolean
) {
    val scroll = rememberScrollState()
    var showStopConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = if (isWideLayout) 22.dp else 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!ui.hasSavedToken) {
            UnconfiguredBannerCard(onGoSettings = { vm.selectDestination(AppDestination.SETTINGS) })
        }

        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1.22f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    SessionHeroCard(
                        ui = ui,
                        vm = vm,
                        onRequestStop = { showStopConfirm = true }
                    )
                    LaunchConfigurationCard(ui = ui, vm = vm)
                }
                Column(
                    modifier = Modifier.weight(0.88f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    BillingUsageCard(ui = ui, vm = vm)
                    PreflightQuickSummaryCard(ui = ui, vm = vm)
                    RecentEventsMiniCard(ui = ui, vm = vm)
                }
            }
        } else {
            SessionHeroCard(
                ui = ui,
                vm = vm,
                onRequestStop = { showStopConfirm = true }
            )
            BillingUsageCard(ui = ui, vm = vm)
            LaunchConfigurationCard(ui = ui, vm = vm)
            PreflightQuickSummaryCard(ui = ui, vm = vm)
            RecentEventsMiniCard(ui = ui, vm = vm)
        }
        Spacer(Modifier.height(12.dp))
    }

    if (showStopConfirm) {
        val pal = LocalGlassPalette.current
        val busy = ui.snapshot.session.busy
        AlertDialog(
            onDismissRequest = { showStopConfirm = false },
            containerColor = pal.glassElevatedTop,
            titleContentColor = pal.textPrimary,
            textContentColor = pal.textSecondary,
            title = { Text("确认停止并释放云端实例？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (busy) {
                        "当前检测到工作台队列或模型下载正在进行中。停机将尽量等待 Google Drive 缓存写回，请确认等待 release_confirmed 后再离开。"
                    } else {
                        "停机将关闭 ComfyUI、尽量等待 Google Drive 写回缓存并通知 Colab 释放显卡以停止计费。"
                    }
                )
            },
            confirmButton = {
                GlassPrimaryButton(
                    text = "确认停机释放",
                    icon = Icons.Rounded.Stop,
                    containerColor = pal.danger,
                    contentColor = androidx.compose.ui.graphics.Color.White,
                    onClick = {
                        showStopConfirm = false
                        vm.stopSession()
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showStopConfirm = false }) {
                    Text("取消", color = pal.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun UnconfiguredBannerCard(onGoSettings: () -> Unit) {
    val pal = LocalGlassPalette.current
    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = "欢迎使用 XIcolab · ComfyUI",
            subtitle = "请先前往「连接与日志」填写控制服务地址与配对令牌，并完成 Google Drive + Colab 双步授权。",
            icon = Icons.Rounded.Shield,
            trailing = {
                GlassPrimaryButton(text = "去配对", onClick = onGoSettings)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionHeroCard(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    onRequestStop: () -> Unit
) {
    val pal = LocalGlassPalette.current
    val session = ui.snapshot.session
    val phase = session.phase

    val (phaseColor, phaseSoft) = when (phase) {
        SessionPhase.RUNNING -> pal.success to pal.successSoft
        SessionPhase.QUEUED, SessionPhase.ALLOCATING, SessionPhase.BOOTING -> pal.info to pal.infoSoft
        SessionPhase.STOPPING, SessionPhase.RELEASE_PENDING -> pal.warning to pal.warningSoft
        SessionPhase.FAILED -> pal.danger to pal.dangerSoft
        SessionPhase.STOPPED -> pal.success to pal.successSoft
        SessionPhase.IDLE -> pal.textSecondary to pal.glassInputBg
    }

    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = "云端实例状态",
            subtitle = HumanLabels.detailLabel(session.detail),
            icon = Icons.Rounded.Cloud,
            trailing = {
                GlassBadge(
                    text = phase.labelZh,
                    accentColor = phaseColor,
                    backgroundColor = phaseSoft,
                    dot = true
                )
            }
        )

        Spacer(Modifier.height(16.dp))

        // Key metrics strip
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricPillTile(label = "显卡规格", value = session.displayGpuLabel)
            MetricPillTile(
                label = "队列任务",
                value = if (phase == SessionPhase.RUNNING) "运行 ${session.queueRunning} · 排队 ${session.queuePending}" else "—"
            )
            MetricPillTile(
                label = "空闲计时",
                value = if (phase == SessionPhase.RUNNING) {
                    "${HumanLabels.formatDurationSeconds(session.idleSeconds)} / ${session.idleMinutes}m"
                } else {
                    "阈值 ${session.idleMinutes}m"
                }
            )
            MetricPillTile(
                label = "单次时限",
                value = "${session.maxRuntimeMinutes} 分钟"
            )
        }

        // Deployment step progress (explicitly labeled as deployment step, NOT time estimate)
        if (phase.isActive || session.progress in 1..99) {
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "部署步骤进度（非耗时估算）",
                    style = MaterialTheme.typography.labelMedium,
                    color = pal.textSecondary
                )
                Text(
                    text = "${session.progress}%",
                    style = MaterialTheme.typography.labelLarge,
                    color = pal.accentPrimary
                )
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { session.progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(99.dp)),
                color = if (phase == SessionPhase.FAILED) pal.danger else pal.accentPrimary,
                trackColor = pal.glassInputBg
            )
        }

        // Flush & Release confirmation badges
        val isSoftTunnelWait = phase == SessionPhase.BOOTING &&
            (session.detail == "waiting_public_tunnel" ||
                session.detail == "checking_authenticated_tunnel" ||
                HumanLabels.isSoftTunnelWait(session.error))
        val hasRealError = !session.error.isNullOrBlank() && !HumanLabels.isSoftTunnelWait(session.error)
        val hasStatusNotices = !session.flush.isNullOrBlank() ||
            session.releaseConfirmed ||
            phase == SessionPhase.RELEASE_PENDING ||
            isSoftTunnelWait ||
            hasRealError

        if (hasStatusNotices) {
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (session.flush) {
                    "confirmed" -> InlineNoticeBox(
                        text = "网盘写回已确认（flush: confirmed），输出目录缓存已落盘。",
                        color = pal.success,
                        bg = pal.successSoft,
                        icon = Icons.Rounded.CheckCircle
                    )
                    "unconfirmed" -> InlineNoticeBox(
                        text = "网盘写回未确认（flush: unconfirmed）：已优先释放避免继续计费，请核对成品是否已同步至 Google Drive。",
                        color = pal.warning,
                        bg = pal.warningSoft,
                        icon = Icons.Rounded.Warning
                    )
                }
                if (phase == SessionPhase.RELEASE_PENDING) {
                    InlineNoticeBox(
                        text = "Colab 正在确认释放该实例，控制端会自动重试回收，确认前先暂停重复开机哦～",
                        color = pal.warning,
                        bg = pal.warningSoft,
                        icon = Icons.Rounded.Warning
                    )
                }
                if (session.releaseConfirmed && (phase == SessionPhase.STOPPED || phase == SessionPhase.FAILED)) {
                    InlineNoticeBox(
                        text = "Colab 已确认该实例不再分配（release_confirmed: true）。",
                        color = pal.success,
                        bg = pal.successSoft,
                        icon = Icons.Rounded.CheckCircle
                    )
                }
                if (isSoftTunnelWait) {
                    InlineNoticeBox(
                        text = "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～",
                        color = pal.info,
                        bg = pal.infoSoft,
                        icon = Icons.Rounded.Cloud
                    )
                }
                if (hasRealError) {
                    InlineNoticeBox(
                        text = HumanLabels.friendlyErrorZh(session.detail, session.error),
                        color = pal.warning,
                        bg = pal.warningSoft,
                        icon = Icons.Rounded.Warning
                    )
                }
            }
        }

        // Mounts list when running
        if (session.mounts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("已验证挂载分类", style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                session.mounts.forEach { mount ->
                    GlassBadge(text = mount, accentColor = pal.accentSecondary, backgroundColor = pal.glassInputBg)
                }
            }
        }

        // Action row
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (phase == SessionPhase.RUNNING && session.workbenchAvailable) {
                GlassPrimaryButton(
                    text = "打开 ComfyUI 画布",
                    icon = Icons.Rounded.Brush,
                    onClick = {
                        vm.loadWorkbench()
                        vm.selectDestination(AppDestination.WORKBENCH)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            if (phase.isActive && phase != SessionPhase.RELEASE_PENDING) {
                GlassSecondaryButton(
                    text = if (ui.isStoppingSession) "正在停机…" else "停止并释放",
                    icon = Icons.Rounded.Stop,
                    tint = pal.danger,
                    enabled = !ui.isStoppingSession && phase != SessionPhase.STOPPING,
                    onClick = onRequestStop,
                    modifier = if (phase == SessionPhase.RUNNING) Modifier else Modifier.weight(1f)
                )
            }
            GlassSecondaryButton(
                text = "刷新",
                icon = Icons.Rounded.Refresh,
                onClick = { vm.refreshStateOnce(silent = false) }
            )
        }

        // Live idle timeout adjuster while running
        if (phase == SessionPhase.RUNNING) {
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = pal.glassBorderTop.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))
            var liveIdle by remember(session.idleMinutes) { mutableStateOf(session.idleMinutes.toFloat()) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "运行中闲置自动关机：${liveIdle.roundToInt()} 分钟",
                    style = MaterialTheme.typography.bodyMedium,
                    color = pal.textPrimary,
                    fontWeight = FontWeight.Medium
                )
                GlassSecondaryButton(
                    text = if (ui.isUpdatingIdle) "保存中…" else "应用时长",
                    enabled = !ui.isUpdatingIdle && liveIdle.roundToInt() != session.idleMinutes,
                    onClick = { vm.applyRunningIdleTimeout(liveIdle.roundToInt()) }
                )
            }
            Slider(
                value = liveIdle,
                onValueChange = { liveIdle = it },
                valueRange = 5f..120f,
                steps = 22,
                colors = SliderDefaults.colors(
                    thumbColor = pal.accentPrimary,
                    activeTrackColor = pal.accentPrimary,
                    inactiveTrackColor = pal.glassInputBg
                )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LaunchConfigurationCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val session = ui.snapshot.session
    val canStart = session.canStartNewSession && ui.hasSavedToken
    val preflightReady = ui.activePreflightId != null

    GlassCard {
        GlassSectionHeader(
            title = "选择显卡并开机",
            subtitle = "显卡选项仅表示目标规格，不代表 Google Colab 实时库存；不自动重试开机。",
            icon = Icons.Rounded.Memory
        )

        Spacer(Modifier.height(14.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ui.capabilities.gpuChoices.forEach { gpu ->
                val selected = ui.selectedGpu == gpu
                val shape = RoundedCornerShape(pal.controlRadius)
                val bg = if (selected) pal.accentSoftBg else pal.glassInputBg.copy(alpha = 0.72f)
                val borderColor = if (selected) pal.accentPrimary else pal.glassBorderTop
                Column(
                    modifier = Modifier
                        .clip(shape)
                        .background(bg)
                        .border(if (selected) 1.5.dp else 1.dp, borderColor, shape)
                        .clickable(enabled = canStart) { vm.selectGpu(gpu) }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = gpu,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) pal.accentPrimary else pal.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when (gpu) {
                            "G4" -> "RTX PRO 6000"
                            "H100" -> "旗舰大显存"
                            "A100" -> "高吞吐算力"
                            "L4" -> "均衡推荐"
                            "T4" -> "轻量验证"
                            else -> "目标规格"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // High memory toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(pal.controlRadius))
                .background(pal.glassInputBg.copy(alpha = 0.65f))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("请求大内存运行时 (high_memory)", style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, fontWeight = FontWeight.Medium)
                Text("加载超大权重或复杂节点时建议开启", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
            }
            Switch(
                checked = ui.highMemory,
                onCheckedChange = { vm.setHighMemory(it) },
                enabled = canStart,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = pal.onAccentPrimary,
                    checkedTrackColor = pal.accentPrimary
                )
            )
        }

        Spacer(Modifier.height(14.dp))

        // Idle timeout slider (5 - 120)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("闲置自动关机 (5–120 分钟)", style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary)
            Text("${ui.idleMinutes} 分钟", style = MaterialTheme.typography.labelLarge, color = pal.accentPrimary)
        }
        Slider(
            value = ui.idleMinutes.toFloat(),
            onValueChange = { vm.setIdleMinutesDraft(it.roundToInt()) },
            valueRange = 5f..120f,
            steps = 22,
            enabled = canStart,
            colors = SliderDefaults.colors(
                thumbColor = pal.accentPrimary,
                activeTrackColor = pal.accentPrimary,
                inactiveTrackColor = pal.glassInputBg
            )
        )

        // Max runtime slider (20 - 720)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("单次最长运行上限 (20–720 分钟)", style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary)
            Text("${ui.maxRuntimeMinutes} 分钟", style = MaterialTheme.typography.labelLarge, color = pal.accentSecondary)
        }
        Slider(
            value = ui.maxRuntimeMinutes.toFloat(),
            onValueChange = { vm.setMaxRuntimeMinutesDraft(it.roundToInt()) },
            valueRange = 20f..720f,
            steps = 34,
            enabled = canStart,
            colors = SliderDefaults.colors(
                thumbColor = pal.accentSecondary,
                activeTrackColor = pal.accentSecondary,
                inactiveTrackColor = pal.glassInputBg
            )
        )
        Text(
            text = "到达最长时限后，即使队列仍忙也会开始写回收尾并释放实例。",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )

        Spacer(Modifier.height(16.dp))

        if (session.phase == SessionPhase.RELEASE_PENDING) {
            InlineNoticeBox(
                text = "当前处于 release_pending，暂不提供开机入口，待 Colab 确认释放后自动恢复。",
                color = pal.warning,
                bg = pal.warningSoft,
                icon = Icons.Rounded.Warning
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlassSecondaryButton(
                    text = if (ui.isPreflighting) "预检中…" else "网盘预检（可选）",
                    icon = Icons.Rounded.Tune,
                    enabled = !ui.isPreflighting && ui.hasSavedToken,
                    onClick = { vm.runPreflight() }
                )
                GlassPrimaryButton(
                    text = if (ui.isStartingSession) "提交开机中…" else "启动 ${ui.selectedGpu} 实例",
                    icon = Icons.Rounded.PlayArrow,
                    enabled = canStart && !ui.isStartingSession,
                    onClick = { vm.startSession() },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BillingUsageCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val usage = ui.snapshot.usage

    GlassCard {
        GlassSectionHeader(
            title = "Colab 账号算力额度",
            subtitle = "账号总账单速率（非单实例估算）",
            icon = Icons.Rounded.AccountBalanceWallet,
            trailing = {
                GlassSecondaryButton(
                    text = if (ui.isRefreshingUsage) "…" else "刷新",
                    enabled = !ui.isRefreshingUsage && ui.hasSavedToken,
                    onClick = { vm.refreshUsage() }
                )
            }
        )

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .padding(14.dp)
            ) {
                Text("剩余计算单元", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = usage.balance?.let { String.format(Locale.US, "%.2f CU", it) } ?: "—",
                    style = MaterialTheme.typography.headlineSmall,
                    color = pal.accentPrimary
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .padding(14.dp)
            ) {
                Text("总消耗速率 / 活跃分配", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = usage.unitsPerHour?.let { String.format(Locale.US, "%.2f CU/h", it) } ?: "—",
                    style = MaterialTheme.typography.titleLarge,
                    color = pal.textPrimary
                )
                Text(
                    text = "活跃实例：${usage.activeAssignments ?: 0} 个",
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textMuted
                )
            }
        }

        if (usage.stale || !usage.error.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(
                text = "当前显示的是缓存旧值或空指标（stale: ${usage.stale}），开机前后端会自动复核实时付费余额。",
                color = pal.warning,
                bg = pal.warningSoft,
                icon = Icons.Rounded.Warning
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Drive：${ui.snapshot.google.drive ?: "未授权"}",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Colab：${ui.snapshot.google.colab ?: "未授权"}",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun PreflightQuickSummaryCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val preflight = ui.preflight
    val remaining = ui.preflightRemainingSec

    GlassCard {
        GlassSectionHeader(
            title = "开机前网盘预检",
            subtitle = "已配置 ${ui.snapshot.mappings.folders.size} 个目录分类",
            icon = Icons.Rounded.Schedule,
            trailing = {
                GlassSecondaryButton(
                    text = "管理映射",
                    onClick = { vm.selectDestination(AppDestination.MAPPINGS) }
                )
            }
        )
        Spacer(Modifier.height(12.dp))
        when {
            preflight == null -> {
                Text(
                    text = "网盘预检现已改为自愿可选～配好目录映射后可以直接点开机，也可以随时点「网盘预检（可选）」做一次体检哦。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = pal.textSecondary
                )
            }
            preflight.ok && remaining > 0L -> {
                InlineNoticeBox(
                    text = "预检通过啦 · 已解析 ${preflight.folders.size} 个真实目录 · 剩余有效期 ${HumanLabels.formatDurationSeconds(remaining.toInt())}",
                    color = pal.success,
                    bg = pal.successSoft,
                    icon = Icons.Rounded.CheckCircle
                )
            }
            preflight.ok -> {
                InlineNoticeBox(
                    text = "上次预检已经超过 10 分钟啦，可以直接开机，也可以按需重新做一次预检哦～",
                    color = pal.info,
                    bg = pal.infoSoft,
                    icon = Icons.Rounded.Warning
                )
            }
            else -> {
                InlineNoticeBox(
                    text = "预检发现了 ${preflight.errors.size} 处小问题：${preflight.errors.entries.firstOrNull()?.let { "${it.key}: ${HumanLabels.friendlyErrorZh(null, it.value)}" } ?: ""}",
                    color = pal.warning,
                    bg = pal.warningSoft,
                    icon = Icons.Rounded.Warning
                )
            }
        }
    }
}

@Composable
private fun RecentEventsMiniCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(
            title = "最近控制事件",
            subtitle = if (ui.snapshot.archivePending > 0) "待归档网盘队列：${ui.snapshot.archivePending} 条" else "所有归档队列已清空",
            icon = Icons.Rounded.History,
            trailing = {
                GlassSecondaryButton(
                    text = "全部日志",
                    onClick = { vm.selectDestination(AppDestination.SETTINGS) }
                )
            }
        )
        Spacer(Modifier.height(10.dp))
        val recent = ui.visibleEvents.takeLast(5).reversed()
        if (recent.isEmpty()) {
            Text("暂无事件记录", style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.forEach { ev ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.65f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = HumanLabels.eventTitleZh(ev.event) + (ev.detail?.let { " · ${HumanLabels.detailLabel(it)}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.textPrimary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = ev.friendlyError ?: ev.taskSummary ?: ev.reason?.let { HumanLabels.detailLabel(it) }
                            if (!sub.isNullOrBlank()) {
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = pal.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = ev.at.substringAfter("T").removeSuffix("+00:00").take(8),
                            style = MaterialTheme.typography.labelMedium,
                            color = pal.textMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricPillTile(label: String, value: String) {
    val pal = LocalGlassPalette.current
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(pal.controlRadius))
            .background(pal.glassInputBg.copy(alpha = 0.72f))
            .border(1.dp, pal.glassBorderTop.copy(alpha = 0.65f), RoundedCornerShape(pal.controlRadius))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary, fontSize = 11.5.sp)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = pal.textPrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun InlineNoticeBox(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    bg: androidx.compose.ui.graphics.Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(pal.controlRadius))
            .background(bg)
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(pal.controlRadius))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = pal.textPrimary)
    }
}
