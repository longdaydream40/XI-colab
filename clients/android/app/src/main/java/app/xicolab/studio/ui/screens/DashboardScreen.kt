package app.xicolab.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.CloudDownload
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.GlassCard
import app.xicolab.studio.ui.theme.GlassPrimaryButton
import app.xicolab.studio.ui.theme.GlassSecondaryButton
import app.xicolab.studio.ui.theme.GlassSectionHeader
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.viewmodel.AppDestination
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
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
                Column(modifier = Modifier.weight(1.22f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SessionHeroCard(ui = ui, vm = vm, onRequestStop = { showStopConfirm = true })
                    LaunchConfigurationCard(ui = ui, vm = vm)
                }
                Column(modifier = Modifier.weight(0.88f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    BillingUsageCard(ui = ui, vm = vm)
                    PreflightQuickSummaryCard(ui = ui, vm = vm)
                    RecentEventsMiniCard(ui = ui, vm = vm)
                }
            }
        } else {
            SessionHeroCard(ui = ui, vm = vm, onRequestStop = { showStopConfirm = true })
            LaunchConfigurationCard(ui = ui, vm = vm)
            BillingUsageCard(ui = ui, vm = vm)
            PreflightQuickSummaryCard(ui = ui, vm = vm)
            RecentEventsMiniCard(ui = ui, vm = vm)
        }
        Spacer(Modifier.height(12.dp))
    }

    if (showStopConfirm) {
        val pal = LocalGlassPalette.current
        val busy = ui.activeSession.busy
        AlertDialog(
            onDismissRequest = { showStopConfirm = false },
            containerColor = pal.glassElevatedTop,
            titleContentColor = pal.textPrimary,
            textContentColor = pal.textSecondary,
            title = { Text(t("确认停止实例？", "Stop Instance?"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (busy) t("当前实例仍有任务或下载在运行，确认停止并释放云端资源吗？", "Tasks or downloads are running on this instance. Stop and release it anyway?")
                    else t("将保存网盘缓存并释放当前云端实例。", "Pending Drive writes will be flushed before releasing the cloud runtime.")
                )
            },
            confirmButton = {
                GlassPrimaryButton(
                    text = t("确认停止", "Stop & Release"),
                    icon = Icons.Rounded.Stop,
                    containerColor = pal.danger,
                    contentColor = Color.White,
                    onClick = {
                        showStopConfirm = false
                        vm.stopSession()
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showStopConfirm = false }) {
                    Text(t("取消", "Cancel"), color = pal.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun UnconfiguredBannerCard(onGoSettings: () -> Unit) {
    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = t("欢迎使用 XIcolab", "Welcome to XIcolab"),
            subtitle = t("请先在设置页连接控制端并完成 Google 授权，即可一键启动实例。", "Connect your controller and authorize Google in Settings to launch instances."),
            icon = Icons.Rounded.Shield,
            trailing = { GlassPrimaryButton(text = t("去设置", "Settings"), onClick = onGoSettings) }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionHeroCard(ui: ComfyUiState, vm: ComfyViewModel, onRequestStop: () -> Unit) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    val session = ui.activeSession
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
            title = t("当前实例状态", "Instance Status"),
            subtitle = HumanLabels.detailLabel(session.detail, en),
            icon = Icons.Rounded.Cloud,
            trailing = { GlassBadge(text = phase.label(en), accentColor = phaseColor, backgroundColor = phaseSoft, dot = true) }
        )

        Spacer(Modifier.height(14.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricPillTile(t("运行规格", "Runtime"), session.displayGpuLabel(en))
            MetricPillTile(
                t("任务队列", "Queue"),
                if (phase == SessionPhase.RUNNING) {
                    if (session.isCpuDownloadOnly) {
                        val dlCount = session.tasks.values.count { it.isRunning }
                        t("下载中 $dlCount", "Downloading $dlCount")
                    } else {
                        t("运行 ${session.queueRunning} · 排队 ${session.queuePending}", "Run ${session.queueRunning} · Queued ${session.queuePending}")
                    }
                } else "—"
            )
            MetricPillTile(
                t("空闲计时", "Idle Timer"),
                if (phase == SessionPhase.RUNNING) "${HumanLabels.formatDurationSeconds(session.idleSeconds)} / ${session.idleMinutes}m"
                else "${session.idleMinutes}m"
            )
            MetricPillTile(t("运行时限", "Max Runtime"), "${session.maxRuntimeMinutes} " + t("分钟", "min"))
        }

        if (phase.isActive && phase != SessionPhase.RUNNING) {
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(t("部署进度", "Setup Progress"), style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
                Text("${session.progress}%", style = MaterialTheme.typography.labelLarge, color = pal.accentPrimary)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { session.progress / 100f },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(99.dp)),
                color = pal.accentPrimary,
                trackColor = pal.glassInputBg
            )
        }

        val isRetrying503 = phase == SessionPhase.ALLOCATING && session.detail == "retrying_allocation"
        val isSoftTunnelWait = phase == SessionPhase.BOOTING &&
            (session.detail == "waiting_public_tunnel" || session.detail == "checking_authenticated_tunnel" || HumanLabels.isSoftTunnelWait(session.error))
        val hasRealError = !session.error.isNullOrBlank() && !HumanLabels.isSoftTunnelWait(session.error)

        if (!session.flush.isNullOrBlank() || session.releaseConfirmed || phase == SessionPhase.RELEASE_PENDING || isRetrying503 || isSoftTunnelWait || hasRealError) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isRetrying503) {
                    InlineNoticeBox(
                        t("Colab 暂时繁忙（503），正在自动第 ${session.retryAttempt} 次重试开卡…", "Colab is busy (503). Auto-retry #${session.retryAttempt} in progress..."),
                        pal.info, pal.infoSoft, Icons.Rounded.Cloud
                    )
                }
                if (isSoftTunnelWait) {
                    InlineNoticeBox(t("正在等待安全访问通道就绪，马上就好～", "Waiting for secure tunnel to go live..."), pal.info, pal.infoSoft, Icons.Rounded.Cloud)
                }
                when (session.flush) {
                    "confirmed" -> InlineNoticeBox(t("网盘文件已全部写回。", "All Drive writes synced."), pal.success, pal.successSoft, Icons.Rounded.CheckCircle)
                    "unconfirmed" -> InlineNoticeBox(t("已优先释放避免计费，请检查网盘最新文件。", "Released promptly; please check your Drive files."), pal.warning, pal.warningSoft, Icons.Rounded.Warning)
                }
                if (phase == SessionPhase.RELEASE_PENDING) {
                    InlineNoticeBox(t("正在等待 Colab 确认释放…", "Waiting for Colab release confirmation..."), pal.warning, pal.warningSoft, Icons.Rounded.Warning)
                }
                if (session.releaseConfirmed && (phase == SessionPhase.STOPPED || phase == SessionPhase.FAILED)) {
                    InlineNoticeBox(t("实例已确认释放。", "Instance release confirmed."), pal.success, pal.successSoft, Icons.Rounded.CheckCircle)
                }
                if (hasRealError) {
                    InlineNoticeBox(HumanLabels.friendlyError(session.detail, session.error, en), pal.warning, pal.warningSoft, Icons.Rounded.Warning)
                }
            }
        }

        if (session.mounts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(t("已挂载目录", "Mounted Folders"), style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                session.mounts.forEach { mount -> GlassBadge(mount, pal.accentSecondary, pal.glassInputBg) }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (phase == SessionPhase.RUNNING && session.workbenchAvailable) {
                GlassPrimaryButton(
                    text = t("打开 ComfyUI 画布", "Open Canvas"),
                    icon = Icons.Rounded.Brush,
                    onClick = {
                        vm.loadWorkbench()
                        vm.selectDestination(AppDestination.WORKBENCH)
                    },
                    modifier = Modifier.weight(1f)
                )
            } else if (phase == SessionPhase.RUNNING && session.isCpuDownloadOnly) {
                GlassPrimaryButton(
                    text = t("去下载模型", "Download Models"),
                    icon = Icons.Rounded.CloudDownload,
                    onClick = { vm.selectDestination(AppDestination.DOWNLOADS) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (phase.isActive && phase != SessionPhase.RELEASE_PENDING) {
                GlassSecondaryButton(
                    text = if (ui.isStoppingSession) t("停止中…", "Stopping...") else t("停止释放", "Stop"),
                    icon = Icons.Rounded.Stop,
                    tint = pal.danger,
                    enabled = !ui.isStoppingSession && phase != SessionPhase.STOPPING,
                    onClick = onRequestStop,
                    modifier = if (phase == SessionPhase.RUNNING) Modifier else Modifier.weight(1f)
                )
            }
            GlassSecondaryButton(
                text = t("刷新", "Refresh"),
                icon = Icons.Rounded.Refresh,
                onClick = { vm.refreshStateOnce(silent = false) }
            )
        }

        if (phase == SessionPhase.RUNNING) {
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = pal.glassBorderTop.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))
            var liveIdle by remember(session.id, session.idleMinutes) { mutableStateOf(session.idleMinutes.toFloat()) }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t("空闲自动关机：${liveIdle.roundToInt()} 分钟", "Auto-stop on idle: ${liveIdle.roundToInt()} min"),
                    style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, fontWeight = FontWeight.Medium
                )
                GlassSecondaryButton(
                    text = if (ui.isUpdatingIdle) "…" else t("应用", "Apply"),
                    enabled = !ui.isUpdatingIdle && liveIdle.roundToInt() != session.idleMinutes,
                    onClick = { vm.applyRunningIdleTimeout(liveIdle.roundToInt()) }
                )
            }
            Slider(
                value = liveIdle, onValueChange = { liveIdle = it }, valueRange = 5f..120f, steps = 22,
                colors = SliderDefaults.colors(thumbColor = pal.accentPrimary, activeTrackColor = pal.accentPrimary, inactiveTrackColor = pal.glassInputBg)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LaunchConfigurationCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val canLaunch = ui.canLaunchSession

    GlassCard {
        GlassSectionHeader(
            title = t("启动新实例", "Launch New Instance"),
            subtitle = t("支持同时运行多台实例，或选 CPU 无卡模式快速下载模型到网盘。", "Run multiple cards at once, or launch CPU mode to download models cheaply."),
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
                        .clickable(enabled = canLaunch) { vm.selectGpu(gpu) }
                        .padding(horizontal = 15.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(gpu, style = MaterialTheme.typography.titleMedium, color = if (selected) pal.accentPrimary else pal.textPrimary, fontWeight = FontWeight.Bold)
                    Text(
                        text = when (gpu) {
                            "CPU" -> t("无卡下载", "Downloads")
                            "G4" -> "RTX PRO"
                            "H100" -> t("旗舰显存", "Flagship")
                            "A100" -> t("高算力", "High Perf")
                            "L4" -> t("均衡推荐", "Balanced")
                            "T4" -> t("入门轻量", "Entry")
                            else -> gpu
                        },
                        style = MaterialTheme.typography.bodySmall, color = pal.textSecondary, fontSize = 11.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        InlineNoticeBox(
            text = if (ui.selectedGpu == "CPU")
                t("无卡模式：几乎不消耗算力，专用于把 Civitai / Hugging Face 模型高速下载到网盘。", "CPU Download Mode: Minimal compute cost, fast startup for downloading models to Drive.")
            else
                t("GPU 模式：自动部署 ComfyUI、预热核心模型，遇到 503 自动重试开卡。", "GPU Mode: Deploys ComfyUI with local model caching and automatic 503 retry."),
            color = pal.info,
            bg = pal.infoSoft,
            icon = Icons.Rounded.Cloud
        )

        Spacer(Modifier.height(12.dp))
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
                Text(t("大内存模式", "High RAM"), style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, fontWeight = FontWeight.Medium)
                Text(t("按需开启", "Optional"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
            }
            Switch(
                checked = ui.highMemory, onCheckedChange = { vm.setHighMemory(it) }, enabled = canLaunch,
                colors = SwitchDefaults.colors(checkedThumbColor = pal.onAccentPrimary, checkedTrackColor = pal.accentPrimary)
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(t("空闲自动关机", "Auto-stop on Idle"), style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary)
            Text("${ui.idleMinutes} " + t("分钟", "min"), style = MaterialTheme.typography.labelLarge, color = pal.accentPrimary)
        }
        Slider(
            value = ui.idleMinutes.toFloat(), onValueChange = { vm.setIdleMinutesDraft(it.roundToInt()) },
            valueRange = 5f..120f, steps = 22, enabled = canLaunch,
            colors = SliderDefaults.colors(thumbColor = pal.accentPrimary, activeTrackColor = pal.accentPrimary, inactiveTrackColor = pal.glassInputBg)
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(t("最长运行时限", "Max Runtime"), style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary)
            Text("${ui.maxRuntimeMinutes} " + t("分钟", "min"), style = MaterialTheme.typography.labelLarge, color = pal.accentSecondary)
        }
        Slider(
            value = ui.maxRuntimeMinutes.toFloat(), onValueChange = { vm.setMaxRuntimeMinutesDraft(it.roundToInt()) },
            valueRange = 20f..720f, steps = 34, enabled = canLaunch,
            colors = SliderDefaults.colors(thumbColor = pal.accentSecondary, activeTrackColor = pal.accentSecondary, inactiveTrackColor = pal.glassInputBg)
        )

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassSecondaryButton(
                text = if (ui.isPreflighting) "…" else t("网盘自检", "Check Drive"),
                icon = Icons.Rounded.Tune,
                enabled = !ui.isPreflighting && ui.hasSavedToken,
                onClick = { vm.runPreflight() }
            )
            GlassPrimaryButton(
                text = if (ui.isStartingSession) t("启动中…", "Launching...")
                else if (ui.selectedGpu == "CPU") t("启动无卡下载模式", "Launch CPU Mode")
                else t("启动 ${ui.selectedGpu} 实例", "Launch ${ui.selectedGpu}"),
                icon = Icons.Rounded.PlayArrow,
                enabled = canLaunch && !ui.isStartingSession,
                onClick = { vm.startSession() },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun BillingUsageCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val usage = ui.snapshot.usage

    GlassCard {
        GlassSectionHeader(
            title = t("Colab 计算单元", "Colab Compute Units"),
            subtitle = t("账号余额与当前消耗速率", "Account balance & burn rate"),
            icon = Icons.Rounded.AccountBalanceWallet,
            trailing = {
                GlassSecondaryButton(
                    text = if (ui.isRefreshingUsage) "…" else t("刷新", "Refresh"),
                    enabled = !ui.isRefreshingUsage && ui.hasSavedToken,
                    onClick = { vm.refreshUsage() }
                )
            }
        )
        Spacer(Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(pal.controlRadius)).background(pal.glassInputBg.copy(alpha = 0.72f)).padding(14.dp)) {
                Text(t("剩余额度", "Balance"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                Spacer(Modifier.height(4.dp))
                Text(usage.balance?.let { String.format(Locale.US, "%.2f CU", it) } ?: "—", style = MaterialTheme.typography.headlineSmall, color = pal.accentPrimary)
            }
            Column(Modifier.weight(1f).clip(RoundedCornerShape(pal.controlRadius)).background(pal.glassInputBg.copy(alpha = 0.72f)).padding(14.dp)) {
                Text(t("消耗速率", "Burn Rate"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                Spacer(Modifier.height(4.dp))
                Text(usage.unitsPerHour?.let { String.format(Locale.US, "%.2f CU/h", it) } ?: "—", style = MaterialTheme.typography.titleLarge, color = pal.textPrimary)
                Text(t("活跃实例：${usage.activeAssignments ?: 0}", "Active: ${usage.activeAssignments ?: 0}"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
            }
        }
        if (usage.stale) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(t("当前为缓存余额，稍后自动更新。", "Showing cached balance; will refresh shortly."), pal.warning, pal.warningSoft, Icons.Rounded.Warning)
        }
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Drive: ${ui.snapshot.google.drive ?: t("未授权", "Not linked")}", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text("Colab: ${ui.snapshot.google.colab ?: t("未授权", "Not linked")}", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun PreflightQuickSummaryCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    val preflight = ui.preflight
    val remaining = ui.preflightRemainingSec

    GlassCard {
        GlassSectionHeader(
            title = t("网盘目录状态", "Drive Folders"),
            subtitle = t("已配置 ${ui.snapshot.mappings.folders.size} 个目录", "${ui.snapshot.mappings.folders.size} folders configured"),
            icon = Icons.Rounded.Schedule,
            trailing = { GlassSecondaryButton(text = t("管理目录", "Manage"), onClick = { vm.selectDestination(AppDestination.MAPPINGS) }) }
        )
        Spacer(Modifier.height(12.dp))
        when {
            preflight == null -> Text(t("配好目录后可直接启动，也可以按需点击「网盘自检」。", "Ready to launch once folders are configured, or run an optional Drive Check."), style = MaterialTheme.typography.bodyMedium, color = pal.textSecondary)
            preflight.ok && remaining > 0L -> InlineNoticeBox(
                t("检查通过 · 已确认 ${preflight.folders.size} 个目录 · 有效 ${HumanLabels.formatDurationSeconds(remaining.toInt())}", "Check passed · ${preflight.folders.size} folders · valid ${HumanLabels.formatDurationSeconds(remaining.toInt())}"),
                pal.success, pal.successSoft, Icons.Rounded.CheckCircle
            )
            preflight.ok -> InlineNoticeBox(t("上次自检已过期，可直接启动或重新检查。", "Previous check expired. Launch directly or check again."), pal.info, pal.infoSoft, Icons.Rounded.Warning)
            else -> InlineNoticeBox(
                t("发现 ${preflight.errors.size} 处目录问题：", "Found ${preflight.errors.size} issue(s): ") + (preflight.errors.entries.firstOrNull()?.let { "${it.key}: ${HumanLabels.friendlyError(null, it.value, en)}" } ?: ""),
                pal.warning, pal.warningSoft, Icons.Rounded.Warning
            )
        }
    }
}

@Composable
private fun RecentEventsMiniCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    GlassCard {
        GlassSectionHeader(
            title = t("近期动态", "Recent Activity"),
            subtitle = if (ui.snapshot.archivePending > 0) t("待同步：${ui.snapshot.archivePending}", "Pending sync: ${ui.snapshot.archivePending}") else t("已全部同步", "All synced"),
            icon = Icons.Rounded.History,
            trailing = { GlassSecondaryButton(text = t("全部日志", "All Logs"), onClick = { vm.selectDestination(AppDestination.SETTINGS) }) }
        )
        Spacer(Modifier.height(10.dp))
        val recent = ui.visibleEvents.takeLast(5).reversed()
        if (recent.isEmpty()) {
            Text(t("暂无动态记录", "No activity yet."), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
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
                                text = HumanLabels.eventTitle(ev.event, en) + (ev.detail?.let { " · ${HumanLabels.detailLabel(it, en)}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = pal.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            val sub = ev.friendlyError(en) ?: ev.taskSummary(en) ?: ev.reason?.let { HumanLabels.detailLabel(it, en) }
                            if (!sub.isNullOrBlank()) {
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = pal.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(ev.at.substringAfter("T").removeSuffix("+00:00").take(8), style = MaterialTheme.typography.labelMedium, color = pal.textMuted)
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
fun InlineNoticeBox(text: String, color: Color, bg: Color, icon: ImageVector) {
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
