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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.InstalledPlugin
import app.xicolab.studio.model.PluginDeployJob
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.GlassCard
import app.xicolab.studio.ui.theme.GlassPrimaryButton
import app.xicolab.studio.ui.theme.GlassSecondaryButton
import app.xicolab.studio.ui.theme.GlassSectionHeader
import app.xicolab.studio.ui.theme.GlassTextField
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel

@Composable
fun PluginsScreen(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
    val scroll = rememberScrollState()
    val pal = LocalGlassPalette.current
    var repoUrl by remember { mutableStateOf("") }
    var rootIdInput by remember { mutableStateOf("") }
    var autoFolders by remember { mutableStateOf(true) }
    var autoCpu by remember { mutableStateOf(true) }

    LaunchedEffect(ui.pluginPreview?.sharedRootId) {
        val detected = ui.pluginPreview?.sharedRootId
        if (!detected.isNullOrBlank()) rootIdInput = detected
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = if (isWideLayout) 22.dp else 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (ui.snapshot.pluginConflicts.isNotEmpty()) {
            InlineNoticeBox(
                t("已启用插件存在冲突：", "Conflicts among enabled plugins: ") +
                    ui.snapshot.pluginConflicts.joinToString(" | ") { it.message },
                pal.danger, pal.dangerSoft, Icons.Rounded.Error
            )
        }

        if (isWideLayout) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ImportPluginCard(
                        ui = ui, vm = vm, repoUrl = repoUrl, onRepoUrlChange = { repoUrl = it },
                        rootId = rootIdInput, onRootIdChange = { rootIdInput = it },
                        autoFolders = autoFolders, onAutoFoldersChange = { autoFolders = it },
                        autoCpu = autoCpu, onAutoCpuChange = { autoCpu = it }
                    )
                }
                Column(modifier = Modifier.weight(0.95f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ui.snapshot.pluginDeploy?.let { DeployProgressCard(it, vm) }
                    InstalledPluginsCard(ui, vm)
                }
            }
        } else {
            ImportPluginCard(
                ui = ui, vm = vm, repoUrl = repoUrl, onRepoUrlChange = { repoUrl = it },
                rootId = rootIdInput, onRootIdChange = { rootIdInput = it },
                autoFolders = autoFolders, onAutoFoldersChange = { autoFolders = it },
                autoCpu = autoCpu, onAutoCpuChange = { autoCpu = it }
            )
            ui.snapshot.pluginDeploy?.let { DeployProgressCard(it, vm) }
            InstalledPluginsCard(ui, vm)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ImportPluginCard(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    repoUrl: String,
    onRepoUrlChange: (String) -> Unit,
    rootId: String,
    onRootIdChange: (String) -> Unit,
    autoFolders: Boolean,
    onAutoFoldersChange: (Boolean) -> Unit,
    autoCpu: Boolean,
    onAutoCpuChange: (Boolean) -> Unit
) {
    val pal = LocalGlassPalette.current
    val preview = ui.pluginPreview

    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = t("导入插件仓库", "Import Plugin Repository"),
            subtitle = t("粘贴含 xicolab-plugin.json 的 GitHub / GitLab / Hugging Face 仓库地址或清单直链。", "Paste a GitHub, GitLab, or Hugging Face repo URL containing xicolab-plugin.json."),
            icon = Icons.Rounded.Extension
        )
        Spacer(Modifier.height(12.dp))
        GlassTextField(
            value = repoUrl,
            onValueChange = onRepoUrlChange,
            label = t("仓库地址或清单链接", "Repository or Manifest URL"),
            placeholder = "https://github.com/owner/repo"
        )
        Spacer(Modifier.height(10.dp))
        GlassPrimaryButton(
            text = if (ui.isInspectingPlugin) t("解析中…", "Inspecting...") else t("解析预览", "Inspect"),
            icon = Icons.Rounded.Search,
            enabled = ui.hasSavedToken && !ui.isInspectingPlugin && repoUrl.isNotBlank(),
            onClick = { vm.inspectPluginRepo(repoUrl) },
            modifier = Modifier.fillMaxWidth()
        )
        if (!ui.pluginInspectError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(ui.pluginInspectError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }

        if (preview != null) {
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .border(1.dp, pal.glassBorderTop.copy(alpha = 0.65f), RoundedCornerShape(pal.controlRadius))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${preview.name} (v${preview.version})", style = MaterialTheme.typography.titleMedium, color = pal.textPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (!preview.recommendedGpu.isNullOrBlank()) {
                        GlassBadge(t("推荐 ${preview.recommendedGpu}", "Rec ${preview.recommendedGpu}"), pal.info, pal.infoSoft)
                    }
                }
                if (preview.description.isNotBlank()) {
                    Text(preview.description, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                }
                if (preview.warningMessages.isNotEmpty()) {
                    InlineNoticeBox(
                        t("安全提示：", "Security notice: ") + preview.warningMessages.joinToString(" "),
                        pal.warning, pal.warningSoft, Icons.Rounded.Warning
                    )
                }
                if (preview.conflictMessages.isNotEmpty()) {
                    InlineNoticeBox(
                        t("冲突警告：", "Conflict warning: ") + preview.conflictMessages.joinToString(" "),
                        pal.danger, pal.dangerSoft, Icons.Rounded.Error
                    )
                }
                if (preview.missingCategories.isNotEmpty()) {
                    InlineNoticeBox(
                        if (preview.canAutoCreateFolders) t("将自动补建缺失目录：${preview.missingCategories.joinToString(", ")}", "Will auto-create: ${preview.missingCategories.joinToString(", ")}")
                        else t("缺少目录映射：${preview.missingCategories.joinToString(", ")}，请填入根目录 ID。", "Missing folders: ${preview.missingCategories.joinToString(", ")}. Enter a root folder ID."),
                        pal.info, pal.infoSoft, Icons.Rounded.CheckCircle
                    )
                }
                if (preview.needsManualRootId) {
                    GlassTextField(rootId, onRootIdChange, t("网盘根目录 ID", "Drive Root Folder ID"))
                }
                if (preview.workflowSummaries.isNotEmpty() || preview.nodeSummaries.isNotEmpty()) {
                    Text(t("工作流与自定义节点", "Workflows & Custom Nodes"), style = MaterialTheme.typography.labelMedium, color = pal.textPrimary)
                    (preview.workflowSummaries + preview.nodeSummaries).forEach { line ->
                        Text("• $line", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                    }
                }
                if (preview.models.isNotEmpty()) {
                    Text(t("模型清单（网盘已有将自动跳过）", "Models (existing Drive files skipped)"), style = MaterialTheme.typography.labelMedium, color = pal.textPrimary)
                    preview.models.forEach { m ->
                        val checked = m.id in ui.pluginSelectedModelIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(pal.glassSurfaceTop.copy(alpha = 0.55f))
                                .clickable { vm.togglePreviewModelSelection(m.id) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { vm.togglePreviewModelSelection(m.id) })
                            Column(modifier = Modifier.weight(1f)) {
                                Text(m.name.ifBlank { m.resolvedFilename ?: m.id }, style = MaterialTheme.typography.bodySmall, color = pal.textPrimary, fontWeight = FontWeight.SemiBold)
                                Text("${m.target}${m.resolvedFilename?.let { " / $it" } ?: ""}", style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                            }
                            GlassBadge(
                                text = if (m.existsOnDrive == true) t("网盘已有", "On Drive") else t("待下载", "Pending"),
                                accentColor = if (m.existsOnDrive == true) pal.success else pal.textMuted,
                                backgroundColor = if (m.existsOnDrive == true) pal.successSoft else pal.glassInputBg
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onAutoFoldersChange(!autoFolders) }) {
                    Checkbox(checked = autoFolders, onCheckedChange = onAutoFoldersChange)
                    Text(t("自动补建缺失网盘目录", "Auto-create missing Drive folders"), style = MaterialTheme.typography.bodySmall, color = pal.textPrimary)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onAutoCpuChange(!autoCpu) }) {
                    Checkbox(checked = autoCpu, onCheckedChange = onAutoCpuChange)
                    Text(t("无实例时自动开 CPU 下载并自动释放", "Auto-launch & release CPU runtime if needed"), style = MaterialTheme.typography.bodySmall, color = pal.textPrimary)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPrimaryButton(
                        text = t("一键导入部署", "Import & Deploy"),
                        icon = Icons.Rounded.CloudDownload,
                        enabled = !ui.isInstallingPlugin,
                        onClick = { vm.installPreviewPlugin(true, autoFolders, autoCpu, rootId) },
                        modifier = Modifier.weight(1f)
                    )
                    GlassSecondaryButton(
                        text = t("仅导入", "Install Only"),
                        enabled = !ui.isInstallingPlugin,
                        onClick = { vm.installPreviewPlugin(false, autoFolders, autoCpu, rootId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DeployProgressCard(job: PluginDeployJob, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(
            title = t("一键部署进度", "One-Click Deploy Progress"),
            subtitle = "${job.pluginName} · ${t("工作流", "Workflows")}: ${job.workflowsSynced} · ${t("已完成", "Done")}: ${job.completedModels + job.skippedModels}/${job.totalModels}",
            icon = Icons.Rounded.CloudDownload,
            trailing = {
                if (job.isActive) {
                    GlassSecondaryButton(text = t("取消", "Cancel"), tint = pal.danger, onClick = { vm.cancelActivePluginJob() })
                } else {
                    GlassBadge(
                        text = when (job.state) {
                            "succeeded" -> t("已完成", "Done")
                            "failed" -> t("失败", "Failed")
                            "cancelled" -> t("已取消", "Cancelled")
                            else -> job.state
                        },
                        accentColor = if (job.state == "succeeded") pal.success else pal.warning,
                        backgroundColor = if (job.state == "succeeded") pal.successSoft else pal.warningSoft
                    )
                }
            }
        )
        if (!job.error.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            InlineNoticeBox(job.error, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            job.items.forEach { it ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(pal.controlRadius))
                        .background(pal.glassInputBg.copy(alpha = 0.72f))
                        .padding(10.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(it.name, style = MaterialTheme.typography.labelLarge, color = pal.textPrimary, modifier = Modifier.weight(1f))
                        Text(it.state, style = MaterialTheme.typography.labelSmall, color = pal.accentPrimary)
                    }
                    val sub = buildString {
                        append(it.target)
                        if (!it.filename.isNullOrBlank()) append(" / ").append(it.filename)
                        if (it.bytes > 0L) {
                            append(" · ").append(HumanLabels.formatBytes(it.bytes))
                            if (it.totalBytes != null && it.totalBytes > 0L) append(" / ").append(HumanLabels.formatBytes(it.totalBytes))
                        }
                    }
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                    if (it.state == "downloading" && it.progressFraction != null) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { it.progressFraction }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledPluginsCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val plugins = ui.snapshot.plugins
    val jobActive = ui.snapshot.pluginDeploy?.isActive == true

    GlassCard {
        GlassSectionHeader(
            title = t("已安装插件 (${plugins.size})", "Installed Plugins (${plugins.size})"),
            subtitle = t("已启用插件会在 GPU 开机时自动安装节点、注入配置并预热模型。", "Enabled plugins deploy nodes, configs, and preloads on GPU startup."),
            icon = Icons.Rounded.Extension,
            trailing = { GlassSecondaryButton(text = t("刷新", "Refresh"), icon = Icons.Rounded.Refresh, onClick = { vm.refreshStateOnce(silent = false) }) }
        )
        Spacer(Modifier.height(12.dp))
        if (plugins.isEmpty()) {
            Text(t("暂未安装插件。粘贴插件仓库地址即可一键导入。", "No plugins installed yet. Paste a repository URL above."), style = MaterialTheme.typography.bodyMedium, color = pal.textSecondary)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                plugins.forEach { p: InstalledPlugin ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.72f))
                            .border(1.dp, pal.glassBorderTop.copy(alpha = 0.65f), RoundedCornerShape(pal.controlRadius))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("${p.name} (v${p.version})", style = MaterialTheme.typography.titleSmall, color = pal.textPrimary, fontWeight = FontWeight.Bold)
                        val meta = listOfNotNull(
                            "${p.customNodesCount} " + t("节点", "nodes"),
                            "${p.modelsCount} " + t("模型", "models"),
                            "${p.workflowsCount} " + t("工作流", "workflows"),
                            p.recommendedGpu?.let { t("推荐 $it", "Rec $it") },
                            if (p.unpinnedNodesCount > 0) t("⚠ ${p.unpinnedNodesCount} 未锁 SHA", "⚠ ${p.unpinnedNodesCount} unpinned") else null
                        ).joinToString(" · ")
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                        if (p.description.isNotBlank()) {
                            Text(p.description, style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (p.enabled) {
                                GlassPrimaryButton(text = t("已启用", "Enabled"), onClick = { vm.toggleInstalledPlugin(p.id, false) })
                            } else {
                                GlassSecondaryButton(text = t("已停用", "Disabled"), onClick = { vm.toggleInstalledPlugin(p.id, true) })
                            }
                            GlassSecondaryButton(text = t("下载缺失", "Deploy"), enabled = !jobActive, onClick = { vm.deployInstalledPlugin(p) })
                            GlassSecondaryButton(text = t("更新", "Update"), onClick = { vm.updateInstalledPlugin(p.id) })
                            GlassSecondaryButton(text = t("卸载", "Remove"), icon = Icons.Rounded.Delete, tint = pal.danger, onClick = { vm.uninstallInstalledPlugin(p.id) })
                        }
                    }
                }
            }
        }
    }
}
