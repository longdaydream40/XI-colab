package app.xicolab.studio.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xicolab.studio.model.ControlEventItem
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.security.ConnectionMode
import app.xicolab.studio.ui.i18n.AppLanguage
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.GlassCard
import app.xicolab.studio.ui.theme.GlassPrimaryButton
import app.xicolab.studio.ui.theme.GlassSecondaryButton
import app.xicolab.studio.ui.theme.GlassSectionHeader
import app.xicolab.studio.ui.theme.GlassTextField
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.ui.theme.ThemeSwitcherPill
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel

@Composable
fun SettingsAndLogsScreen(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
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
                LanguageCard(ui = ui, vm = vm)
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
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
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
private fun LanguageCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(
            title = t("界面语言 / Language", "Language / 界面语言"),
            subtitle = t("即时切换中文或英文界面，无需重启。", "Switch between Chinese and English immediately."),
            icon = Icons.Rounded.Language
        )
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(AppLanguage.ZH to "简体中文", AppLanguage.EN to "English").forEach { (lang, label) ->
                val selected = ui.language == lang
                val shape = RoundedCornerShape(pal.controlRadius)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(if (selected) pal.accentSoftBg else pal.glassInputBg)
                        .border(if (selected) 1.5.dp else 1.dp, if (selected) pal.accentPrimary else pal.glassBorderTop, shape)
                        .clickable { vm.setLanguage(lang) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) pal.accentPrimary else pal.textPrimary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ThemeAppearanceCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(
            title = t("外观主题", "Appearance"),
            subtitle = t("深色与浅色主题即时切换。", "Switch between Dark and Light glass themes."),
            icon = Icons.Rounded.AutoAwesome
        )
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(if (pal.isDark) t("深色模式", "Dark Mode") else t("浅色模式", "Light Mode"), style = MaterialTheme.typography.titleMedium, color = pal.textPrimary)
                Text(if (pal.isDark) t("曜石深底 · 暖金点缀", "Obsidian Glass · Warm Gold") else t("蜜桃浅底 · 柔和通透", "Peach Glass · Soft Daylight"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
            }
            ThemeSwitcherPill(current = ui.themeMode, onSelect = { vm.setThemeMode(it) })
        }
    }
}

@Composable
private fun ServerConnectionCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val context = LocalContext.current
    val en = ui.language.isEn
    var serverInput by remember(ui.serverUrlInput) { mutableStateOf(ui.serverUrlInput) }
    var tokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var oauthJsonInput by remember { mutableStateOf("") }
    var oauthClientId by remember { mutableStateOf("") }
    var oauthClientSecret by remember { mutableStateOf("") }
    val isLocalMode = ui.connectionMode == ConnectionMode.LOCAL_DIRECT

    val oauthJsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.onSuccess { text ->
                if (!text.isNullOrBlank()) vm.importLocalDriveOAuthJson(text)
            }.onFailure { err ->
                vm.showToast(err.message ?: if (en) "Failed to read JSON file." else "读取 JSON 文件失败", isError = true)
            }
        }
    }

    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = t("控制端连接", "Controller Connection"),
            subtitle = if (isLocalMode)
                t("本机直连模式（免服务器）：手机直接管理授权、开卡与 ComfyUI 部署，并开启前台保活服务。", "Local Direct (Serverless): manage Google auth, GPU allocation, and ComfyUI directly on device with foreground keepalive.")
            else
                t("填写控制端地址与配对令牌，令牌会安全加密保存在本机。", "Enter your controller address and pairing token."),
            icon = if (isLocalMode) Icons.Rounded.Smartphone else Icons.Rounded.Link,
            trailing = {
                GlassBadge(
                    text = when {
                        ui.isDisconnected -> t("离线", "Offline")
                        ui.isConnected && isLocalMode -> t("本机直连", "Local Direct")
                        ui.isConnected -> t("已连接", "Connected")
                        else -> t("未连接", "Disconnected")
                    },
                    accentColor = when { ui.isDisconnected -> pal.warning; ui.isConnected -> pal.success; else -> pal.textMuted },
                    backgroundColor = when { ui.isDisconnected -> pal.warningSoft; ui.isConnected -> pal.successSoft; else -> pal.glassInputBg },
                    dot = true
                )
            }
        )

        Spacer(Modifier.height(12.dp))
        Text(t("运行模式", "Run Mode"), style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                ConnectionMode.LOCAL_DIRECT to (t("本机直连", "Local Direct") to t("无需服务器", "Serverless")),
                ConnectionMode.REMOTE to (t("远程控制端", "Remote Server") to t("连接 Linux 服务", "Linux Server"))
            ).forEach { (mode, labels) ->
                val selected = ui.connectionMode == mode
                val shape = RoundedCornerShape(pal.controlRadius)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(if (selected) pal.accentSoftBg else pal.glassInputBg)
                        .border(if (selected) 1.5.dp else 1.dp, if (selected) pal.accentPrimary else pal.glassBorderTop, shape)
                        .clickable { vm.setConnectionMode(mode) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(labels.first, style = MaterialTheme.typography.labelLarge, color = if (selected) pal.accentPrimary else pal.textPrimary, fontWeight = FontWeight.Bold)
                    Text(labels.second, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary, fontSize = 11.sp)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        if (isLocalMode) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .border(1.dp, pal.glassBorderTop, RoundedCornerShape(pal.controlRadius))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(t("本机引擎地址（前台保活已开启）", "Local Engine Endpoint (Foreground Keepalive Active)"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                Text(ui.localEndpoint ?: "http://127.0.0.1:8765", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassSecondaryButton(
                        text = t("复制本机 Agent 配置", "Copy Agent Env"),
                        icon = Icons.Rounded.ContentCopy,
                        enabled = !ui.localEndpoint.isNullOrBlank() && !ui.localToken.isNullOrBlank(),
                        onClick = {
                            val envText = "XICOLAB_SERVER=${ui.localEndpoint}\nXICOLAB_TOKEN=${ui.localToken}"
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("XIcolab Local Agent", envText))
                            vm.showToast(if (en) "Copied local Agent endpoint & token." else "已复制本机 Agent 地址与令牌")
                        }
                    )
                    GlassSecondaryButton(
                        text = if (ui.isPinging) "…" else ui.controlRttMs?.let { "${it} ms" } ?: t("测速", "Ping"),
                        icon = Icons.Rounded.Speed,
                        enabled = !ui.isPinging && ui.hasSavedToken,
                        onClick = { vm.pingControlServer() }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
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
                    Text(t("开发者热同步模式 (--dev-mode)", "Dev Mode (--dev-mode)"), style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
                    Text(t("允许同步 ComfyUI 核心源码（高级）", "Allow syncing ComfyUI core source"), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                }
                Switch(
                    checked = ui.localDevMode,
                    onCheckedChange = { vm.setLocalDevMode(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.onAccentPrimary, checkedTrackColor = pal.accentPrimary)
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = pal.glassBorderTop.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(t("Google Drive OAuth 客户端配置", "Google Drive OAuth Client"), style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
                GlassBadge(
                    text = if (ui.hasLocalDriveOAuth) t("已配置", "Configured") else t("未配置", "Not set"),
                    accentColor = if (ui.hasLocalDriveOAuth) pal.success else pal.warning,
                    backgroundColor = if (ui.hasLocalDriveOAuth) pal.successSoft else pal.warningSoft
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                t("Colab 授权已内置公共客户端；仅 Google Drive 需导入桌面端 OAuth JSON（Android Keystore 加密保存）。", "Colab uses the built-in public client; import your Google Cloud Desktop OAuth JSON for Drive (encrypted via Android Keystore)."),
                style = MaterialTheme.typography.bodySmall, color = pal.textSecondary
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPrimaryButton(
                    text = t("选择 drive-client.json", "Import JSON File"),
                    icon = Icons.Rounded.FolderOpen,
                    onClick = { oauthJsonPicker.launch("*/*") },
                    modifier = Modifier.weight(1f)
                )
                if (ui.hasLocalDriveOAuth) {
                    GlassSecondaryButton(
                        text = t("清除", "Clear"),
                        tint = pal.danger,
                        onClick = { vm.clearLocalDriveOAuth() }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            GlassTextField(
                value = oauthJsonInput,
                onValueChange = { oauthJsonInput = it },
                label = t("或直接粘贴 OAuth JSON 内容", "Or paste OAuth JSON content"),
                singleLine = false,
                minLines = 2,
                maxLines = 4
            )
            Spacer(Modifier.height(8.dp))
            GlassSecondaryButton(
                text = t("解析并保存 JSON", "Save JSON"),
                enabled = oauthJsonInput.isNotBlank(),
                onClick = { vm.importLocalDriveOAuthJson(oauthJsonInput); oauthJsonInput = "" }
            )
            Spacer(Modifier.height(10.dp))
            GlassTextField(oauthClientId, { oauthClientId = it }, t("或手动填写 Client ID", "Or enter Client ID"))
            Spacer(Modifier.height(8.dp))
            GlassTextField(oauthClientSecret, { oauthClientSecret = it }, "Client Secret", visualTransformation = PasswordVisualTransformation())
            Spacer(Modifier.height(8.dp))
            GlassSecondaryButton(
                text = t("保存手动凭据", "Save Credentials"),
                enabled = oauthClientId.isNotBlank() && oauthClientSecret.isNotBlank(),
                onClick = {
                    vm.saveLocalDriveOAuthManual(oauthClientId, oauthClientSecret)
                    oauthClientId = ""
                    oauthClientSecret = ""
                }
            )
        } else {
            GlassTextField(serverInput, { serverInput = it }, t("服务地址", "Server Address"), placeholder = "http://127.0.0.1:8765")
            Spacer(Modifier.height(10.dp))
            GlassTextField(
                value = tokenInput,
                onValueChange = { tokenInput = it },
                label = if (ui.hasSavedToken) t("配对令牌（留空沿用已保存令牌）", "Pairing Token (leave blank to keep saved)") else t("配对令牌", "Pairing Token"),
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showToken = !showToken }) {
                        Icon(if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = null, tint = pal.textSecondary)
                    }
                }
            )
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassPrimaryButton(
                    text = t("保存并连接", "Save & Connect"),
                    onClick = { vm.saveConnectionAndConnect(serverInput, tokenInput.ifBlank { null }); tokenInput = "" },
                    modifier = Modifier.weight(1f)
                )
                GlassSecondaryButton(
                    text = if (ui.isPinging) "…" else ui.controlRttMs?.let { "${it} ms" } ?: t("测速", "Ping"),
                    icon = Icons.Rounded.Speed,
                    enabled = !ui.isPinging && ui.hasSavedToken,
                    onClick = { vm.pingControlServer() }
                )
                if (ui.hasSavedToken) {
                    IconButton(onClick = { vm.clearSavedToken() }) {
                        Icon(Icons.Rounded.Delete, contentDescription = t("清除令牌", "Clear Token"), tint = pal.danger)
                    }
                }
            }
        }
        if (!ui.connectionError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(ui.connectionError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }
    }
}

@Composable
private fun GoogleOAuthCard(ui: ComfyUiState, vm: ComfyViewModel, onOpenUrl: (String) -> Unit) {
    val pal = LocalGlassPalette.current
    val flow = ui.loginFlow
    val activeSession = ui.snapshot.hasAnyActiveSession
    var codeInput by remember { mutableStateOf("") }

    GlassCard {
        GlassSectionHeader(
            title = t("Google 账号授权", "Google Account Authorization"),
            subtitle = t("分两步分别授权 Google Drive 与 Colab 账号。", "Authorize Google Drive and Colab in two quick steps."),
            icon = Icons.Rounded.AccountCircle
        )
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(pal.controlRadius)).background(pal.glassInputBg.copy(alpha = 0.72f)).padding(10.dp)) {
                Text(t("第 1 步 · Drive", "Step 1 · Drive"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                Text(ui.snapshot.google.drive ?: t("未授权", "Not linked"), style = MaterialTheme.typography.bodyMedium, color = if (ui.snapshot.google.drive != null) pal.success else pal.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(Modifier.weight(1f).clip(RoundedCornerShape(pal.controlRadius)).background(pal.glassInputBg.copy(alpha = 0.72f)).padding(10.dp)) {
                Text(t("第 2 步 · Colab", "Step 2 · Colab"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                Text(ui.snapshot.google.colab ?: t("未授权", "Not linked"), style = MaterialTheme.typography.bodyMedium, color = if (ui.snapshot.google.colab != null) pal.success else pal.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (activeSession) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(t("请先停止运行中的实例再切换 Google 账号。", "Stop active instances before changing Google account."), pal.warning, pal.warningSoft, Icons.Rounded.Lock)
        }
        if (!ui.loginError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(ui.loginError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }
        Spacer(Modifier.height(12.dp))
        if (flow == null) {
            GlassPrimaryButton(
                text = if (ui.isStartingLogin) t("准备中…", "Starting...") else t("开始 / 重新授权", "Authorize / Re-link"),
                icon = Icons.Rounded.OpenInBrowser,
                enabled = ui.hasSavedToken && !activeSession && !ui.isStartingLogin,
                onClick = { vm.startGoogleLogin(onOpenUrl) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(pal.controlRadius)).background(pal.accentSoftBg).border(1.dp, pal.accentPrimary.copy(alpha = 0.35f), RoundedCornerShape(pal.controlRadius)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    when (flow.step) {
                        "drive" -> t("第 1 步：请在浏览器完成 Google Drive 授权", "Step 1: Complete Google Drive authorization in browser")
                        "colab" -> t("第 2 步：打开 Colab 授权页面并粘贴授权码", "Step 2: Open Colab auth page and paste code below")
                        else -> t("授权未完成，请重试", "Authorization failed. Please retry.")
                    },
                    style = MaterialTheme.typography.labelLarge, color = pal.textPrimary
                )
                if (flow.step == "drive") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        flow.driveUrl?.let { url -> GlassSecondaryButton(t("打开页面", "Open Page"), icon = Icons.Rounded.OpenInBrowser, onClick = { onOpenUrl(url) }) }
                        GlassPrimaryButton(t("检查进度", "Check Status"), onClick = { vm.checkGoogleLoginProgressNow() }, modifier = Modifier.weight(1f))
                    }
                } else if (flow.step == "colab") {
                    flow.colabUrl?.let { url -> GlassSecondaryButton(t("打开 Colab 授权页", "Open Colab Auth Page"), icon = Icons.Rounded.OpenInBrowser, onClick = { onOpenUrl(url) }, modifier = Modifier.fillMaxWidth()) }
                    GlassTextField(codeInput, { codeInput = it }, t("粘贴授权码", "Paste Authorization Code"))
                    GlassPrimaryButton(
                        text = if (ui.isCompletingLogin) "…" else t("提交授权码", "Submit Code"),
                        enabled = !ui.isCompletingLogin && codeInput.trim().length >= 8,
                        onClick = { vm.completeGoogleLogin(codeInput); codeInput = "" },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                GlassSecondaryButton(t("取消", "Cancel"), onClick = { vm.cancelGoogleLoginFlow() })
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
            title = t("模型站点密钥", "Model Site Keys"),
            subtitle = t("用于下载需要登录授权的模型。", "Used for authenticated Civitai and Hugging Face downloads."),
            icon = Icons.Rounded.Key
        )
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Civitai API Key", style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            GlassBadge(if (status.civitaiKey) t("已保存", "Saved") else t("未配置", "Not set"), if (status.civitaiKey) pal.success else pal.textMuted, if (status.civitaiKey) pal.successSoft else pal.glassInputBg)
        }
        Spacer(Modifier.height(6.dp))
        GlassTextField(civitaiInput, { civitaiInput = it }, t("输入 Civitai API Key", "Enter Civitai API Key"), visualTransformation = PasswordVisualTransformation())
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPrimaryButton(t("保存", "Save"), enabled = ui.hasSavedToken && !ui.isSavingSecrets && civitaiInput.isNotBlank(), onClick = { vm.saveSecret(civitaiKey = civitaiInput.trim()); civitaiInput = "" }, modifier = Modifier.weight(1f))
            GlassSecondaryButton(t("清除", "Clear"), tint = pal.danger, enabled = ui.hasSavedToken && !ui.isSavingSecrets && status.civitaiKey, onClick = { vm.saveSecret(clearCivitai = true) })
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = pal.glassBorderTop.copy(alpha = 0.5f))
        Spacer(Modifier.height(14.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Hugging Face Token", style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            GlassBadge(if (status.huggingfaceToken) t("已保存", "Saved") else t("未配置", "Not set"), if (status.huggingfaceToken) pal.success else pal.textMuted, if (status.huggingfaceToken) pal.successSoft else pal.glassInputBg)
        }
        Spacer(Modifier.height(6.dp))
        GlassTextField(hfInput, { hfInput = it }, t("输入 Hugging Face Token", "Enter Hugging Face Token"), visualTransformation = PasswordVisualTransformation())
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPrimaryButton(t("保存", "Save"), enabled = ui.hasSavedToken && !ui.isSavingSecrets && hfInput.isNotBlank(), onClick = { vm.saveSecret(hfToken = hfInput.trim()); hfInput = "" }, modifier = Modifier.weight(1f))
            GlassSecondaryButton(t("清除", "Clear"), tint = pal.danger, enabled = ui.hasSavedToken && !ui.isSavingSecrets && status.huggingfaceToken, onClick = { vm.saveSecret(clearHf = true) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackAndArchiveCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val categories = listOf(
        "issue" to t("问题排查", "Issue"),
        "general" to t("常规反馈", "General"),
        "mapping" to t("网盘目录", "Folders"),
        "download" to t("模型下载", "Downloads")
    )
    var selectedCategory by remember { mutableStateOf("issue") }
    var text by remember { mutableStateOf("") }

    GlassCard {
        GlassSectionHeader(
            title = t("问题反馈", "Feedback"),
            subtitle = t("记录说明会自动同步到您的网盘日志目录。", "Notes are synced to your Google Drive logs folder."),
            icon = Icons.Rounded.CloudDone,
            trailing = { if (ui.snapshot.archivePending > 0) GlassBadge(t("待同步 ${ui.snapshot.archivePending}", "Syncing ${ui.snapshot.archivePending}"), pal.warning, pal.warningSoft) }
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            categories.forEach { (slug, label) ->
                val active = slug == selectedCategory
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) pal.onAccentPrimary else pal.textSecondary,
                    modifier = Modifier.clip(RoundedCornerShape(pal.pillRadius)).background(if (active) pal.accentPrimary else pal.glassInputBg).clickable { selectedCategory = slug }.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        GlassTextField(text, { text = it }, t("说明内容", "Message"), singleLine = false, minLines = 3, maxLines = 5)
        Spacer(Modifier.height(10.dp))
        GlassPrimaryButton(
            text = if (ui.isSubmittingFeedback) t("发送中…", "Sending...") else t("发送反馈", "Send Feedback"),
            icon = Icons.Rounded.Send,
            enabled = ui.hasSavedToken && !ui.isSubmittingFeedback && text.trim().isNotEmpty(),
            onClick = { vm.submitFeedback(text, selectedCategory); text = "" },
            modifier = Modifier.fillMaxWidth()
        )
        if (ui.archiveReceipts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.archiveReceipts.forEach { rec ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(pal.controlRadius)).background(pal.glassInputBg.copy(alpha = 0.72f)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("[${rec.category}] ${rec.preview.ifBlank { rec.id.take(10) }}", style = MaterialTheme.typography.bodySmall, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (rec.isSavedToDrive) t("已同步至网盘", "Saved to Drive") else t("等待同步网盘…", "Syncing to Drive..."), style = MaterialTheme.typography.bodySmall, color = if (rec.isSavedToDrive) pal.success else pal.warning)
                        }
                        if (!rec.isSavedToDrive) {
                            IconButton(onClick = { vm.refreshArchiveReceipt(rec.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = pal.accentPrimary, modifier = Modifier.size(18.dp))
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
    val en = ui.language.isEn
    val visible = ui.visibleEvents
    var inspectedEvent by remember { mutableStateOf<ControlEventItem?>(null) }

    GlassCard {
        GlassSectionHeader(
            title = t("运行日志 (${visible.size})", "Event Log (${visible.size})"),
            subtitle = t("点击记录查看完整日志；清理仅作用于当前设备。", "Tap any entry for raw details. Clear only affects this device."),
            icon = Icons.Rounded.History,
            trailing = {
                GlassSecondaryButton(text = if (ui.isLoadingEvents) "…" else t("刷新", "Refresh"), icon = Icons.Rounded.Refresh, enabled = !ui.isLoadingEvents && ui.hasSavedToken, onClick = { vm.refreshEvents(ui.eventsLimit) })
            }
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(50, 100, 250).forEach { lim ->
                val selected = ui.eventsLimit == lim
                Text(
                    "$lim",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) pal.onAccentPrimary else pal.textSecondary,
                    modifier = Modifier.clip(RoundedCornerShape(pal.pillRadius)).background(if (selected) pal.accentPrimary else pal.glassInputBg).clickable { vm.refreshEvents(lim) }.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            GlassSecondaryButton(text = t("清理", "Clear"), icon = Icons.Rounded.Delete, onClick = { vm.clearLogsLocal() })
            if (ui.logsClearedBefore != null) {
                GlassSecondaryButton(text = t("恢复", "Restore"), onClick = { vm.restoreClearedLogsLocal() })
            }
        }
        Spacer(Modifier.height(10.dp))
        if (visible.isEmpty()) {
            Text(t("当前没有可显示的日志。", "No logs to display."), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visible.asReversed().take(80).forEach { ev ->
                    val friendlyErr = ev.friendlyError(en)
                    val hasRealErr = !friendlyErr.isNullOrBlank()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.7f))
                            .border(1.dp, when { hasRealErr -> pal.warning.copy(alpha = 0.45f); ev.isSoftNotice -> pal.info.copy(alpha = 0.4f); else -> pal.glassBorderTop.copy(alpha = 0.55f) }, RoundedCornerShape(pal.controlRadius))
                            .clickable { inspectedEvent = ev }
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(HumanLabels.eventTitle(ev.event, en), style = MaterialTheme.typography.labelLarge, color = if (hasRealErr) pal.warning else pal.textPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(ev.at.replace("T", " ").removeSuffix("+00:00"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                        }
                        val meta = listOfNotNull(
                            ev.detail?.let { HumanLabels.detailLabel(it, en) },
                            ev.gpu,
                            ev.progress?.let { "$it%" },
                            ev.reason?.let { HumanLabels.detailLabel(it, en) }
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                        ev.taskSummary(en)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = pal.accentSecondary) }
                        if (ev.isSoftNotice) Text(HumanLabels.detailLabel(ev.detail ?: "waiting_public_tunnel", en), style = MaterialTheme.typography.bodySmall, color = pal.info)
                        friendlyErr?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = pal.warning) }
                        Text(t("点击查看完整日志 ↗", "Tap for full details ↗"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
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
                    Text("${HumanLabels.eventTitle(ev.event, en)} (${ev.event})", fontWeight = FontWeight.Bold)
                    Text(ev.at.replace("T", " ").removeSuffix("+00:00"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                }
            },
            text = {
                val rawText = ev.rawJson.ifBlank { ev.toString() }
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(pal.controlRadius)).background(pal.glassInputBg).verticalScroll(rememberScrollState()).padding(10.dp)) {
                    SelectionContainer { Text(rawText, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = pal.textPrimary) }
                }
            },
            confirmButton = {
                GlassPrimaryButton(
                    text = t("复制", "Copy"),
                    icon = Icons.Rounded.ContentCopy,
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("XIcolab Log", ev.rawJson.ifBlank { ev.toString() }))
                        vm.showToast(if (en) "Log copied." else "已复制日志")
                    }
                )
            },
            dismissButton = { TextButton(onClick = { inspectedEvent = null }) { Text(t("关闭", "Close"), color = pal.textSecondary) } }
        )
    }
}

private fun openSystemBrowser(context: Context, url: String) {
    val uri = Uri.parse(url)
    runCatching { CustomTabsIntent.Builder().build().launchUrl(context, uri) }
        .onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
