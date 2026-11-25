package app.easycolab.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.easycolab.studio.model.DownloadSource
import app.easycolab.studio.model.DownloadTaskState
import app.easycolab.studio.model.HumanLabels
import app.easycolab.studio.model.RequestValidators
import app.easycolab.studio.model.SessionPhase
import app.easycolab.studio.ui.theme.GlassBadge
import app.easycolab.studio.ui.theme.GlassCard
import app.easycolab.studio.ui.theme.GlassPrimaryButton
import app.easycolab.studio.ui.theme.GlassSecondaryButton
import app.easycolab.studio.ui.theme.GlassSectionHeader
import app.easycolab.studio.ui.theme.GlassTextField
import app.easycolab.studio.ui.theme.LocalGlassPalette
import app.easycolab.studio.viewmodel.AppDestination
import app.easycolab.studio.viewmodel.ComfyUiState
import app.easycolab.studio.viewmodel.ComfyViewModel

@Composable
fun DownloadsScreen(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    isWideLayout: Boolean
) {
    val scroll = rememberScrollState()
    val session = ui.snapshot.session
    val isRunning = session.phase == SessionPhase.RUNNING
    val hasActiveTransfer = session.hasRunningDownload

    val targetOptions = remember(ui.writableMappedModelCategories, ui.capabilities.modelCategories) {
        ui.writableMappedModelCategories.ifEmpty { ui.capabilities.modelCategories }
    }

    var source by remember { mutableStateOf(DownloadSource.CIVITAI) }
    var target by remember(targetOptions) { mutableStateOf(targetOptions.firstOrNull { it == "loras" } ?: targetOptions.firstOrNull().orEmpty()) }
    var filename by remember { mutableStateOf("") }
    var fileFormat by remember { mutableStateOf<String?>(null) }
    var sha256 by remember { mutableStateOf("") }
    var directUrl by remember { mutableStateOf("") }
    var repoId by remember { mutableStateOf("") }
    var repoFile by remember { mutableStateOf("") }
    var revision by remember { mutableStateOf("") }
    var versionId by remember { mutableStateOf("") }
    var fileId by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = if (isWideLayout) 22.dp else 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!isRunning) {
            val pal = LocalGlassPalette.current
            InlineNoticeBox(
                text = "模型下载由云端 Colab 直接拉取并写入 Google Drive（不经过控制机），请先在「算力总览」启动实例进入 running 状态。",
                color = pal.info,
                bg = pal.infoSoft,
                icon = Icons.Rounded.CloudDownload
            )
        }

        val formCard: @Composable () -> Unit = {
            DownloadFormCard(
                ui = ui,
                isRunning = isRunning,
                hasActiveTransfer = hasActiveTransfer,
                source = source,
                onSourceChange = { source = it },
                target = target,
                targetOptions = targetOptions,
                onTargetChange = { target = it },
                filename = filename,
                onFilenameChange = { filename = it },
                fileFormat = fileFormat,
                onFileFormatChange = { fileFormat = it },
                sha256 = sha256,
                onSha256Change = { sha256 = it },
                directUrl = directUrl,
                onDirectUrlChange = { directUrl = it },
                repoId = repoId,
                onRepoIdChange = { repoId = it },
                repoFile = repoFile,
                onRepoFileChange = { repoFile = it },
                revision = revision,
                onRevisionChange = { revision = it },
                versionId = versionId,
                onVersionIdChange = { versionId = it },
                fileId = fileId,
                onFileIdChange = { fileId = it },
                onSubmit = {
                    vm.submitModelDownload(
                        source = source,
                        targetCategory = target,
                        filename = filename,
                        fileFormat = fileFormat,
                        sha256 = sha256,
                        directUrl = directUrl,
                        repoId = repoId,
                        repoFile = repoFile,
                        revision = revision,
                        versionIdRaw = versionId,
                        fileIdRaw = fileId
                    )
                }
            )
        }

        val rightPane: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                SecretsReadinessMiniCard(ui = ui, onGoSettings = { vm.selectDestination(AppDestination.SETTINGS) })
                TransferQueueCard(tasks = session.tasks.values.toList().reversed())
            }
        }

        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(modifier = Modifier.weight(1.12f)) { formCard() }
                Box(modifier = Modifier.weight(0.88f)) { rightPane() }
            }
        } else {
            formCard()
            rightPane()
        }

        Spacer(Modifier.height(12.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadFormCard(
    ui: ComfyUiState,
    isRunning: Boolean,
    hasActiveTransfer: Boolean,
    source: DownloadSource,
    onSourceChange: (DownloadSource) -> Unit,
    target: String,
    targetOptions: List<String>,
    onTargetChange: (String) -> Unit,
    filename: String,
    onFilenameChange: (String) -> Unit,
    fileFormat: String?,
    onFileFormatChange: (String?) -> Unit,
    sha256: String,
    onSha256Change: (String) -> Unit,
    directUrl: String,
    onDirectUrlChange: (String) -> Unit,
    repoId: String,
    onRepoIdChange: (String) -> Unit,
    repoFile: String,
    onRepoFileChange: (String) -> Unit,
    revision: String,
    onRevisionChange: (String) -> Unit,
    versionId: String,
    onVersionIdChange: (String) -> Unit,
    fileId: String,
    onFileIdChange: (String) -> Unit,
    onSubmit: () -> Unit
) {
    val pal = LocalGlassPalette.current
    var targetExpanded by remember { mutableStateOf(false) }
    var formatExpanded by remember { mutableStateOf(false) }

    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = "直写网盘模型下载",
            subtitle = "先写临时名并核对网盘回读后再发布，拒绝覆盖同名文件；单实例同时只运行一个下载。",
            icon = Icons.Rounded.Download
        )
        Spacer(Modifier.height(14.dp))

        // Source selector pills
        Text("下载来源", style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DownloadSource.entries.forEach { item ->
                val selected = item == source
                val shape = RoundedCornerShape(pal.pillRadius)
                Text(
                    text = item.labelZh,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) pal.onAccentPrimary else pal.textPrimary,
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) pal.accentPrimary else pal.glassInputBg)
                        .border(1.dp, if (selected) pal.accentPrimary else pal.glassBorderTop, shape)
                        .clickable { onSourceChange(item) }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Target model category dropdown
        Box {
            GlassSecondaryButton(
                text = "目标模型分类：${target.ifBlank { "请选择" }}",
                onClick = { targetExpanded = true },
                modifier = Modifier.fillMaxWidth()
            )
            DropdownMenu(expanded = targetExpanded, onDismissRequest = { targetExpanded = false }) {
                targetOptions.forEach { opt ->
                    DropdownMenuItem(
                        text = { Text(HumanLabels.categoryLabel(opt)) },
                        onClick = {
                            onTargetChange(opt)
                            targetExpanded = false
                        }
                    )
                }
            }
        }
        if (ui.writableMappedModelCategories.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "提示：请确认目标模型分类已在「网盘映射」绑定可写目录，否则提交会返回 422。",
                style = MaterialTheme.typography.bodySmall,
                color = pal.warning
            )
        }

        Spacer(Modifier.height(12.dp))
        Box {
            GlassSecondaryButton(
                text = "文件类型：${fileFormat ?: "自动识别"}",
                onClick = { formatExpanded = true },
                modifier = Modifier.fillMaxWidth()
            )
            DropdownMenu(expanded = formatExpanded, onDismissRequest = { formatExpanded = false }) {
                (listOf<String?>(null) + RequestValidators.WEIGHT_EXTENSIONS.map { it.drop(1) }).forEach { format ->
                    DropdownMenuItem(text = { Text(format ?: "自动识别") }, onClick = {
                        onFileFormatChange(format)
                        formatExpanded = false
                    })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        val preview = RequestValidators.completeModelFilename(filename, fileFormat)
        GlassTextField(
            value = filename,
            onValueChange = onFilenameChange,
            label = "保存文件名（可选）",
            placeholder = "留空沿用来源文件名",
            supportingText = when {
                preview.isEmpty() -> "不会覆盖网盘中的同名文件。"
                fileFormat == null && RequestValidators.modelFormat(preview) == null -> "将保存为：$preview + 来源后缀"
                else -> "将保存为：$preview"
            }
        )

        Spacer(Modifier.height(10.dp))
        when (source) {
            DownloadSource.DIRECT -> {
                GlassTextField(
                    value = directUrl,
                    onValueChange = onDirectUrlChange,
                    label = "HTTPS 直链 URL",
                    placeholder = "https://example.com/weights/model.safetensors",
                    supportingText = "仅限公网 443 端口 HTTPS 直链，拒绝内网与非标准端口"
                )
            }
            DownloadSource.HUGGINGFACE -> {
                GlassTextField(
                    value = repoId,
                    onValueChange = onRepoIdChange,
                    label = "repo_id (owner/model)",
                    placeholder = "例如 black-forest-labs/FLUX.1-dev"
                )
                Spacer(Modifier.height(10.dp))
                GlassTextField(
                    value = repoFile,
                    onValueChange = onRepoFileChange,
                    label = "repo_file（仓库内路径）",
                    placeholder = "例如 flux1-dev.safetensors"
                )
                Spacer(Modifier.height(10.dp))
                GlassTextField(
                    value = revision,
                    onValueChange = onRevisionChange,
                    label = "revision（留空用 main）",
                    placeholder = "main"
                )
            }
            DownloadSource.CIVITAI -> {
                GlassTextField(
                    value = versionId,
                    onValueChange = onVersionIdChange,
                    label = "version_id（模型版本编号，非模型页面编号）",
                    placeholder = "例如 123456",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Spacer(Modifier.height(10.dp))
                GlassTextField(
                    value = fileId,
                    onValueChange = onFileIdChange,
                    label = "file_id（留空用默认文件）",
                    placeholder = "例如 789012",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        GlassTextField(
            value = sha256,
            onValueChange = onSha256Change,
            label = "预期 SHA-256（可选，Civitai 自动核对官方哈希）",
            placeholder = "64 位十六进制校验值"
        )

        if (!ui.downloadError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(ui.downloadError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }

        Spacer(Modifier.height(16.dp))
        GlassPrimaryButton(
            text = when {
                ui.isSubmittingDownload -> "提交下载中…"
                hasActiveTransfer -> "已有下载运行中（单实例限 1 个）"
                !isRunning -> "需先启动实例"
                else -> "提交至云端下载"
            },
            icon = Icons.Rounded.CloudDownload,
            enabled = isRunning && !hasActiveTransfer && !ui.isSubmittingDownload,
            onClick = onSubmit,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SecretsReadinessMiniCard(
    ui: ComfyUiState,
    onGoSettings: () -> Unit
) {
    val pal = LocalGlassPalette.current
    val secrets = ui.snapshot.secretsConfigured
    GlassCard {
        GlassSectionHeader(
            title = "站点下载密钥状态",
            subtitle = "密钥仅存于控制端并按次发给当前 Worker，不会写入网盘归档。",
            icon = Icons.Rounded.Key,
            trailing = {
                GlassSecondaryButton(text = "配置密钥", onClick = onGoSettings)
            }
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassBadge(
                text = if (secrets.civitaiKey) "Civitai 密钥：已配置" else "Civitai 密钥：未配置",
                accentColor = if (secrets.civitaiKey) pal.success else pal.textMuted,
                backgroundColor = if (secrets.civitaiKey) pal.successSoft else pal.glassInputBg,
                dot = true
            )
            GlassBadge(
                text = if (secrets.huggingfaceToken) "HF Token：已配置" else "HF Token：未配置",
                accentColor = if (secrets.huggingfaceToken) pal.success else pal.textMuted,
                backgroundColor = if (secrets.huggingfaceToken) pal.successSoft else pal.glassInputBg,
                dot = true
            )
        }
    }
}

@Composable
private fun TransferQueueCard(tasks: List<DownloadTaskState>) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(
            title = "本次实例下载任务 (${tasks.size})",
            subtitle = "实时追踪云端写入字节数、SHA-256 与错误摘要（不做断点续传）",
            icon = Icons.Rounded.CloudDownload
        )
        Spacer(Modifier.height(12.dp))
        if (tasks.isEmpty()) {
            Text("当前实例尚无模型下载记录。", style = MaterialTheme.typography.bodyMedium, color = pal.textSecondary)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                tasks.forEach { task ->
                    val (badgeColor, badgeSoft, label) = when (task.state) {
                        "succeeded" -> Triple(pal.success, pal.successSoft, "已完成并回读核验")
                        "failed" -> Triple(pal.danger, pal.dangerSoft, "失败")
                        else -> Triple(pal.info, pal.infoSoft, "下载写入中")
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.72f))
                            .border(1.dp, badgeColor.copy(alpha = 0.32f), RoundedCornerShape(pal.controlRadius))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = task.filename ?: "任务 #${task.id.take(10)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = pal.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            GlassBadge(label, badgeColor, badgeSoft, dot = task.isRunning)
                        }
                        val bytesLine = buildString {
                            append("已传输：").append(HumanLabels.formatBytes(task.bytes))
                            task.totalBytes?.takeIf { it > 0 }?.let { total ->
                                append(" / ").append(HumanLabels.formatBytes(total))
                            }
                        }
                        Text(bytesLine, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                        if (task.isRunning) {
                            val frac = task.progressFraction
                            if (frac != null) {
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)),
                                    color = pal.accentPrimary,
                                    trackColor = pal.glassSurfaceBottom
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)),
                                    color = pal.accentPrimary,
                                    trackColor = pal.glassSurfaceBottom
                                )
                            }
                        }
                        if (!task.sha256.isNullOrBlank()) {
                            Text(
                                text = "SHA-256: ${task.sha256}",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.success,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!task.error.isNullOrBlank()) {
                            Text(
                                text = HumanLabels.friendlyErrorZh(null, task.error),
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.warning
                            )
                        }
                    }
                }
            }
        }
    }
}
