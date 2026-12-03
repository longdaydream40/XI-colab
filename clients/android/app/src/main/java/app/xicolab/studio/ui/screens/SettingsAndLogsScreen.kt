package app.xicolab.studio.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xicolab.studio.R
import app.xicolab.studio.model.ControlEventItem
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.OAuthUrlValidator
import app.xicolab.studio.security.AppThemeMode
import app.xicolab.studio.security.ConnectionMode
import app.xicolab.studio.ui.i18n.AppLanguage
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.GlassCard
import app.xicolab.studio.ui.theme.GlassGhostButton
import app.xicolab.studio.ui.theme.GlassPrimaryButton
import app.xicolab.studio.ui.theme.GlassSecondaryButton
import app.xicolab.studio.ui.theme.GlassSectionHeader
import app.xicolab.studio.ui.theme.GlassTextField
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.ui.theme.MonochromeListContainer
import app.xicolab.studio.ui.theme.StatusDot
import app.xicolab.studio.ui.theme.TechoSticker
import app.xicolab.studio.ui.theme.monochromeSwitchColors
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
            .padding(horizontal = if (isWideLayout) 24.dp else 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val leftColumn: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                LanguageCard(ui = ui, vm = vm)
                ThemeAppearanceCard(ui = ui, vm = vm)
                ServerConnectionCard(ui = ui, vm = vm)
                GoogleOAuthCard(
                    ui = ui,
                    vm = vm,
                    onOpenUrl = { url ->
                        if (!openSystemBrowser(context, url)) {
                            vm.showToast(
                                if (ui.language.isEn) "Blocked untrusted OAuth URL." else "已拦截非受信的 OAuth 授权地址",
                                isError = true
                            )
                        }
                    }
                )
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
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun LanguageCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val trackShape = RoundedCornerShape(pal.controlRadius)
    GlassCard {
        GlassSectionHeader(
            title = t("界面语言 / Language", "Language / 界面语言"),
            subtitle = t("即时切换中英文界面", "Switch between Chinese and English immediately")
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(trackShape)
                .background(pal.surfaceSubtle)
                .border(1.dp, pal.glassBorderTop, trackShape)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            listOf(AppLanguage.ZH to "简体中文", AppLanguage.EN to "English").forEach { (lang, label) ->
                val selected = ui.language == lang
                val itemShape = RoundedCornerShape(4.dp)
                val bg = when {
                    !selected -> Color.Transparent
                    pal.isDark -> pal.surfaceSelected
                    else -> pal.glassSurfaceTop
                }
                val shadowMod = if (selected && !pal.isDark) {
                    Modifier.shadow(1.dp, itemShape, ambientColor = pal.glassShadow, spotColor = pal.glassShadow)
                } else {
                    Modifier
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .then(shadowMod)
                        .clip(itemShape)
                        .background(bg)
                        .clickable { vm.setLanguage(lang) }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) pal.textPrimary else pal.textMuted,
                        fontWeight = FontWeight.Medium
                    )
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
            subtitle = t("秋池手帐、深色与浅色主题即时切换", "Switch between Autumn Techo, Dark and Light themes"),
            trailing = if (pal.isTecho) {
                { TechoSticker(drawableRes = R.drawable.techo_ginkgo_leaf, width = 34.dp) }
            } else null
        )
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeOptionCard(
                title = t("秋池", "Techo"),
                subtitle = t("秋池 · 手帐", "Autumn · Techo"),
                selected = ui.themeMode == AppThemeMode.AUTUMN_TECHO,
                previewBg = Color(0xFFF6F1E7),
                previewRail = Color(0xFFE6F1F8),
                previewLine = Color(0xFFDFD5C5),
                previewRed = Color(0xFF5D8FB5),
                onClick = { vm.setThemeMode(AppThemeMode.AUTUMN_TECHO) },
                modifier = Modifier.weight(1f)
            )
            ThemeOptionCard(
                title = t("深色", "Dark"),
                subtitle = t("深色 · 石墨", "Dark · Graphite"),
                selected = ui.themeMode == AppThemeMode.OBSIDIAN_LUXE,
                previewBg = Color(0xFF0A0A0B),
                previewRail = Color(0xFF18181B),
                previewLine = Color(0xFF232327),
                previewRed = Color(0xFFE5484D),
                onClick = { vm.setThemeMode(AppThemeMode.OBSIDIAN_LUXE) },
                modifier = Modifier.weight(1f)
            )
            ThemeOptionCard(
                title = t("浅色", "Light"),
                subtitle = t("浅色 · 纸白", "Light · Paper"),
                selected = ui.themeMode == AppThemeMode.PEACH_SOUFFLE,
                previewBg = Color(0xFFF1F0EC),
                previewRail = Color(0xFFEBE9E4),
                previewLine = Color(0xFFDEDBD4),
                previewRed = Color(0xFFDC2626),
                onClick = { vm.setThemeMode(AppThemeMode.PEACH_SOUFFLE) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ThemeOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    previewBg: Color,
    previewRail: Color,
    previewLine: Color,
    previewRed: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalGlassPalette.current
    val cardShape = RoundedCornerShape(8.dp)
    val previewShape = RoundedCornerShape(5.dp)

    Column(
        modifier = modifier
            .clip(cardShape)
            .background(pal.glassSurfaceTop)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) pal.textPrimary else pal.glassBorderTop,
                shape = cardShape
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(previewShape)
                .background(previewBg)
                .border(1.dp, previewLine, previewShape)
        ) {
            Column(
                modifier = Modifier
                    .width(24.dp)
                    .fillMaxHeight()
                    .background(previewRail)
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(previewRed))
                Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(previewLine))
                Box(Modifier.fillMaxWidth(0.75f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(previewLine))
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(previewLine))
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight().padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(Modifier.fillMaxWidth(0.55f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(previewLine))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(3.dp))
                        .border(1.dp, previewLine, RoundedCornerShape(3.dp))
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = pal.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            vm.importLocalDriveOAuthUri(uri)
        }
    }

    GlassCard {
        GlassSectionHeader(
            title = t("控制端连接", "Controller Connection"),
            subtitle = if (isLocalMode)
                t("本机直连免服务器，前台保活运行", "Local serverless engine with foreground keepalive")
            else
                t("填写控制端地址与配对令牌，加密保存在本机", "Enter controller address and encrypted pairing token"),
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
                    dot = true,
                    pulse = ui.isConnected && !ui.isDisconnected
                )
            }
        )

        Spacer(Modifier.height(12.dp))
        Text(t("运行模式", "Run Mode"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                ConnectionMode.LOCAL_DIRECT to (t("本机直连", "Local Direct") to t("无需服务器", "Serverless")),
                ConnectionMode.REMOTE to (t("远程控制端", "Remote Server") to t("连接 Linux 服务", "Linux Server"))
            ).forEach { (mode, labels) ->
                val selected = ui.connectionMode == mode
                val shape = RoundedCornerShape(8.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(pal.glassSurfaceTop)
                        .border(if (selected) 2.dp else 1.dp, if (selected) pal.textPrimary else pal.glassBorderTop, shape)
                        .clickable { vm.setConnectionMode(mode) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(labels.first, style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
                    Text(labels.second, style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        if (isLocalMode) {
            val boxShape = RoundedCornerShape(8.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(boxShape)
                    .background(pal.surfaceSubtle)
                    .border(1.dp, pal.glassBorderTop, boxShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(t("本机引擎地址（前台保活已开启）", "Local Engine Endpoint (Foreground Keepalive)"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                Text(
                    ui.localEndpoint ?: "http://127.0.0.1:8765",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                    color = pal.textPrimary,
                    fontWeight = FontWeight.Medium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassSecondaryButton(
                        text = t("复制 Agent 配置", "Copy Agent Env"),
                        icon = Icons.Rounded.ContentCopy,
                        enabled = !ui.localEndpoint.isNullOrBlank() && !ui.localToken.isNullOrBlank(),
                        onClick = {
                            val envText = "XICOLAB_SERVER=${ui.localEndpoint}\nXICOLAB_TOKEN=${ui.localToken}"
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = ClipData.newPlainText("XIcolab Local Agent", envText)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                clip.description.extras = PersistableBundle().apply {
                                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                }
                            }
                            cm?.setPrimaryClip(clip)
                            vm.showToast(if (en) "Copied local Agent endpoint & token." else "已复制本机 Agent 地址与令牌")
                        }
                    )
                    GlassSecondaryButton(
                        text = if (ui.isPinging) "…" else ui.controlRttMs?.let { "$it ms" } ?: t("测速", "Ping"),
                        icon = Icons.Rounded.Speed,
                        enabled = !ui.isPinging && ui.hasSavedToken,
                        onClick = { vm.pingControlServer() }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(t("开发者热同步 (--dev-mode)", "Dev Mode (--dev-mode)"), style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, fontWeight = FontWeight.Medium)
                    Text(t("允许同步 ComfyUI 核心源码", "Allow syncing ComfyUI core source"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                }
                Switch(
                    checked = ui.localDevMode,
                    onCheckedChange = { vm.setLocalDevMode(it) },
                    colors = monochromeSwitchColors()
                )
            }
            HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
            Spacer(Modifier.height(12.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(t("Google Drive OAuth 客户端", "Google Drive OAuth Client"), style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusDot(color = if (ui.hasLocalDriveOAuth) pal.success else pal.warning, size = 6.dp)
                    Text(
                        if (ui.hasLocalDriveOAuth) t("已配置", "Configured") else t("未配置", "Not set"),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ui.hasLocalDriveOAuth) pal.success else pal.warning
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                t("Colab 授权已内置公共客户端；仅 Drive 需导入桌面端 OAuth JSON（Keystore 加密保存）。", "Colab uses the built-in client; import Desktop OAuth JSON for Drive (encrypted via Keystore)."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary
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
                        Icon(if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = null, tint = pal.textMuted)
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
                    text = if (ui.isPinging) "…" else ui.controlRttMs?.let { "$it ms" } ?: t("测速", "Ping"),
                    icon = Icons.Rounded.Speed,
                    enabled = !ui.isPinging && ui.hasSavedToken,
                    onClick = { vm.pingControlServer() }
                )
                if (ui.hasSavedToken) {
                    IconButton(onClick = { vm.clearSavedToken() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Delete, contentDescription = t("清除令牌", "Clear Token"), tint = pal.danger, modifier = Modifier.size(18.dp))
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
    var callbackInput by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    val stripShape = RoundedCornerShape(8.dp)

    GlassCard {
        GlassSectionHeader(
            title = t("Google 账号授权", "Google Account Authorization"),
            subtitle = t("依次授权 Google Drive 与 Colab", "Authorize Google Drive and Colab in two steps")
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(stripShape)
                .border(1.dp, pal.glassBorderTop, stripShape)
        ) {
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusDot(color = if (ui.snapshot.google.drive != null) pal.success else pal.textMuted, size = 6.dp)
                    Text(t("第 1 步 · Drive", "Step 1 · Drive"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                }
                Text(
                    ui.snapshot.google.drive ?: t("未授权", "Not linked"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ui.snapshot.google.drive != null) pal.textPrimary else pal.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(pal.glassBorderTop))
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusDot(color = if (ui.snapshot.google.colab != null) pal.success else pal.textMuted, size = 6.dp)
                    Text(t("第 2 步 · Colab", "Step 2 · Colab"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                }
                Text(
                    ui.snapshot.google.colab ?: t("未授权", "Not linked"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ui.snapshot.google.colab != null) pal.textPrimary else pal.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
            val boxShape = RoundedCornerShape(8.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(boxShape)
                    .background(pal.surfaceSubtle)
                    .border(1.dp, pal.borderStrong, boxShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusDot(color = pal.accentSecondary, size = 8.dp)
                    Text(
                        when (flow.step) {
                            "drive" -> t("第 1 步：请在浏览器完成 Google Drive 授权", "Step 1: Complete Google Drive authorization in browser")
                            "colab" -> t("第 2 步：打开 Colab 授权页并粘贴授权码", "Step 2: Open Colab auth page and paste code below")
                            else -> t("授权未完成，请重试", "Authorization failed. Please retry.")
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = pal.textPrimary
                    )
                }
                if (flow.step == "drive") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        flow.driveUrl?.let { url -> GlassSecondaryButton(t("打开页面", "Open Page"), icon = Icons.Rounded.OpenInBrowser, onClick = { onOpenUrl(url) }) }
                        GlassSecondaryButton(t("检查进度", "Check Status"), onClick = { vm.checkGoogleLoginProgressNow() }, modifier = Modifier.weight(1f))
                    }
                    GlassTextField(
                        value = callbackInput,
                        onValueChange = { callbackInput = it },
                        label = t("粘贴回调地址（若跳转 127.0.0.1 无法访问）", "Paste callback URL (if 127.0.0.1 fails)"),
                        placeholder = "http://127.0.0.1:8767/google/callback?state=...&code=..."
                    )
                    GlassPrimaryButton(
                        text = if (ui.isCompletingLogin) "…" else t("提交回调地址", "Submit Callback URL"),
                        enabled = !ui.isCompletingLogin && callbackInput.trim().length >= 8,
                        onClick = { vm.submitDriveCallback(callbackInput, onOpenUrl); callbackInput = "" },
                        modifier = Modifier.fillMaxWidth()
                    )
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
            subtitle = t("用于需要登录授权的模型下载", "Used for authenticated Civitai and HF downloads")
        )
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Civitai API Key", style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusDot(color = if (status.civitaiKey) pal.success else pal.textMuted, size = 6.dp)
                Text(if (status.civitaiKey) t("已保存", "Saved") else t("未配置", "Not set"), style = MaterialTheme.typography.labelSmall, color = if (status.civitaiKey) pal.success else pal.textMuted)
            }
        }
        Spacer(Modifier.height(6.dp))
        GlassTextField(civitaiInput, { civitaiInput = it }, t("输入 Civitai API Key", "Enter Civitai API Key"), visualTransformation = PasswordVisualTransformation())
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassPrimaryButton(t("保存", "Save"), enabled = ui.hasSavedToken && !ui.isSavingSecrets && civitaiInput.isNotBlank(), onClick = { vm.saveSecret(civitaiKey = civitaiInput.trim()); civitaiInput = "" }, modifier = Modifier.weight(1f))
            GlassSecondaryButton(t("清除", "Clear"), tint = pal.danger, enabled = ui.hasSavedToken && !ui.isSavingSecrets && status.civitaiKey, onClick = { vm.saveSecret(clearCivitai = true) })
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
        Spacer(Modifier.height(14.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Hugging Face Token", style = MaterialTheme.typography.labelLarge, color = pal.textPrimary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusDot(color = if (status.huggingfaceToken) pal.success else pal.textMuted, size = 6.dp)
                Text(if (status.huggingfaceToken) t("已保存", "Saved") else t("未配置", "Not set"), style = MaterialTheme.typography.labelSmall, color = if (status.huggingfaceToken) pal.success else pal.textMuted)
            }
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
            subtitle = t("记录会自动同步至网盘日志目录", "Notes sync to your Google Drive logs folder"),
            trailing = {
                if (ui.snapshot.archivePending > 0) {
                    GlassBadge(t("待同步 ${ui.snapshot.archivePending}", "Syncing ${ui.snapshot.archivePending}"), pal.warning, pal.warningSoft, dot = true)
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            categories.forEach { (slug, label) ->
                val active = slug == selectedCategory
                val chipShape = RoundedCornerShape(pal.controlRadius)
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) pal.textPrimary else pal.textSecondary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(chipShape)
                        .background(if (active) pal.surfaceSelected else pal.surfaceSubtle)
                        .then(if (active) Modifier.border(1.dp, pal.borderStrong, chipShape) else Modifier)
                        .clickable { selectedCategory = slug }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        GlassTextField(text, { text = it }, t("说明内容", "Message"), singleLine = false, minLines = 3, maxLines = 5)
        Spacer(Modifier.height(10.dp))
        GlassPrimaryButton(
            text = if (ui.isSubmittingFeedback) t("发送中…", "Sending...") else t("发送反馈", "Send Feedback"),
            icon = Icons.AutoMirrored.Rounded.Send,
            enabled = ui.hasSavedToken && !ui.isSubmittingFeedback && text.trim().isNotEmpty(),
            onClick = { vm.submitFeedback(text, selectedCategory); text = "" },
            modifier = Modifier.fillMaxWidth()
        )
        if (ui.archiveReceipts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            MonochromeListContainer {
                ui.archiveReceipts.forEachIndexed { idx, rec ->
                    if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("[${rec.category}] ${rec.preview.ifBlank { rec.id.take(10) }}", style = MaterialTheme.typography.bodySmall, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (rec.isSavedToDrive) t("已同步至网盘", "Saved to Drive") else t("等待同步网盘…", "Syncing to Drive..."), style = MaterialTheme.typography.labelSmall, color = if (rec.isSavedToDrive) pal.success else pal.warning)
                        }
                        if (!rec.isSavedToDrive) {
                            IconButton(onClick = { vm.refreshArchiveReceipt(rec.id) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = pal.textSecondary, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = pal.success, modifier = Modifier.size(16.dp))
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
            subtitle = t("点击记录查看原始详情，清理仅作用于本机", "Tap any entry for raw JSON; clear affects this device only"),
            trailing = {
                GlassGhostButton(
                    text = if (ui.isLoadingEvents) "…" else t("刷新", "Refresh"),
                    icon = Icons.Rounded.Refresh,
                    enabled = !ui.isLoadingEvents && ui.hasSavedToken,
                    onClick = { vm.refreshEvents(ui.eventsLimit) }
                )
            }
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            val segShape = RoundedCornerShape(pal.controlRadius)
            Row(
                modifier = Modifier
                    .clip(segShape)
                    .background(pal.surfaceSubtle)
                    .border(1.dp, pal.glassBorderTop, segShape)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf(50, 100, 250).forEach { lim ->
                    val selected = ui.eventsLimit == lim
                    val itemShape = RoundedCornerShape(4.dp)
                    val bg = when {
                        !selected -> Color.Transparent
                        pal.isDark -> pal.surfaceSelected
                        else -> pal.glassSurfaceTop
                    }
                    Text(
                        "$lim",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        color = if (selected) pal.textPrimary else pal.textMuted,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(itemShape)
                            .background(bg)
                            .clickable { vm.refreshEvents(lim) }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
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
            MonochromeListContainer {
                visible.asReversed().take(80).forEachIndexed { idx, ev ->
                    if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                    val friendlyErr = ev.friendlyError(en)
                    val hasRealErr = !friendlyErr.isNullOrBlank()
                    val dotColor = when {
                        hasRealErr -> pal.warning
                        ev.isSoftNotice -> pal.info
                        else -> pal.textMuted
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { inspectedEvent = ev }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                StatusDot(color = dotColor, size = 6.dp)
                                Text(
                                    HumanLabels.eventTitle(ev.event, en),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (hasRealErr) pal.warning else pal.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                ev.at.replace("T", " ").removeSuffix("+00:00"),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = pal.textMuted
                            )
                        }
                        val meta = listOfNotNull(
                            ev.detail?.let { HumanLabels.detailLabel(it, en) },
                            ev.gpu,
                            ev.progress?.let { "$it%" },
                            ev.reason?.let { HumanLabels.detailLabel(it, en) }
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                        ev.taskSummary(en)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = pal.info) }
                        if (ev.isSoftNotice) Text(HumanLabels.detailLabel(ev.detail ?: "waiting_public_tunnel", en), style = MaterialTheme.typography.bodySmall, color = pal.info)
                        friendlyErr?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = pal.warning) }
                    }
                }
            }
        }
    }

    inspectedEvent?.let { ev ->
        AlertDialog(
            onDismissRequest = { inspectedEvent = null },
            containerColor = pal.glassSurfaceTop,
            titleContentColor = pal.textPrimary,
            textContentColor = pal.textSecondary,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${HumanLabels.eventTitle(ev.event, en)} (${ev.event})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        ev.at.replace("T", " ").removeSuffix("+00:00"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = pal.textMuted
                    )
                }
            },
            text = {
                val rawText = ev.rawJson.ifBlank { ev.toString() }
                val termShape = RoundedCornerShape(8.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(termShape)
                        .background(pal.terminalBg)
                        .border(1.dp, pal.glassBorderTop, termShape)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    SelectionContainer {
                        Text(
                            rawText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 18.sp,
                            color = pal.terminalFg
                        )
                    }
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

private fun openSystemBrowser(context: Context, url: String): Boolean {
    if (!OAuthUrlValidator.isAllowedOAuthUrl(url)) return false
    val uri = Uri.parse(url.trim())
    if (!"https".equals(uri.scheme, ignoreCase = true) || !"accounts.google.com".equals(uri.host, ignoreCase = true)) {
        return false
    }
    val launched = runCatching { CustomTabsIntent.Builder().build().launchUrl(context, uri) }.isSuccess ||
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    return launched
}
