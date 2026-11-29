package app.xicolab.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xicolab.studio.R
import app.xicolab.studio.model.DownloadLinkParser
import app.xicolab.studio.model.DownloadTaskState
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.RequestValidators
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.GlassCard
import app.xicolab.studio.ui.theme.GlassPrimaryButton
import app.xicolab.studio.ui.theme.GlassSecondaryButton
import app.xicolab.studio.ui.theme.GlassSectionHeader
import app.xicolab.studio.ui.theme.GlassTextField
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.ui.theme.MonochromeListContainer
import app.xicolab.studio.ui.theme.StatusDot
import app.xicolab.studio.ui.theme.TechoSticker
import app.xicolab.studio.viewmodel.AppDestination
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel

@Composable
fun DownloadsScreen(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
    val scroll = rememberScrollState()
    val en = ui.language.isEn
    val session = ui.activeSession
    val isRunning = session.phase == SessionPhase.RUNNING
    val hasActiveTransfer = session.hasRunningDownload

    val targetOptions = remember(ui.writableMappedModelCategories, ui.capabilities.modelCategories) {
        ui.writableMappedModelCategories.ifEmpty { ui.capabilities.modelCategories }
    }

    var urlInput by remember { mutableStateOf("") }
    var target by remember(targetOptions) { mutableStateOf(targetOptions.firstOrNull { it == "loras" } ?: targetOptions.firstOrNull().orEmpty()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var filename by remember { mutableStateOf("") }
    var fileFormat by remember { mutableStateOf<String?>(null) }
    var fileId by remember { mutableStateOf("") }
    var sha256 by remember { mutableStateOf("") }
    var quickCivitaiKey by remember { mutableStateOf("") }

    val parsed = remember(urlInput, en) { DownloadLinkParser.inspect(urlInput, en) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = if (isWideLayout) 24.dp else 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!isRunning) {
            val pal = LocalGlassPalette.current
            InlineNoticeBox(
                text = t("请先启动一台运行中的实例（推荐 CPU 无卡下载模式以降低算力消耗）。", "Start an instance first. CPU Download Mode is recommended for lower compute cost."),
                color = pal.info,
                bg = pal.infoSoft,
                icon = Icons.Rounded.CloudDownload
            )
        }

        val formCard: @Composable () -> Unit = {
            val pal = LocalGlassPalette.current
            var targetExpanded by remember { mutableStateOf(false) }
            var formatExpanded by remember { mutableStateOf(false) }

            GlassCard {
                GlassSectionHeader(
                    title = t("下载模型到网盘", "Download Models to Drive"),
                    subtitle = t("粘贴 Civitai、Hugging Face 或 HTTPS 链接直写网盘", "Paste Civitai, Hugging Face, or direct HTTPS links to Drive"),
                    trailing = if (pal.isTecho) {
                        { TechoSticker(drawableRes = R.drawable.techo_paper_boat, width = 66.dp) }
                    } else null
                )
                Spacer(Modifier.height(14.dp))

                GlassTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = t("模型链接（Civitai / Hugging Face / HTTPS）", "Model Link (Civitai, Hugging Face, HTTPS)"),
                    placeholder = "https://civitai.com/models/...  or  https://huggingface.co/..."
                )

                if (parsed.badgeText.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    InlineNoticeBox(
                        text = parsed.badgeText,
                        color = if (parsed.isValid) pal.success else pal.warning,
                        bg = if (parsed.isValid) pal.successSoft else pal.warningSoft,
                        icon = Icons.Rounded.Link
                    )
                }

                if (parsed.needsCivitaiKey && !ui.snapshot.secretsConfigured.civitaiKey) {
                    Spacer(Modifier.height(10.dp))
                    val noticeShape = RoundedCornerShape(pal.controlRadius)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(noticeShape)
                            .background(pal.surfaceSubtle)
                            .border(1.dp, pal.glassBorderTop, noticeShape)
                    ) {
                        Box(modifier = Modifier.width(2.5.dp).fillMaxHeight().background(pal.warning))
                        Column(
                            modifier = Modifier.weight(1f).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                t("下载 Civitai 模型需先保存 API Key（civitai.com/user/account 的 API Keys）", "Civitai downloads require an API Key (civitai.com/user/account, API Keys)"),
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.textSecondary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                GlassTextField(
                                    value = quickCivitaiKey,
                                    onValueChange = { quickCivitaiKey = it },
                                    label = "Civitai API Key",
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.weight(1f)
                                )
                                GlassPrimaryButton(
                                    text = t("保存", "Save"),
                                    enabled = quickCivitaiKey.isNotBlank() && !ui.isSavingSecrets,
                                    onClick = {
                                        vm.saveSecret(civitaiKey = quickCivitaiKey.trim())
                                        quickCivitaiKey = ""
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Box {
                    GlassSecondaryButton(
                        text = t("保存到分类：", "Save to: ") + (target.ifBlank { t("请选择", "Select") }),
                        onClick = { targetExpanded = true },
                        modifier = Modifier.fillMaxWidth()
                    )
                    DropdownMenu(expanded = targetExpanded, onDismissRequest = { targetExpanded = false }) {
                        targetOptions.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(HumanLabels.categoryLabel(opt, en)) },
                                onClick = {
                                    target = opt
                                    targetExpanded = false
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(pal.controlRadius))
                        .clickable { showAdvanced = !showAdvanced }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(t("高级选项（文件名 / 格式 / SHA-256）", "Advanced Options (Filename / Format / SHA-256)"), style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
                    Icon(if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = pal.textMuted, modifier = Modifier.size(18.dp))
                }

                if (showAdvanced) {
                    val advShape = RoundedCornerShape(8.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(advShape)
                            .background(pal.surfaceSubtle)
                            .border(1.dp, pal.glassBorderTop, advShape)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val preview = RequestValidators.completeModelFilename(filename, fileFormat)
                        GlassTextField(
                            value = filename,
                            onValueChange = { filename = it },
                            label = t("自定义文件名（留空自动命名）", "Custom Filename (optional)"),
                            supportingText = if (preview.isEmpty()) t("留空将自动使用原文件名", "Leave blank to keep original name") else t("保存为：$preview", "Will save as: $preview")
                        )
                        Box {
                            GlassSecondaryButton(
                                text = t("文件格式：", "Format: ") + (fileFormat ?: t("自动", "Auto")),
                                onClick = { formatExpanded = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                            DropdownMenu(expanded = formatExpanded, onDismissRequest = { formatExpanded = false }) {
                                (listOf<String?>(null) + RequestValidators.WEIGHT_EXTENSIONS.map { it.drop(1) }).forEach { fmt ->
                                    DropdownMenuItem(
                                        text = { Text(fmt ?: t("自动", "Auto")) },
                                        onClick = { fileFormat = fmt; formatExpanded = false }
                                    )
                                }
                            }
                        }
                        GlassTextField(
                            value = fileId,
                            onValueChange = { fileId = it },
                            label = t("Civitai 文件 ID（多文件时可选）", "Civitai File ID (optional)"),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        GlassTextField(
                            value = sha256,
                            onValueChange = { sha256 = it },
                            label = t("SHA-256 校验码（可选）", "Expected SHA-256 (optional)")
                        )
                    }
                }

                if (!ui.downloadError.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    InlineNoticeBox(ui.downloadError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
                }

                Spacer(Modifier.height(14.dp))
                GlassPrimaryButton(
                    text = when {
                        ui.isSubmittingDownload -> t("提交中…", "Submitting...")
                        hasActiveTransfer -> t("当前实例正在下载中…", "Download in progress...")
                        !isRunning -> t("请先启动实例", "Start an instance first")
                        else -> t("下载到网盘 (${session.gpu ?: "实例"})", "Download to Drive (${session.gpu ?: "Instance"})")
                    },
                    icon = Icons.Rounded.CloudDownload,
                    enabled = isRunning && !hasActiveTransfer && !ui.isSubmittingDownload && parsed.isValid,
                    onClick = {
                        vm.submitSmartDownload(urlInput, target, filename, fileFormat, sha256, fileId)
                        urlInput = ""
                        filename = ""
                        fileId = ""
                        sha256 = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        val rightPane: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SecretsReadinessMiniCard(ui = ui, onGoSettings = { vm.selectDestination(AppDestination.SETTINGS) })
                TransferQueueCard(tasks = session.tasks.values.toList().reversed(), en = en)
            }
        }

        if (isWideLayout) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                Box(modifier = Modifier.weight(1.12f)) { formCard() }
                Box(modifier = Modifier.weight(0.88f)) { rightPane() }
            }
        } else {
            formCard()
            rightPane()
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SecretsReadinessMiniCard(ui: ComfyUiState, onGoSettings: () -> Unit) {
    val pal = LocalGlassPalette.current
    val secrets = ui.snapshot.secretsConfigured
    GlassCard {
        GlassSectionHeader(
            title = t("下载站点密钥", "Site Credentials"),
            trailing = { GlassSecondaryButton(text = t("管理密钥", "Manage"), onClick = onGoSettings) }
        )
        Spacer(Modifier.height(12.dp))
        MonochromeListContainer {
            CredentialStatusRow("Civitai API Key", secrets.civitaiKey)
            HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
            CredentialStatusRow("Hugging Face Token", secrets.huggingfaceToken)
        }
    }
}

@Composable
private fun CredentialStatusRow(label: String, configured: Boolean) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = pal.textPrimary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusDot(color = if (configured) pal.success else pal.textMuted, size = 6.dp)
            Text(
                text = if (configured) t("已配置", "Ready") else t("未配置", "Not set"),
                style = MaterialTheme.typography.labelSmall,
                color = if (configured) pal.success else pal.textMuted
            )
        }
    }
}

@Composable
private fun TransferQueueCard(tasks: List<DownloadTaskState>, en: Boolean) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(title = t("当前实例下载进度 (${tasks.size})", "Download Progress (${tasks.size})"))
        Spacer(Modifier.height(12.dp))
        if (tasks.isEmpty()) {
            Text(t("当前实例暂无下载任务", "No downloads on this instance yet."), style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
        } else {
            MonochromeListContainer {
                tasks.forEachIndexed { idx, task ->
                    if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                    val (badgeColor, badgeSoft, label) = when (task.state) {
                        "succeeded" -> Triple(pal.success, pal.successSoft, t("已完成", "Completed"))
                        "failed" -> Triple(pal.danger, pal.dangerSoft, t("未完成", "Failed"))
                        else -> Triple(pal.info, pal.infoSoft, t("下载中", "Downloading"))
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = task.filename ?: "#${task.id.take(10)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = pal.textPrimary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            GlassBadge(label, badgeColor, badgeSoft, dot = true, pulse = task.isRunning)
                        }
                        val bytesLine = buildString {
                            append(HumanLabels.formatBytes(task.bytes))
                            task.totalBytes?.takeIf { it > 0 }?.let { total -> append(" / ").append(HumanLabels.formatBytes(total)) }
                        }
                        Text(bytesLine, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = pal.textSecondary)
                        if (task.isRunning) {
                            val frac = task.progressFraction
                            if (frac != null) {
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                                    color = pal.info,
                                    trackColor = pal.surfaceSelected
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                                    color = pal.info,
                                    trackColor = pal.surfaceSelected
                                )
                            }
                        }
                        if (!task.sha256.isNullOrBlank()) {
                            Text(
                                "SHA-256: ${task.sha256}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = pal.success,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!task.error.isNullOrBlank()) {
                            Text(HumanLabels.friendlyError(null, task.error, en), style = MaterialTheme.typography.bodySmall, color = pal.warning)
                        }
                    }
                }
            }
        }
    }
}
