package app.xicolab.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xicolab.studio.R
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.RequestValidators
import app.xicolab.studio.ui.i18n.t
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
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel

@Composable
fun MappingsScreen(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
    val scroll = rememberScrollState()
    val en = ui.language.isEn
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<String?>(null) }
    var presetRootIdInput by remember { mutableStateOf("") }
    var showCompactDriveDialog by remember { mutableStateOf(false) }

    val locked = ui.snapshot.hasAnyActiveSession
    val allKnownCategories = remember(ui.capabilities.modelCategories) {
        listOf("logs", "bundle", "workflows", "input", "output") + ui.capabilities.modelCategories
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = if (isWideLayout) 24.dp else 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (locked) {
            val pal = LocalGlassPalette.current
            InlineNoticeBox(
                t("有运行中的实例，目录配置暂时锁定。停止全部实例后即可修改。", "Folder mappings are locked while an instance is active."),
                pal.warning, pal.warningSoft, Icons.Rounded.Lock
            )
        }

        if (isWideLayout) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    StandardPresetCard(presetRootIdInput, { presetRootIdInput = it }, locked, { vm.setDrivePickerTarget("__preset_root__") }, { vm.applyStandardPreset(presetRootIdInput) })
                    FolderMappingsListCard(ui, vm, locked, { showAddCategoryDialog = true }, { editingCategory = it }, { vm.setDrivePickerTarget(it) })
                    BundleAndChecksCard(ui, vm, locked)
                }
                Column(modifier = Modifier.weight(0.95f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    DriveBrowserCard(ui, vm) { folderId ->
                        val target = ui.driveTargetCategory
                        when {
                            target == "__preset_root__" -> { presetRootIdInput = folderId; vm.setDrivePickerTarget(null); vm.showToast(if (en) "Root folder selected." else "已选中根目录") }
                            !target.isNullOrBlank() -> { vm.assignFolderMapping(target, folderId, ""); vm.showToast(if (en) "Mapped to $target" else "已绑定到 $target") }
                            else -> { presetRootIdInput = folderId; vm.showToast(if (en) "Folder selected." else "已选中文件夹") }
                        }
                    }
                    PreflightDetailCard(ui, en)
                }
            }
        } else {
            StandardPresetCard(presetRootIdInput, { presetRootIdInput = it }, locked, { vm.setDrivePickerTarget("__preset_root__"); showCompactDriveDialog = true }, { vm.applyStandardPreset(presetRootIdInput) })
            FolderMappingsListCard(ui, vm, locked, { showAddCategoryDialog = true }, { editingCategory = it }, { vm.setDrivePickerTarget(it); showCompactDriveDialog = true })
            BundleAndChecksCard(ui, vm, locked)
            PreflightDetailCard(ui, en)
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showAddCategoryDialog) {
        EditCategoryMappingDialog(
            availableCategories = allKnownCategories,
            initialCategory = allKnownCategories.firstOrNull { it !in ui.mappingsDraft.folders } ?: "loras",
            initialFolderId = "",
            initialRelative = "",
            lockCategory = false,
            en = en,
            onDismiss = { showAddCategoryDialog = false },
            onConfirm = { cat, fid, rel -> vm.assignFolderMapping(cat, fid, rel); showAddCategoryDialog = false }
        )
    }

    editingCategory?.let { cat ->
        val existing = ui.mappingsDraft.folders[cat]
        EditCategoryMappingDialog(
            availableCategories = allKnownCategories,
            initialCategory = cat,
            initialFolderId = existing?.folderId.orEmpty(),
            initialRelative = existing?.relative.orEmpty(),
            lockCategory = true,
            en = en,
            onDismiss = { editingCategory = null },
            onConfirm = { c, fid, rel -> vm.assignFolderMapping(c, fid, rel); editingCategory = null }
        )
    }

    if (showCompactDriveDialog && !isWideLayout) {
        val pal = LocalGlassPalette.current
        AlertDialog(
            onDismissRequest = { showCompactDriveDialog = false; vm.setDrivePickerTarget(null) },
            containerColor = pal.glassSurfaceTop,
            titleContentColor = pal.textPrimary,
            title = {
                Text(
                    t("选择 Google Drive 文件夹", "Pick Drive Folder"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Box(modifier = Modifier.heightIn(max = 420.dp)) {
                    DriveBrowserCard(ui, vm, embeddedInDialog = true) { folderId ->
                        val target = ui.driveTargetCategory
                        if (target == "__preset_root__") { presetRootIdInput = folderId; vm.setDrivePickerTarget(null) }
                        else if (!target.isNullOrBlank()) vm.assignFolderMapping(target, folderId, "")
                        showCompactDriveDialog = false
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCompactDriveDialog = false; vm.setDrivePickerTarget(null) }) {
                    Text(t("关闭", "Close"), color = pal.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun StandardPresetCard(
    rootId: String,
    onRootIdChange: (String) -> Unit,
    locked: Boolean,
    onPickFromBrowser: () -> Unit,
    onApply: () -> Unit
) {
    val pal = LocalGlassPalette.current
    GlassCard {
        GlassSectionHeader(
            title = t("快捷目录模板", "Quick Folder Preset"),
            subtitle = t("选择网盘根目录，一键映射标准目录", "Pick a Drive root folder to map standard folders"),
            trailing = if (pal.isTecho) {
                { TechoSticker(drawableRes = R.drawable.techo_wind_chime, width = 34.dp) }
            } else null
        )
        Spacer(Modifier.height(12.dp))
        GlassTextField(value = rootId, onValueChange = onRootIdChange, label = t("根目录 ID", "Root Folder ID"), enabled = !locked)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassSecondaryButton(text = t("浏览网盘", "Browse Drive"), icon = Icons.Rounded.FolderOpen, enabled = !locked, onClick = onPickFromBrowser)
            GlassPrimaryButton(text = t("套用模板", "Apply Preset"), enabled = !locked && rootId.isNotBlank(), onClick = onApply, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun FolderMappingsListCard(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    locked: Boolean,
    onAddClick: () -> Unit,
    onEditCategory: (String) -> Unit,
    onPickDriveForCategory: (String) -> Unit
) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    val folders = ui.mappingsDraft.folders

    GlassCard {
        GlassSectionHeader(
            title = t("云盘目录映射 (${folders.size})", "Folder Mappings (${folders.size})"),
            subtitle = t("模型、工作流与输出目录", "Models, workflows, and output folders"),
            trailing = { GlassSecondaryButton(text = t("新增", "Add"), icon = Icons.Rounded.Add, enabled = !locked, onClick = onAddClick) }
        )
        Spacer(Modifier.height(12.dp))
        if (folders.isEmpty()) {
            Text(
                t("暂未配置目录，可套用模板或手动新增。", "No folders mapped yet. Apply a preset or add one."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            MonochromeListContainer {
                folders.toSortedMap().entries.forEachIndexed { idx, (kind, binding) ->
                    if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                    val resolved = ui.preflight?.folders?.get(kind)
                    val err = ui.preflight?.errors?.get(kind)
                    val isWritable = kind in RequestValidators.WRITABLE_CATEGORIES
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !locked) { onEditCategory(kind) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (err != null || resolved != null) {
                                    StatusDot(color = if (err != null) pal.danger else pal.success, size = 6.dp)
                                }
                                Text(
                                    text = HumanLabels.categoryLabel(kind, en),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = pal.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isWritable) "rw" else "ro",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = if (isWritable) pal.textSecondary else pal.textMuted
                                )
                            }
                            Text(
                                text = binding.folderId + if (binding.relative.isNotBlank()) " / ${binding.relative}" else "",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                color = pal.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (err != null) {
                                Text(HumanLabels.friendlyError(null, err, en), style = MaterialTheme.typography.labelSmall, color = pal.warning)
                            } else if (resolved != null) {
                                Text(
                                    "${resolved.name} · ${if (resolved.writable) t("可写", "Writable") else t("只读", "Read-only")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pal.success
                                )
                            }
                        }
                        if (!locked) {
                            IconButton(onClick = { onPickDriveForCategory(kind) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = pal.textSecondary, modifier = Modifier.size(17.dp))
                            }
                            IconButton(onClick = { vm.removeFolderMapping(kind) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Delete, contentDescription = null, tint = pal.danger, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.mappingsDirty) {
                GlassSecondaryButton(text = t("还原", "Reset"), enabled = !locked && !ui.isSavingMappings, onClick = { vm.resetMappingsDraft() })
            }
            GlassPrimaryButton(
                text = if (ui.isSavingMappings) t("保存中…", "Saving...") else if (ui.mappingsDirty) t("保存配置 *", "Save *") else t("保存配置", "Save Mappings"),
                icon = Icons.Rounded.Save,
                enabled = !locked && !ui.isSavingMappings && folders.isNotEmpty(),
                onClick = { vm.saveMappings() },
                modifier = Modifier.weight(1f)
            )
            GlassSecondaryButton(
                text = if (ui.isPreflighting) "…" else t("检查", "Check"),
                icon = Icons.Rounded.Tune,
                enabled = !ui.isPreflighting && !ui.mappingsDirty && ui.hasSavedToken,
                onClick = { vm.runPreflight() }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BundleAndChecksCard(ui: ComfyUiState, vm: ComfyViewModel, locked: Boolean) {
    val pal = LocalGlassPalette.current
    val draft = ui.mappingsDraft
    var nodesText by remember(draft.requiredNodes) { mutableStateOf(draft.requiredNodes.joinToString(", ")) }
    var reqModelCat by remember { mutableStateOf("loras") }
    var reqModelFiles by remember(draft.requiredModels, reqModelCat) { mutableStateOf(draft.requiredModels[reqModelCat].orEmpty().joinToString("\n")) }

    GlassCard {
        GlassSectionHeader(title = t("镜像包与预热清单（可选）", "Bundle & Preload (Optional)"))
        Spacer(Modifier.height(12.dp))
        GlassTextField(draft.bundleSha256.orEmpty(), { vm.updateBundleDigests(it, draft.requirementsSha256.orEmpty()) }, t("镜像包 SHA-256（可选）", "Bundle SHA-256 (optional)"), enabled = !locked)
        Spacer(Modifier.height(10.dp))
        GlassTextField(draft.requirementsSha256.orEmpty(), { vm.updateBundleDigests(draft.bundleSha256.orEmpty(), it) }, t("依赖清单 SHA-256（可选）", "Requirements SHA-256 (optional)"), enabled = !locked)
        Spacer(Modifier.height(12.dp))
        GlassTextField(
            value = nodesText,
            onValueChange = { raw -> nodesText = raw; vm.updateRequiredNodes(raw.split(",", "，", "\n").map { it.trim() }.filter { it.isNotEmpty() }) },
            label = t("必检节点（逗号分隔）", "Required Nodes (comma-separated)"),
            singleLine = false, minLines = 2, maxLines = 3, enabled = !locked
        )
        Spacer(Modifier.height(12.dp))
        Text(t("启动预热模型（按分类）", "Preload Models by Category"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
        Spacer(Modifier.height(6.dp))
        val modelCats = remember(draft.folders.keys, ui.capabilities.modelCategories) {
            (draft.folders.keys.filter { it in ui.capabilities.modelCategories } + listOf("loras", "diffusion_models", "text_encoders", "vae", "upscale_models")).distinct()
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            modelCats.forEach { cat ->
                val count = draft.requiredModels[cat]?.size ?: 0
                val selected = cat == reqModelCat
                val chipShape = RoundedCornerShape(4.dp)
                Text(
                    text = if (count > 0) "$cat ($count)" else cat,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = if (selected) pal.textPrimary else pal.textSecondary,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier
                        .clip(chipShape)
                        .background(if (selected) pal.surfaceSelected else pal.surfaceSubtle)
                        .then(if (selected) Modifier.border(1.dp, pal.borderStrong, chipShape) else Modifier)
                        .clickable { reqModelCat = cat }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        GlassTextField(
            value = reqModelFiles,
            onValueChange = { raw -> reqModelFiles = raw; vm.updateRequiredModels(reqModelCat, raw.lines().map { it.trim() }.filter { it.isNotEmpty() }) },
            label = t("分类「$reqModelCat」预热文件名（每行一条）", "Preload files for '$reqModelCat' (one per line)"),
            singleLine = false, minLines = 2, maxLines = 5, enabled = !locked
        )
    }
}

@Composable
private fun DriveBrowserCard(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    embeddedInDialog: Boolean = false,
    onSelectFolder: (String) -> Unit
) {
    val pal = LocalGlassPalette.current
    val content: @Composable () -> Unit = {
        if (!embeddedInDialog) {
            GlassSectionHeader(
                title = t("Google Drive 浏览器", "Google Drive Browser"),
                subtitle = t("浏览并点选需要绑定的文件夹", "Browse and pick folders to map"),
                trailing = {
                    GlassGhostButton(
                        text = t("刷新", "Refresh"),
                        icon = Icons.Rounded.Refresh,
                        onClick = {
                            val current = ui.driveStack.lastOrNull()?.id ?: "root"
                            vm.browseDriveFolder(current, resetStack = current == "root")
                        }
                    )
                }
            )
            Spacer(Modifier.height(10.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ui.driveStack.forEachIndexed { idx, crumb ->
                if (idx > 0) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = pal.textMuted, modifier = Modifier.size(15.dp))
                }
                val isLast = idx == ui.driveStack.lastIndex
                Text(
                    crumb.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isLast) pal.textPrimary else pal.textMuted,
                    fontWeight = if (isLast) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { vm.navigateDriveBreadcrumb(idx) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
        val currentFolder = ui.driveStack.lastOrNull()
        if (currentFolder != null && currentFolder.id != "root") {
            Spacer(Modifier.height(6.dp))
            GlassPrimaryButton(
                text = t("选用当前目录「${currentFolder.name}」", "Select '${currentFolder.name}'"),
                onClick = { onSelectFolder(currentFolder.id) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(10.dp))
        if (ui.driveError != null) {
            InlineNoticeBox(ui.driveError, pal.danger, pal.dangerSoft, Icons.Rounded.Error)
            Spacer(Modifier.height(8.dp))
        }
        if (ui.isLoadingDrive && ui.driveItems.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = pal.textPrimary, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
            }
        } else if (ui.driveItems.isEmpty()) {
            Text(
                if (ui.snapshot.google.drive == null) t("请先在设置页完成 Google Drive 授权。", "Authorize Google Drive in Settings first.")
                else t("此目录下没有子文件夹。", "No subfolders here."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            Column(
                modifier = if (embeddedInDialog) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MonochromeListContainer {
                    ui.driveItems.forEachIndexed { idx, item ->
                        if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { vm.browseDriveFolder(item.id, folderName = item.name) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, tint = pal.textSecondary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = if (item.writable) "rw" else "ro",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = if (item.writable) pal.textSecondary else pal.textMuted
                                )
                            }
                            TextButton(onClick = { onSelectFolder(item.id) }) {
                                Text(t("选择", "Select"), style = MaterialTheme.typography.labelMedium, color = pal.textPrimary)
                            }
                        }
                    }
                }
                if (ui.driveNextPage != null) {
                    GlassSecondaryButton(
                        text = if (ui.isLoadingDrive) "…" else t("加载更多", "Load More"),
                        enabled = !ui.isLoadingDrive,
                        onClick = { vm.loadMoreDriveFolders() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
    if (embeddedInDialog) Column { content() } else GlassCard { content() }
}

@Composable
private fun PreflightDetailCard(ui: ComfyUiState, en: Boolean) {
    val pal = LocalGlassPalette.current
    val preflight = ui.preflight
    GlassCard {
        GlassSectionHeader(title = t("目录检查结果", "Check Result"))
        Spacer(Modifier.height(12.dp))
        if (preflight == null) {
            Text(
                t("点击「检查」验证目录权限。", "Tap Check to verify Drive folders and permissions."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            val remaining = ui.preflightRemainingSec
            if (preflight.ok) {
                InlineNoticeBox(
                    if (remaining > 0L) t("目录检查通过 · 剩余 ${HumanLabels.formatDurationSeconds(remaining.toInt())}", "All checks passed · valid ${HumanLabels.formatDurationSeconds(remaining.toInt())}")
                    else t("上次检查已过期，可直接启动或重新检查。", "Previous check expired."),
                    if (remaining > 0L) pal.success else pal.warning,
                    if (remaining > 0L) pal.successSoft else pal.warningSoft,
                    if (remaining > 0L) Icons.Rounded.CheckCircle else Icons.Rounded.Warning
                )
            } else {
                InlineNoticeBox(t("发现 ${preflight.errors.size} 处问题", "Found ${preflight.errors.size} issue(s)"), pal.danger, pal.dangerSoft, Icons.Rounded.Error)
            }
            if (preflight.errors.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    preflight.errors.forEach { (k, msg) ->
                        Text("· [$k] ${HumanLabels.friendlyError(null, msg, en)}", style = MaterialTheme.typography.bodySmall, color = pal.warning)
                    }
                }
            }
            if (preflight.folders.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                MonochromeListContainer {
                    preflight.folders.entries.forEachIndexed { idx, (k, f) ->
                        if (idx > 0) HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(k, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = pal.textSecondary)
                                Text(f.name, style = MaterialTheme.typography.bodySmall, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                text = if (f.writable) "rw" else "ro",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (f.writable) pal.success else pal.textMuted
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditCategoryMappingDialog(
    availableCategories: List<String>,
    initialCategory: String,
    initialFolderId: String,
    initialRelative: String,
    lockCategory: Boolean,
    en: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String) -> Unit
) {
    val pal = LocalGlassPalette.current
    var category by remember { mutableStateOf(initialCategory) }
    var folderId by remember { mutableStateOf(initialFolderId) }
    var relative by remember { mutableStateOf(initialRelative) }
    var catMenuExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.glassSurfaceTop,
        titleContentColor = pal.textPrimary,
        title = {
            Text(
                if (lockCategory) t("编辑：$category", "Edit: $category") else t("新增目录映射", "Add Folder Mapping"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!lockCategory) {
                    Box {
                        GlassSecondaryButton(text = t("分类：", "Category: ") + category, onClick = { catMenuExpanded = true }, modifier = Modifier.fillMaxWidth())
                        DropdownMenu(expanded = catMenuExpanded, onDismissRequest = { catMenuExpanded = false }) {
                            availableCategories.forEach { opt ->
                                DropdownMenuItem(text = { Text(HumanLabels.categoryLabel(opt, en)) }, onClick = { category = opt; catMenuExpanded = false })
                            }
                        }
                    }
                }
                GlassTextField(folderId, { folderId = it }, t("文件夹 ID", "Folder ID"))
                GlassTextField(relative, { relative = it }, t("子目录路径（可选）", "Subfolder Path (optional)"))
            }
        },
        confirmButton = { GlassPrimaryButton(text = t("确定", "OK"), enabled = folderId.trim().isNotEmpty(), onClick = { onConfirm(category, folderId.trim(), relative.trim()) }) },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("取消", "Cancel"), color = pal.textSecondary) } }
    )
}
