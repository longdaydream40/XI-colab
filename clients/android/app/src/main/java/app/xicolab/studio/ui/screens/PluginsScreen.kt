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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xicolab.studio.R
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.InstalledPlugin
import app.xicolab.studio.model.PluginDeployJob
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
import app.xicolab.studio.ui.theme.monochromeCheckboxColors
import app.xicolab.studio.ui.theme.monochromeSwitchColors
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
            .padding(horizontal = if (isWideLayout) 24.dp else 16.dp, vertical = 16.dp),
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
        Spacer(Modifier.height(8.dp))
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

    GlassCard {
        GlassSectionHeader(
            title = t("导入插件仓库", "Import Plugin Repository"),
            subtitle = t("粘贴含 xicolab-plugin.json 的仓库或清单链接", "Paste a repo or manifest URL with xicolab-plugin.json"),
            trailing = if (pal.isTecho) {
                { TechoSticker(drawableRes = R.drawable.techo_kitten_play, width = 72.dp) }
            } else null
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
            val boxShape = RoundedCornerShape(8.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(boxShape)
                    .background(pal.surfaceSubtle)
                    .border(1.dp, pal.glassBorderTop, boxShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${preview.name} · v${preview.version}",
                        style = MaterialTheme.typography.titleMedium,
                        color = pal.textPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!preview.recommendedGpu.isNullOrBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            t("推荐 ${preview.recommendedGpu}", "Rec ${preview.recommendedGpu}"),
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textSecondary
                        )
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
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(t("工作流与自定义节点", "Workflows & Custom Nodes"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                        (preview.workflowSummaries + preview.nodeSummaries).forEach { line ->
                            Text("· $line", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                        }
                    }
                }
                if (preview.models.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(t("模型清单（网盘已有将自动跳过）", "Models (existing Drive files skipped)"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                        MonochromeListContainer {
                            preview.models.forEachIndexed { idx, m ->
                                if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                                val checked = m.id in ui.pluginSelectedModelIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { vm.togglePreviewModelSelection(m.id) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { vm.togglePreviewModelSelection(m.id) },
                                        colors = monochromeCheckboxColors()
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            m.name.ifBlank { m.resolvedFilename ?: m.id },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = pal.textPrimary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "${m.target}${m.resolvedFilename?.let { " / $it" } ?: ""}",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = pal.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (m.existsOnDrive == true) t("已有", "On Drive") else t("待下载", "Pending"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (m.existsOnDrive == true) pal.success else pal.textMuted
                                    )
                                }
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onAutoFoldersChange(!autoFolders) }) {
                        Checkbox(checked = autoFolders, onCheckedChange = onAutoFoldersChange, colors = monochromeCheckboxColors())
                        Text(t("自动补建缺失网盘目录", "Auto-create missing Drive folders"), style = MaterialTheme.typography.bodySmall, color = pal.textPrimary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onAutoCpuChange(!autoCpu) }) {
                        Checkbox(checked = autoCpu, onCheckedChange = onAutoCpuChange, colors = monochromeCheckboxColors())
                        Text(t("无实例时自动开 CPU 下载并释放", "Auto-launch & release CPU runtime if needed"), style = MaterialTheme.typography.bodySmall, color = pal.textPrimary)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPrimaryButton(
                        text = t("导入并部署", "Import & Deploy"),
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
            title = t("部署进度", "Deploy Progress"),
            subtitle = "${job.pluginName} · ${t("工作流", "Workflows")} ${job.workflowsSynced} · ${t("已完成", "Done")} ${job.completedModels + job.skippedModels}/${job.totalModels}",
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
                        backgroundColor = if (job.state == "succeeded") pal.successSoft else pal.warningSoft,
                        dot = true
                    )
                }
            }
        )
        if (!job.error.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            InlineNoticeBox(job.error, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
        }
        Spacer(Modifier.height(12.dp))
        MonochromeListContainer {
            job.items.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(item.name, style = MaterialTheme.typography.labelLarge, color = pal.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(8.dp))
                        val stateColor = when (item.state) {
                            "succeeded", "skipped" -> pal.success
                            "failed" -> pal.danger
                            "downloading" -> pal.info
                            else -> pal.textMuted
                        }
                        Text(item.state, style = MaterialTheme.typography.labelSmall, color = stateColor)
                    }
                    val sub = buildString {
                        append(item.target)
                        if (!item.filename.isNullOrBlank()) append(" / ").append(item.filename)
                        if (item.bytes > 0L) {
                            append(" · ").append(HumanLabels.formatBytes(item.bytes))
                            if (item.totalBytes != null && item.totalBytes > 0L) append(" / ").append(HumanLabels.formatBytes(item.totalBytes))
                        }
                    }
                    Text(sub, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = pal.textMuted)
                    val frac = item.progressFraction
                    if (item.state == "downloading" && frac != null) {
                        Spacer(Modifier.height(2.dp))
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                            color = pal.info,
                            trackColor = pal.surfaceSelected
                        )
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
            subtitle = t("已启用插件将在 GPU 启动时自动部署", "Enabled plugins auto-deploy on GPU startup"),
            trailing = {
                GlassGhostButton(
                    text = t("刷新", "Refresh"),
                    icon = Icons.Rounded.Refresh,
                    onClick = { vm.refreshStateOnce(silent = false) }
                )
            }
        )
        Spacer(Modifier.height(12.dp))
        if (plugins.isEmpty()) {
            Text(
                t("暂未安装插件。粘贴插件仓库地址即可导入。", "No plugins installed yet. Paste a repository URL above."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            MonochromeListContainer {
                plugins.forEachIndexed { idx, p: InstalledPlugin ->
                    if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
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
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                StatusDot(color = if (p.enabled) pal.success else pal.textMuted, size = 6.dp)
                                Text(
                                    "${p.name} · v${p.version}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = pal.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = p.enabled,
                                onCheckedChange = { vm.toggleInstalledPlugin(p.id, it) },
                                colors = monochromeSwitchColors()
                            )
                        }
                        val meta = listOfNotNull(
                            "${p.customNodesCount} " + t("节点", "nodes"),
                            "${p.modelsCount} " + t("模型", "models"),
                            "${p.workflowsCount} " + t("工作流", "workflows"),
                            p.recommendedGpu?.let { t("推荐 $it", "Rec $it") },
                            if (p.unpinnedNodesCount > 0) t("${p.unpinnedNodesCount} 未锁 SHA", "${p.unpinnedNodesCount} unpinned") else null
                        ).joinToString(" · ")
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = pal.textSecondary)
                        if (p.description.isNotBlank()) {
                            Text(p.description, style = MaterialTheme.typography.bodySmall, color = pal.textMuted)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
