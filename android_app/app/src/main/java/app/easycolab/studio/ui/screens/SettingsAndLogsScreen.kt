package app.easycolab.studio.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easycolab.studio.model.ControlEventItem
import app.easycolab.studio.model.HumanLabels
import app.easycolab.studio.ui.theme.GlassBadge
import app.easycolab.studio.ui.theme.GlassCard
import app.easycolab.studio.ui.theme.GlassPrimaryButton
import app.easycolab.studio.ui.theme.GlassSecondaryButton
import app.easycolab.studio.ui.theme.GlassSectionHeader
import app.easycolab.studio.ui.theme.GlassTextField
import app.easycolab.studio.ui.theme.LocalGlassPalette
import app.easycolab.studio.ui.theme.ThemeSwitcherPill
import app.easycolab.studio.viewmodel.ComfyUiState
import app.easycolab.studio.viewmodel.ComfyViewModel

@Composable
fun SettingsAndLogsScreen(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    isWideLayout: Boolean
) {
    val scroll = rememberScrollState()
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = if (isWideLayout) 22.dp else 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val leftColumn: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ThemeAppearanceCard(ui = ui, vm = vm)
                ServerConnectionCard(ui = ui, vm = vm)
                GoogleOAuthCard(ui = ui, vm = vm, onOpenUrl = { openSystemBrowser(context, it) })
                DownloadSecretsCard(ui = ui, vm = vm)
            }
        }
        val rightColumn: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                FeedbackAndArchiveCard(ui = ui, vm = vm)
                EventsTimelineCard(ui = ui, vm = vm)
            }
        }

        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) { leftColumn() }
                Column(modifier = Modifier.weight(1f)) { rightColumn() }
            }
        } else {
            leftColumn()
            rightColumn()
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ThemeAppearanceCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(
            title = "双主题模糊玻璃外观",
            subtitle = "深色与浅色可即时切换，无需重启。",
            icon = Icons.Rounded.AutoAwesome
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("当前主题：${pal.displayName}", style = MaterialTheme.typography.titleMedium, color = pal.textPrimary)
                Text(pal.subtitle, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
            }
            ThemeSwitcherPill(current = ui.themeMode, onSelect = { vm.setThemeMode(it) })
        }
    }
}

@Composable
private fun ServerConnectionCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    var serverInput by remember(ui.serverUrlInput) { mutableStateOf(ui.serverUrlInput) }
    var tokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }

    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = "控制端配对与网络检测",
            subtitle = "配对令牌经 Android Keystore (AES-256-GCM) 加密保存，不拼入 URL 或日志。",
            icon = Icons.Rounded.Link,
            trailing = {
                GlassBadge(
                    text = when {
                        ui.isDisconnected -> "控制端失联"
                        ui.isConnected -> "已连接"
                        else -> "未配对"
                    },
                    accentColor = when {
                        ui.isDisconnected -> pal.warning
                        ui.isConnected -> pal.success
                        else -> pal.textMuted
                    },
                    backgroundColor = when {
                        ui.isDisconnected -> pal.warningSoft
                        ui.isConnected -> pal.successSoft
                        else -> pal.glassInputBg
                    },
                    dot = true
                )
            }
        )
        Spacer(Modifier.height(12.dp))
        GlassTextField(
            value = serverInput,
            onValueChange = { serverInput = it },
            label = "控制端服务地址",
            placeholder = "http://100.126.201.48:8765 或 https://your-domain",
            supportingText = "默认走 Tailscale 内网 (100.126.201.48:8765)，也可替换为 HTTPS 域名"
        )
        Spacer(Modifier.height(10.dp))
        GlassTextField(
            value = tokenInput,
            onValueChange = { tokenInput = it },
            label = if (ui.hasSavedToken) "替换配对令牌（留空则沿用密钥库中已存令牌）" else "配对令牌（来自 comfy_backend pair）",
            placeholder = "32–128 位字母、数字、下划线或短横线",
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showToken = !showToken }) {
                    Icon(
                        imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "显示或隐藏令牌",
                        tint = pal.textSecondary
                    )
                }
            }
        )

        if (!ui.connectionError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(ui.connectionError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassPrimaryButton(
                text = "保存并连接",
                onClick = {
                    vm.saveConnectionAndConnect(serverInput, tokenInput.ifBlank { null })
                    tokenInput = ""
                },
                modifier = Modifier.weight(1f)
            )
            GlassSecondaryButton(
                text = if (ui.isPinging) "测速中…" else ui.controlRttMs?.let { "${it} ms" } ?: "测往返时延",
                icon = Icons.Rounded.Speed,
                enabled = !ui.isPinging && ui.hasSavedToken,
                onClick = { vm.pingControlServer() }
            )
            if (ui.hasSavedToken) {
                IconButton(onClick = { vm.clearSavedToken() }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "清除令牌", tint = pal.danger)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "时延由客户端单调计时器测得，表示到控制机的往返时延（非 Colab 显卡延迟）。",
            style = MaterialTheme.typography.bodySmall,
            color = pal.textMuted
        )
    }
}

@Composable
private fun GoogleOAuthCard(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    onOpenUrl: (String) -> Unit
) {
    val pal = LocalGlassPalette.current
    val flow = ui.loginFlow
    val activeSession = ui.snapshot.session.phase.isActive
    var codeInput by remember { mutableStateOf("") }

    GlassCard {
        GlassSectionHeader(
            title = "Google 双步授权（Drive + Colab）",
            subtitle = "两份独立 OAuth 2.0 授权，可分别选择存模型网盘账号与付费 Colab 账号；绝不收集密码。",
            icon = Icons.Rounded.AccountCircle
        )
        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .padding(10.dp)
            ) {
                Text("Step 1 · Drive 账号", style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                Text(
                    ui.snapshot.google.drive ?: "未授权",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (ui.snapshot.google.drive != null) pal.success else pal.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .padding(10.dp)
            ) {
                Text("Step 2 · Colab 账号", style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                Text(
                    ui.snapshot.google.colab ?: "未授权",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (ui.snapshot.google.colab != null) pal.success else pal.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (activeSession) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox("当前有活动实例，禁止切换 Google 账号。", pal.warning, pal.warningSoft, Icons.Rounded.Lock)
        }

        if (!ui.loginError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(ui.loginError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }

        Spacer(Modifier.height(12.dp))
        if (flow == null) {
            GlassPrimaryButton(
                text = if (ui.isStartingLogin) "发起授权中…" else "开始 / 重新绑定 Google 双步授权",
                icon = Icons.Rounded.OpenInBrowser,
                enabled = ui.hasSavedToken && !activeSession && !ui.isStartingLogin,
                onClick = { vm.startGoogleLogin(onOpenUrl) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.accentSoftBg)
                    .border(1.dp, pal.accentPrimary.copy(alpha = 0.35f), RoundedCornerShape(pal.controlRadius))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = when (flow.step) {
                        "drive" -> "进行中 · 第 1 步：请在系统浏览器完成 Google Drive 授权"
                        "colab" -> "进行中 · 第 2 步：打开 Colab 授权页面并粘贴一次性授权码"
                        else -> "授权中断或失败，请重新发起"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = pal.textPrimary
                )

                if (flow.step == "drive") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        flow.driveUrl?.let { url ->
                            GlassSecondaryButton(
                                text = "重新打开 Drive 页面",
                                icon = Icons.Rounded.OpenInBrowser,
                                onClick = { onOpenUrl(url) }
                            )
                        }
                        GlassPrimaryButton(
                            text = "检查进度",
                            onClick = { vm.checkGoogleLoginProgressNow() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else if (flow.step == "colab") {
                    flow.colabUrl?.let { url ->
                        GlassSecondaryButton(
                            text = "在系统浏览器打开 Colab 授权页",
                            icon = Icons.Rounded.OpenInBrowser,
                            onClick = { onOpenUrl(url) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    GlassTextField(
                        value = codeInput,
                        onValueChange = { codeInput = it },
                        label = "Google 一次性授权码（非 Google 密码）",
                        placeholder = "粘贴浏览器显示的一次性代码"
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassPrimaryButton(
                            text = if (ui.isCompletingLogin) "校验中…" else "提交授权码完成绑定",
                            enabled = !ui.isCompletingLogin && codeInput.trim().length >= 8,
                            onClick = {
                                vm.completeGoogleLogin(codeInput)
                                codeInput = ""
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                GlassSecondaryButton(
                    text = "取消本次登录引导",
                    onClick = { vm.cancelGoogleLoginFlow() }
                )
            }
        }
    }
}

@Composable
private fun DownloadSecretsCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val status = ui.snapshot.secretsConfigured
    var civitaiInput by remember { mutableStateOf("") }
    var hfInput by remember { mutableStateOf("") }

    GlassCard {
        GlassSectionHeader(
            title = "模型下载凭据（Civitai / Hugging Face）",
            subtitle = "保存在控制端私有状态目录，响应仅返回是否已配置的布尔状态。",
            icon = Icons.Rounded.Key
        )
        Spacer(Modifier.height(12.dp))

        // Civitai
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Civitai API Key", style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            GlassBadge(
                text = if (status.civitaiKey) "已配置" else "未配置",
                accentColor = if (status.civitaiKey) pal.success else pal.textMuted,
                backgroundColor = if (status.civitaiKey) pal.successSoft else pal.glassInputBg
            )
        }
        Spacer(Modifier.height(6.dp))
        GlassTextField(
            value = civitaiInput,
            onValueChange = { civitaiInput = it },
            label = "输入新的 Civitai 密钥",
            visualTransformation = PasswordVisualTransformation()
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPrimaryButton(
                text = "保存 Civitai 密钥",
                enabled = ui.hasSavedToken && !ui.isSavingSecrets && civitaiInput.isNotBlank(),
                onClick = {
                    vm.saveSecret(civitaiKey = civitaiInput.trim())
                    civitaiInput = ""
                },
                modifier = Modifier.weight(1f)
            )
            GlassSecondaryButton(
                text = "清除",
                tint = pal.danger,
                enabled = ui.hasSavedToken && !ui.isSavingSecrets && status.civitaiKey,
                onClick = { vm.saveSecret(clearCivitai = true) }
            )
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = pal.glassBorderTop.copy(alpha = 0.5f))
        Spacer(Modifier.height(14.dp))

        // Hugging Face
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Hugging Face Token", style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            GlassBadge(
                text = if (status.huggingfaceToken) "已配置" else "未配置",
                accentColor = if (status.huggingfaceToken) pal.success else pal.textMuted,
                backgroundColor = if (status.huggingfaceToken) pal.successSoft else pal.glassInputBg
            )
        }
        Spacer(Modifier.height(6.dp))
        GlassTextField(
            value = hfInput,
            onValueChange = { hfInput = it },
            label = "输入新的 Hugging Face 读取令牌",
            visualTransformation = PasswordVisualTransformation()
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPrimaryButton(
                text = "保存 HF 令牌",
                enabled = ui.hasSavedToken && !ui.isSavingSecrets && hfInput.isNotBlank(),
                onClick = {
                    vm.saveSecret(hfToken = hfInput.trim())
                    hfInput = ""
                },
                modifier = Modifier.weight(1f)
            )
            GlassSecondaryButton(
                text = "清除",
                tint = pal.danger,
                enabled = ui.hasSavedToken && !ui.isSavingSecrets && status.huggingfaceToken,
                onClick = { vm.saveSecret(clearHf = true) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackAndArchiveCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val categories = listOf("issue" to "故障排查", "general" to "常规记录", "mapping" to "映射问题", "download" to "下载反馈")
    var selectedCategory by remember { mutableStateOf("issue") }
    var text by remember { mutableStateOf("") }

    GlassCard {
        GlassSectionHeader(
            title = "问题反馈与网盘归档追踪",
            subtitle = "提交仅代表写入本机队列；轮询 /v1/archives/{id} 返回 saved_to_drive 才代表已上云。",
            icon = Icons.Rounded.CloudDone,
            trailing = {
                if (ui.snapshot.archivePending > 0) {
                    GlassBadge("待同步 ${ui.snapshot.archivePending}", pal.warning, pal.warningSoft)
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            categories.forEach { (slug, label) ->
                val active = slug == selectedCategory
                val shape = RoundedCornerShape(pal.pillRadius)
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) pal.onAccentPrimary else pal.textSecondary,
                    modifier = Modifier
                        .clip(shape)
                        .background(if (active) pal.accentPrimary else pal.glassInputBg)
                        .clickable { selectedCategory = slug }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        GlassTextField(
            value = text,
            onValueChange = { text = it },
            label = "反馈内容（敏感密钥会自动脱敏）",
            placeholder = "例如：节点初始化失败，请检查依赖版本",
            singleLine = false,
            minLines = 3,
            maxLines = 5
        )
        Spacer(Modifier.height(10.dp))
        GlassPrimaryButton(
            text = if (ui.isSubmittingFeedback) "提交中…" else "提交反馈并追踪送达",
            icon = Icons.Rounded.Send,
            enabled = ui.hasSavedToken && !ui.isSubmittingFeedback && text.trim().isNotEmpty(),
            onClick = {
                vm.submitFeedback(text, selectedCategory)
                text = ""
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (ui.archiveReceipts.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("反馈送达回执", style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.archiveReceipts.forEach { rec ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.72f))
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "[${rec.category}] ${rec.preview.ifBlank { rec.id.take(10) }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (rec.isSavedToDrive) {
                                    "已归档至 Google Drive · ${rec.savedAt.orEmpty()}"
                                } else {
                                    "本机排队中 (queued_for_drive)，尚未确认写入网盘"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (rec.isSavedToDrive) pal.success else pal.warning
                            )
                        }
                        if (!rec.isSavedToDrive) {
                            IconButton(onClick = { vm.refreshArchiveReceipt(rec.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "查询送达状态", tint = pal.accentPrimary, modifier = Modifier.size(18.dp))
                            }
                        } else {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = pal.success, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventsTimelineCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val context = LocalContext.current
    val visible = ui.visibleEvents
    var inspectedEvent by remember { mutableStateOf<ControlEventItem?>(null) }

    GlassCard {
        GlassSectionHeader(
            title = "控制端事件时间线 (${visible.size})",
            subtitle = "点击任意记录可查看英文完整日志；一键清理仅作用于本机，不同步其他设备。",
            icon = Icons.Rounded.History,
            trailing = {
                GlassSecondaryButton(
                    text = if (ui.isLoadingEvents) "加载中…" else "刷新",
                    icon = Icons.Rounded.Refresh,
                    enabled = !ui.isLoadingEvents && ui.hasSavedToken,
                    onClick = { vm.refreshEvents(ui.eventsLimit) }
                )
            }
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(50, 100, 250).forEach { lim ->
                val selected = ui.eventsLimit == lim
                val shape = RoundedCornerShape(pal.pillRadius)
                Text(
                    text = "最近 $lim 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) pal.onAccentPrimary else pal.textSecondary,
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) pal.accentPrimary else pal.glassInputBg)
                        .clickable { vm.refreshEvents(lim) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            GlassSecondaryButton(
                text = "一键清理",
                icon = Icons.Rounded.Delete,
                onClick = { vm.clearLogsLocal() }
            )
            if (ui.logsClearedBefore != null) {
                GlassSecondaryButton(
                    text = "恢复显示",
                    onClick = { vm.restoreClearedLogsLocal() }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (visible.isEmpty()) {
            Text(
                text = if (ui.logsClearedBefore != null) "当前本机日志已清空啦～ 点击上方「恢复显示」可找回历史记录。" else "暂无事件日志。",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visible.asReversed().take(80).forEach { ev ->
                    val friendlyErr = ev.friendlyError
                    val hasRealErr = !friendlyErr.isNullOrBlank()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.7f))
                            .border(
                                1.dp,
                                when {
                                    hasRealErr -> pal.warning.copy(alpha = 0.45f)
                                    ev.isSoftNotice -> pal.info.copy(alpha = 0.4f)
                                    else -> pal.glassBorderTop.copy(alpha = 0.55f)
                                },
                                RoundedCornerShape(pal.controlRadius)
                            )
                            .clickable { inspectedEvent = ev }
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = HumanLabels.eventTitleZh(ev.event),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (hasRealErr) pal.warning else pal.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = ev.at.replace("T", " ").removeSuffix("+00:00"),
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.textMuted
                            )
                        }
                        val meta = listOfNotNull(
                            ev.detail?.let { HumanLabels.detailLabel(it) },
                            ev.gpu?.let { "GPU: $it" },
                            ev.progress?.let { "步骤 $it%" },
                            ev.flush?.let { "写回: ${if (it == "confirmed") "已确认" else "未确认"}" },
                            ev.reason?.let { "原因: ${HumanLabels.detailLabel(it)}" }
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                        }
                        ev.taskSummary?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = pal.accentSecondary)
                        }
                        if (ev.isSoftNotice) {
                            Text(
                                "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.info
                            )
                        }
                        friendlyErr?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = pal.warning)
                        }
                        Text(
                            text = "点击查看英文完整日志 ↗",
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textMuted
                        )
                    }
                }
            }
        }
    }

    inspectedEvent?.let { ev ->
        AlertDialog(
            onDismissRequest = { inspectedEvent = null },
            containerColor = pal.glassElevatedTop,
            titleContentColor = pal.textPrimary,
            textContentColor = pal.textSecondary,
            title = {
                Column {
                    Text("${HumanLabels.eventTitleZh(ev.event)} (${ev.event})", fontWeight = FontWeight.Bold)
                    Text(
                        "${ev.at.replace("T", " ").removeSuffix("+00:00")} · 完整英文日志",
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textMuted
                    )
                }
            },
            text = {
                val rawText = ev.rawJson.ifBlank { ev.toString() }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(pal.controlRadius))
                        .background(pal.glassInputBg)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = rawText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = pal.textPrimary
                        )
                    }
                }
            },
            confirmButton = {
                GlassPrimaryButton(
                    text = "复制英文日志",
                    icon = Icons.Rounded.ContentCopy,
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("XIcolab Raw Log", ev.rawJson.ifBlank { ev.toString() }))
                        vm.showToast("已复制英文完整日志～")
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { inspectedEvent = null }) {
                    Text("关闭", color = pal.textSecondary)
                }
            }
        )
    }
}

private fun openSystemBrowser(context: Context, url: String) {
    val uri = Uri.parse(url)
    runCatching {
        CustomTabsIntent.Builder().build().launchUrl(context, uri)
    }.onFailure {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
