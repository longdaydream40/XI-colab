package app.xicolab.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xicolab.studio.R
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.theme.FlatNoticeStrip
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.GlassCard
import app.xicolab.studio.ui.theme.GlassGhostButton
import app.xicolab.studio.ui.theme.GlassPrimaryButton
import app.xicolab.studio.ui.theme.GlassSecondaryButton
import app.xicolab.studio.ui.theme.GlassSectionHeader
import app.xicolab.studio.ui.theme.LifecycleStepper
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.ui.theme.MonochromeListContainer
import app.xicolab.studio.ui.theme.MonochromeSlider
import app.xicolab.studio.ui.theme.QuietMountChip
import app.xicolab.studio.ui.theme.StatusDot
import app.xicolab.studio.ui.theme.TechoHankoSeal
import app.xicolab.studio.ui.theme.TechoSticker
import app.xicolab.studio.ui.theme.TechoTapeStyle
import app.xicolab.studio.ui.theme.TechoWashiTape
import app.xicolab.studio.ui.theme.monochromeSwitchColors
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
            .padding(horizontal = if (isWideLayout) 24.dp else 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (LocalGlassPalette.current.isTecho) {
            TechoJournalHeaderBanner(isWideLayout = isWideLayout)
        }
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
                    SessionHeroCard(ui = ui, vm = vm, isWideLayout = true, onRequestStop = { showStopConfirm = true })
                    LaunchConfigurationCard(ui = ui, vm = vm, isWideLayout = true)
                }
                Column(modifier = Modifier.weight(0.88f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    BillingUsageCard(ui = ui, vm = vm)
                    PreflightQuickSummaryCard(ui = ui, vm = vm)
                    RecentEventsMiniCard(ui = ui, vm = vm)
                }
            }
        } else {
            SessionHeroCard(ui = ui, vm = vm, isWideLayout = false, onRequestStop = { showStopConfirm = true })
            LaunchConfigurationCard(ui = ui, vm = vm, isWideLayout = false)
            BillingUsageCard(ui = ui, vm = vm)
            PreflightQuickSummaryCard(ui = ui, vm = vm)
            RecentEventsMiniCard(ui = ui, vm = vm)
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showStopConfirm) {
        val pal = LocalGlassPalette.current
        val busy = ui.activeSession.busy
        AlertDialog(
            onDismissRequest = { showStopConfirm = false },
            containerColor = pal.glassSurfaceTop,
            titleContentColor = pal.textPrimary,
            textContentColor = pal.textSecondary,
            title = {
                Text(
                    t("确认停止实例", "Stop Instance"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = if (busy) t("当前实例仍有任务或下载在运行，确认停止并释放云端资源？", "Tasks or downloads are running on this instance. Stop and release anyway?")
                    else t("将保存网盘缓存并释放当前云端实例。", "Pending Drive writes will be flushed before releasing the cloud runtime."),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                GlassPrimaryButton(
                    text = t("停止并释放", "Stop & Release"),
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
private fun TechoJournalHeaderBanner(isWideLayout: Boolean) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isWideLayout) {
            TechoSticker(
                drawableRes = R.drawable.techo_maple_branch,
                width = 104.dp,
                modifier = Modifier.rotate(-5f)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = t("欢迎回到工作台 · XIcolab", "Welcome to XIcolab"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    color = pal.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TechoHankoSeal(char = "秋")
            }
            Text(
                text = t("云端 ComfyUI 创作手帐 — 随时随地，从容开卡。", "Cloud ComfyUI Studio — calm, crafted, ready anywhere."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary,
                maxLines = 2
            )
        }
        Box {
            TechoSticker(
                drawableRes = R.drawable.techo_pond_stamp,
                width = if (isWideLayout) 136.dp else 104.dp,
                modifier = Modifier.rotate(-2.5f)
            )
            TechoWashiTape(
                variant = TechoTapeStyle.BLUE_STRIPE,
                angle = 22f,
                width = 52.dp,
                height = 13.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-4).dp, y = (-5).dp)
            )
        }
    }
}

@Composable
private fun UnconfiguredBannerCard(onGoSettings: () -> Unit) {
    GlassCard {
        GlassSectionHeader(
            title = t("连接控制端", "Connect Controller"),
            subtitle = t("前往设置页连接控制端并授权 Google 账号", "Configure controller and Google auth in Settings"),
            trailing = { GlassPrimaryButton(text = t("去设置", "Settings"), onClick = onGoSettings) }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionHeroCard(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    isWideLayout: Boolean,
    onRequestStop: () -> Unit
) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    val session = ui.activeSession
    val phase = session.phase

    val (phaseColor, phaseSoft) = when (phase) {
        SessionPhase.RUNNING -> pal.success to pal.successSoft
        SessionPhase.QUEUED, SessionPhase.ALLOCATING, SessionPhase.BOOTING -> pal.warning to pal.warningSoft
        SessionPhase.STOPPING, SessionPhase.RELEASE_PENDING -> pal.warning to pal.warningSoft
        SessionPhase.FAILED -> pal.danger to pal.dangerSoft
        SessionPhase.STOPPED -> pal.textMuted to pal.glassInputBg
        SessionPhase.IDLE -> pal.textMuted to pal.glassInputBg
    }

    val titleText = if (!session.id.isNullOrBlank()) {
        "${session.displayGpuLabel(en)} · #${session.id.take(6)}"
    } else {
        t("当前实例", "Current Instance")
    }

    Box(modifier = Modifier.fillMaxWidth()) {
    GlassCard {
        GlassSectionHeader(
            title = titleText,
            subtitle = HumanLabels.detailLabel(session.detail, en),
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GlassBadge(
                        text = phase.label(en),
                        accentColor = phaseColor,
                        backgroundColor = phaseSoft,
                        dot = true,
                        pulse = phase == SessionPhase.RUNNING
                    )
                    GlassGhostButton(
                        text = t("刷新", "Refresh"),
                        icon = Icons.Rounded.Refresh,
                        onClick = { vm.refreshStateOnce(silent = false) }
                    )
                }
            }
        )

        Spacer(Modifier.height(14.dp))
        LifecycleStepper(phase = phase, en = en)
        Spacer(Modifier.height(14.dp))

        val queueVal = if (phase == SessionPhase.RUNNING) {
            if (session.isCpuDownloadOnly) {
                val dlCount = session.tasks.values.count { it.isRunning }
                t("下载中 $dlCount", "Downloading $dlCount")
            } else {
                t("运行 ${session.queueRunning} · 排队 ${session.queuePending}", "Run ${session.queueRunning} · Queued ${session.queuePending}")
            }
        } else {
            "—"
        }
        val idleVal = if (phase == SessionPhase.RUNNING) {
            "${HumanLabels.formatDurationSeconds(session.idleSeconds)} / ${session.idleMinutes}m"
        } else {
            "${session.idleMinutes}m"
        }

        val metrics = listOf(
            t("运行规格", "Runtime") to session.displayGpuLabel(en),
            t("任务队列", "Queue") to queueVal,
            t("空闲计时", "Idle Timer") to idleVal,
            t("运行时限", "Max Runtime") to "${session.maxRuntimeMinutes} " + t("分钟", "min")
        )
        UnifiedKpiGrid(metrics = metrics, columns = if (isWideLayout) 4 else 2)

        if (phase.isActive && phase != SessionPhase.RUNNING) {
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(t("部署进度", "Setup Progress"), style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
                Text("${session.progress}%", style = MaterialTheme.typography.labelMedium, color = pal.textPrimary)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { session.progress / 100f },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                color = pal.textPrimary,
                trackColor = pal.surfaceSelected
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
                        t("Colab 暂时繁忙（503），正在第 ${session.retryAttempt} 次自动重试…", "Colab is busy (503). Auto-retry #${session.retryAttempt} in progress..."),
                        pal.info, pal.infoSoft, Icons.Rounded.Cloud
                    )
                }
                if (isSoftTunnelWait) {
                    InlineNoticeBox(t("正在等待安全访问通道就绪…", "Waiting for secure tunnel to go live..."), pal.info, pal.infoSoft, Icons.Rounded.Cloud)
                }
                when (session.flush) {
                    "confirmed" -> InlineNoticeBox(t("网盘文件已全部写回。", "All Drive writes synced."), pal.success, pal.successSoft, Icons.Rounded.CheckCircle)
                    "unconfirmed" -> InlineNoticeBox(t("已优先释放避免计费，请检查网盘最新文件。", "Released promptly; please check Drive files."), pal.warning, pal.warningSoft, Icons.Rounded.Warning)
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
            Spacer(Modifier.height(14.dp))
            Text(t("已挂载目录", "Mounted Folders"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                session.mounts.forEach { mount -> QuietMountChip(mount) }
            }
        }

        val hasPrimaryAction = phase == SessionPhase.RUNNING && (session.workbenchAvailable || session.isCpuDownloadOnly)
        val hasStopAction = phase.isActive && phase != SessionPhase.RELEASE_PENDING
        if (hasPrimaryAction || hasStopAction) {
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                if (hasStopAction) {
                    GlassSecondaryButton(
                        text = if (ui.isStoppingSession) t("停止中…", "Stopping...") else t("停止并释放", "Stop"),
                        icon = Icons.Rounded.Stop,
                        tint = pal.danger,
                        enabled = !ui.isStoppingSession && phase != SessionPhase.STOPPING,
                        onClick = onRequestStop,
                        modifier = if (hasPrimaryAction) Modifier else Modifier.weight(1f)
                    )
                }
            }
        }

        if (phase == SessionPhase.RUNNING) {
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
            Spacer(Modifier.height(10.dp))
            var liveIdle by remember(session.id, session.idleMinutes) { mutableStateOf(session.idleMinutes.toFloat()) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t("空闲自动关机", "Auto-stop on idle"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                    Text(
                        "${liveIdle.roundToInt()} " + t("分钟", "min"),
                        style = MaterialTheme.typography.labelLarge,
                        color = pal.textPrimary
                    )
                }
                GlassSecondaryButton(
                    text = if (ui.isUpdatingIdle) "…" else t("应用", "Apply"),
                    enabled = !ui.isUpdatingIdle && liveIdle.roundToInt() != session.idleMinutes,
                    onClick = { vm.applyRunningIdleTimeout(liveIdle.roundToInt()) }
                )
            }
            Spacer(Modifier.height(4.dp))
            MonochromeSlider(
                value = liveIdle,
                onValueChange = { liveIdle = it },
                valueRange = 5f..120f,
                stepSize = 5f
            )
        }
    }
    TechoWashiTape(
        variant = TechoTapeStyle.BROWN_DOTS,
        angle = 10f,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .offset(x = (-18).dp, y = (-6).dp)
    )
    }
}

@Composable
private fun UnifiedKpiGrid(
    metrics: List<Pair<String, String>>,
    columns: Int,
    modifier: Modifier = Modifier
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(8.dp)
    val rows = metrics.chunked(columns)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, pal.glassBorderTop, shape)
    ) {
        rows.forEachIndexed { rowIdx, rowItems ->
            if (rowIdx > 0) {
                HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
            ) {
                rowItems.forEachIndexed { colIdx, (label, value) ->
                    if (colIdx > 0) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(pal.glassBorderTop)
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = value,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = pal.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LaunchConfigurationCard(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
    val pal = LocalGlassPalette.current
    val canLaunch = ui.canLaunchSession
    val gpuChoices = ui.capabilities.gpuChoices
    val cols = if (isWideLayout) 3 else 2

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (pal.isTecho) 22.dp else 0.dp)
    ) {
    GlassCard {
        GlassSectionHeader(
            title = t("启动新实例", "Launch New Instance"),
            subtitle = t("可同时运行多台实例，CPU 模式用于下载模型", "Run multiple instances; CPU mode for model downloads")
        )
        Spacer(Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            gpuChoices.chunked(cols).forEach { rowGpus ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowGpus.forEach { gpu ->
                        val selected = ui.selectedGpu == gpu
                        val tileShape = RoundedCornerShape(8.dp)
                        val vramText = when (gpu) {
                            "CPU" -> t("无 GPU", "No GPU")
                            "T4" -> "16 GB"
                            "L4" -> "24 GB"
                            "G4" -> "24 GB"
                            "A100" -> "40/80 GB"
                            "H100" -> "80 GB"
                            else -> ""
                        }
                        val subText = when (gpu) {
                            "CPU" -> t("仅下载模型", "Downloads")
                            "T4" -> t("入门", "Entry")
                            "L4" -> t("均衡", "Balanced")
                            "G4" -> "RTX PRO"
                            "A100" -> t("大模型", "Large")
                            "H100" -> t("旗舰", "Flagship")
                            else -> gpu
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(tileShape)
                                .background(pal.glassSurfaceTop)
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) pal.textPrimary else pal.glassBorderTop,
                                    shape = tileShape
                                )
                                .clickable(enabled = canLaunch) { vm.selectGpu(gpu) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = gpu,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = pal.textPrimary,
                                    maxLines = 1
                                )
                                if (gpu == "L4") {
                                    Text(
                                        text = t("推荐", "Rec"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = pal.textSecondary,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (vramText.isNotEmpty()) {
                                Text(
                                    text = vramText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = pal.textSecondary,
                                    maxLines = 1
                                )
                            }
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.textMuted,
                                maxLines = 1
                            )
                        }
                    }
                    repeat(cols - rowGpus.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        InlineNoticeBox(
            text = if (ui.selectedGpu == "CPU")
                t("无卡模式：仅消耗极低算力，用于将模型高速下载至网盘。", "CPU mode: minimal compute cost, optimized for fast downloads to Drive.")
            else
                t("GPU 模式：自动部署 ComfyUI 并预热模型，遇 503 自动重试。", "GPU mode: deploys ComfyUI with model caching and automatic 503 retry."),
            color = pal.info,
            bg = pal.infoSoft,
            icon = Icons.Rounded.Cloud
        )

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t("大内存模式", "High RAM"), style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, fontWeight = FontWeight.Medium)
                Text(t("按需开启", "Optional"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
            }
            Switch(
                checked = ui.highMemory,
                onCheckedChange = { vm.setHighMemory(it) },
                enabled = canLaunch,
                colors = monochromeSwitchColors()
            )
        }
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(t("空闲自动关机", "Auto-stop on Idle"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
            Text("${ui.idleMinutes} " + t("分钟", "min"), style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
        }
        MonochromeSlider(
            value = ui.idleMinutes.toFloat(),
            onValueChange = { vm.setIdleMinutesDraft(it.roundToInt()) },
            valueRange = 5f..120f,
            stepSize = 5f,
            enabled = canLaunch
        )

        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(t("最长运行时限", "Max Runtime"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
            Text("${ui.maxRuntimeMinutes} " + t("分钟", "min"), style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
        }
        MonochromeSlider(
            value = ui.maxRuntimeMinutes.toFloat(),
            onValueChange = { vm.setMaxRuntimeMinutesDraft(it.roundToInt()) },
            valueRange = 20f..720f,
            stepSize = 20f,
            enabled = canLaunch
        )

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSecondaryButton(
                text = if (ui.isPreflighting) "…" else t("网盘自检", "Check Drive"),
                icon = Icons.Rounded.Tune,
                enabled = !ui.isPreflighting && ui.hasSavedToken,
                onClick = { vm.runPreflight() }
            )
            GlassPrimaryButton(
                text = if (ui.isStartingSession) t("启动中…", "Launching...")
                else if (ui.selectedGpu == "CPU") t("启动无卡下载", "Launch CPU")
                else t("启动 ${ui.selectedGpu} 实例", "Launch ${ui.selectedGpu}"),
                icon = Icons.Rounded.PlayArrow,
                enabled = canLaunch && !ui.isStartingSession,
                onClick = { vm.startSession() },
                modifier = Modifier.weight(1f)
            )
        }
    }
    TechoWashiTape(
        variant = TechoTapeStyle.BLUE_STRIPE,
        angle = -11f,
        modifier = Modifier
            .align(Alignment.TopStart)
            .offset(x = 16.dp, y = (-6).dp)
    )
    TechoSticker(
        drawableRes = R.drawable.techo_kitten_peek,
        width = 86.dp,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .offset(x = (-18).dp, y = (-42).dp)
    )
    }
}

@Composable
private fun BillingUsageCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val usage = ui.snapshot.usage
    val stripShape = RoundedCornerShape(8.dp)

    Box(modifier = Modifier.fillMaxWidth()) {
    GlassCard {
        GlassSectionHeader(
            title = t("Colab 计算单元", "Colab Compute Units"),
            subtitle = t("账号余额与消耗速率", "Account balance & burn rate"),
            trailing = {
                GlassGhostButton(
                    text = if (ui.isRefreshingUsage) "…" else t("刷新", "Refresh"),
                    icon = Icons.Rounded.Refresh,
                    enabled = !ui.isRefreshingUsage && ui.hasSavedToken,
                    onClick = { vm.refreshUsage() }
                )
            }
        )
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(stripShape)
                .border(1.dp, pal.glassBorderTop, stripShape)
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(t("剩余额度", "Balance"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                Text(
                    text = usage.balance?.let { String.format(Locale.US, "%.2f CU", it) } ?: "—",
                    fontSize = 22.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = pal.textPrimary,
                    style = MaterialTheme.typography.headlineSmall
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(pal.glassBorderTop)
            )
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(t("消耗速率", "Burn Rate"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                Text(
                    text = usage.unitsPerHour?.let { String.format(Locale.US, "%.2f CU/h", it) } ?: "—",
                    style = MaterialTheme.typography.titleMedium,
                    color = pal.textPrimary
                )
                Text(
                    text = t("活跃实例：${usage.activeAssignments ?: 0}", "Active: ${usage.activeAssignments ?: 0}"),
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textMuted
                )
            }
        }

        val balance = usage.balance
        val rate = usage.unitsPerHour
        if (balance != null && rate != null && rate > 0.01) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(t("按当前速率预计可用", "Estimated remaining"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                Text(
                    text = String.format(Locale.US, "≈ %.1fh", balance / rate),
                    style = MaterialTheme.typography.labelLarge,
                    color = pal.textPrimary
                )
            }
        }

        if (usage.stale) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(t("当前为缓存余额，稍后自动更新。", "Showing cached balance; will refresh shortly."), pal.warning, pal.warningSoft, Icons.Rounded.Warning)
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AccountKvRow(
                label = "Google Drive",
                value = ui.snapshot.google.drive ?: t("未授权", "Not linked"),
                linked = !ui.snapshot.google.drive.isNullOrBlank()
            )
            AccountKvRow(
                label = "Google Colab",
                value = ui.snapshot.google.colab ?: t("未授权", "Not linked"),
                linked = !ui.snapshot.google.colab.isNullOrBlank()
            )
        }
        if (pal.isTecho) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TechoSticker(drawableRes = R.drawable.techo_teacup, width = 46.dp)
                TechoHankoSeal(char = "帳")
            }
        }
    }
    TechoWashiTape(
        variant = TechoTapeStyle.KRAFT_PLAID,
        angle = -9f,
        modifier = Modifier
            .align(Alignment.TopStart)
            .offset(x = 16.dp, y = (-6).dp)
    )
    TechoSticker(
        drawableRes = R.drawable.techo_ginkgo_leaf,
        width = 38.dp,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .offset(x = 4.dp, y = (-12).dp)
    )
    }
}

@Composable
private fun AccountKvRow(label: String, value: String, linked: Boolean) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            StatusDot(color = if (linked) pal.success else pal.textMuted, size = 6.dp)
            Text(label, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = if (linked) pal.textPrimary else pal.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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
            trailing = { GlassSecondaryButton(text = t("管理目录", "Manage"), onClick = { vm.selectDestination(AppDestination.MAPPINGS) }) }
        )
        Spacer(Modifier.height(12.dp))
        when {
            preflight == null -> Text(
                t("目录已配置可直接启动，也可按需执行网盘自检。", "Launch directly once configured, or run an optional Drive check."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary
            )
            preflight.ok && remaining > 0L -> InlineNoticeBox(
                t("检查通过 · ${preflight.folders.size} 个目录 · 有效 ${HumanLabels.formatDurationSeconds(remaining.toInt())}", "Passed · ${preflight.folders.size} folders · valid ${HumanLabels.formatDurationSeconds(remaining.toInt())}"),
                pal.success, pal.successSoft, Icons.Rounded.CheckCircle
            )
            preflight.ok -> InlineNoticeBox(
                t("上次自检已过期，可直接启动或重新检查。", "Previous check expired. Launch directly or check again."),
                pal.info, pal.infoSoft, Icons.Rounded.Warning
            )
            else -> InlineNoticeBox(
                t("发现 ${preflight.errors.size} 处目录问题：", "Found ${preflight.errors.size} issue(s): ") +
                    (preflight.errors.entries.firstOrNull()?.let { "${it.key}: ${HumanLabels.friendlyError(null, it.value, en)}" } ?: ""),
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
            subtitle = if (ui.snapshot.archivePending > 0) t("待同步 ${ui.snapshot.archivePending}", "Pending sync: ${ui.snapshot.archivePending}") else t("已全部同步", "All synced"),
            trailing = { GlassSecondaryButton(text = t("全部日志", "All Logs"), onClick = { vm.selectDestination(AppDestination.SETTINGS) }) }
        )
        Spacer(Modifier.height(12.dp))
        val recent = ui.visibleEvents.takeLast(5).reversed()
        if (recent.isEmpty()) {
            Text(t("暂无动态记录", "No activity yet."), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
        } else {
            MonochromeListContainer {
                recent.forEachIndexed { idx, ev ->
                    if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                    val hasErr = !ev.friendlyError(en).isNullOrBlank()
                    val dotColor = when {
                        hasErr -> pal.warning
                        ev.isSoftNotice -> pal.info
                        else -> pal.success
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusDot(color = dotColor, size = 6.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = HumanLabels.eventTitle(ev.event, en) + (ev.detail?.let { " · ${HumanLabels.detailLabel(it, en)}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.textPrimary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = ev.friendlyError(en) ?: ev.taskSummary(en) ?: ev.reason?.let { HumanLabels.detailLabel(it, en) }
                            if (!sub.isNullOrBlank()) {
                                Text(sub, style = MaterialTheme.typography.labelSmall, color = pal.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = ev.at.substringAfter("T").removeSuffix("+00:00").take(8),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = pal.textMuted
                        )
                    }
                }
            }
        }
        if (pal.isTecho) {
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TechoSticker(drawableRes = R.drawable.techo_stone_lantern, width = 52.dp)
            }
        }
    }
}

@Composable
fun InlineNoticeBox(text: String, color: Color, bg: Color, icon: ImageVector) {
    FlatNoticeStrip(text = text, toneColor = color, icon = icon)
}
