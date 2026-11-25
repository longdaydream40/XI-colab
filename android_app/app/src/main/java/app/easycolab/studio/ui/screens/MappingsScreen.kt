package app.easycolab.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.AutoAwesome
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.easycolab.studio.model.HumanLabels
import app.easycolab.studio.model.RequestValidators
import app.easycolab.studio.ui.theme.GlassBadge
import app.easycolab.studio.ui.theme.GlassCard
import app.easycolab.studio.ui.theme.GlassPrimaryButton
import app.easycolab.studio.ui.theme.GlassSecondaryButton
import app.easycolab.studio.ui.theme.GlassSectionHeader
import app.easycolab.studio.ui.theme.GlassTextField
import app.easycolab.studio.ui.theme.LocalGlassPalette
import app.easycolab.studio.viewmodel.ComfyUiState
import app.easycolab.studio.viewmodel.ComfyViewModel

@Composable
fun MappingsScreen(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    isWideLayout: Boolean
) {
    val scroll = rememberScrollState()
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<String?>(null) }
    var kreaRootIdInput by remember { mutableStateOf("") }
    var showCompactDriveDialog by remember { mutableStateOf(false) }

    val locked = ui.snapshot.session.phase.isActive
    val allKnownCategories = remember(ui.capabilities.modelCategories) {
        listOf("logs", "bundle", "workflows", "input", "output") + ui.capabilities.modelCategories
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = if (isWideLayout) 22.dp else 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (locked) {
            val pal = LocalGlassPalette.current
            InlineNoticeBox(
                text = "当前存在活动实例，映射配置已锁定（后端仅允许在无活动实例时修改 /v1/mappings）。",
                color = pal.warning,
                bg = pal.warningSoft,
                icon = Icons.Rounded.Lock
            )
        }

        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1.15f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    KreaPresetCard(
                        rootId = kreaRootIdInput,
                        onRootIdChange = { kreaRootIdInput = it },
                        locked = locked,
                        onPickFromBrowser = {
                            vm.setDrivePickerTarget("__krea_root__")
                        },
                        onApply = { vm.applyKrea2Preset(kreaRootIdInput) }
                    )
                    FolderMappingsListCard(
                        ui = ui,
                        vm = vm,
                        locked = locked,
                        onAddClick = { showAddCategoryDialog = true },
                        onEditCategory = { editingCategory = it },
                        onPickDriveForCategory = { cat -> vm.setDrivePickerTarget(cat) }
                    )
                    BundleAndChecksCard(ui = ui, vm = vm, locked = locked)
                }
                Column(
                    modifier = Modifier.weight(0.95f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    DriveBrowserCard(
                        ui = ui,
                        vm = vm,
                        onSelectFolder = { folderId ->
                            val target = ui.driveTargetCategory
                            when {
                                target == "__krea_root__" -> {
                                    kreaRootIdInput = folderId
                                    vm.setDrivePickerTarget(null)
                                    vm.showToast("已选中 Krea 2 根目录 ID")
                                }
                                !target.isNullOrBlank() -> {
                                    val existingRel = ui.mappingsDraft.folders[target]?.relative.orEmpty()
                                    vm.assignFolderMapping(target, folderId, existingRel)
                                    vm.showToast("已将目录绑定到 $target")
                                }
                                else -> {
                                    kreaRootIdInput = folderId
                                    vm.showToast("已填入目录 ID，可直接套用 Krea 2 模板或先点击某分类的「选目录」")
                                }
                            }
                        }
                    )
                    PreflightDetailCard(ui = ui, vm = vm)
                }
            }
        } else {
            KreaPresetCard(
                rootId = kreaRootIdInput,
                onRootIdChange = { kreaRootIdInput = it },
                locked = locked,
                onPickFromBrowser = {
                    vm.setDrivePickerTarget("__krea_root__")
                    showCompactDriveDialog = true
                },
                onApply = { vm.applyKrea2Preset(kreaRootIdInput) }
            )
            FolderMappingsListCard(
                ui = ui,
                vm = vm,
                locked = locked,
                onAddClick = { showAddCategoryDialog = true },
                onEditCategory = { editingCategory = it },
                onPickDriveForCategory = { cat ->
                    vm.setDrivePickerTarget(cat)
                    showCompactDriveDialog = true
                }
            )
            BundleAndChecksCard(ui = ui, vm = vm, locked = locked)
            PreflightDetailCard(ui = ui, vm = vm)
        }

        Spacer(Modifier.height(12.dp))
    }

    if (showAddCategoryDialog) {
        EditCategoryMappingDialog(
            availableCategories = allKnownCategories,
            initialCategory = allKnownCategories.firstOrNull { it !in ui.mappingsDraft.folders } ?: "loras",
            initialFolderId = "",
            initialRelative = "",
            lockCategory = false,
            onDismiss = { showAddCategoryDialog = false },
            onConfirm = { cat, fid, rel ->
                vm.assignFolderMapping(cat, fid, rel)
                showAddCategoryDialog = false
            }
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
            onDismiss = { editingCategory = null },
            onConfirm = { c, fid, rel ->
                vm.assignFolderMapping(c, fid, rel)
                editingCategory = null
            }
        )
    }

    if (showCompactDriveDialog && !isWideLayout) {
        val pal = LocalGlassPalette.current
        AlertDialog(
            onDismissRequest = {
                showCompactDriveDialog = false
                vm.setDrivePickerTarget(null)
            },
            containerColor = pal.glassElevatedTop,
            titleContentColor = pal.textPrimary,
            title = {
                Text(
                    text = when (val t = ui.driveTargetCategory) {
                        "__krea_root__" -> "选择 Krea 2 根目录"
                        null -> "浏览 Google Drive"
                        else -> "为「$t」选择网盘目录"
                    },
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Box(modifier = Modifier.heightIn(max = 420.dp)) {
                    DriveBrowserCard(
                        ui = ui,
                        vm = vm,
                        embeddedInDialog = true,
                        onSelectFolder = { folderId ->
                            val target = ui.driveTargetCategory
                            if (target == "__krea_root__") {
                                kreaRootIdInput = folderId
                                vm.setDrivePickerTarget(null)
                            } else if (!target.isNullOrBlank()) {
                                val existingRel = ui.mappingsDraft.folders[target]?.relative.orEmpty()
                                vm.assignFolderMapping(target, folderId, existingRel)
                            }
                            showCompactDriveDialog = false
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showCompactDriveDialog = false
                    vm.setDrivePickerTarget(null)
                }) {
                    Text("关闭", color = pal.accentPrimary)
                }
            }
        )
    }
}

@Composable
private fun KreaPresetCard(
    rootId: String,
    onRootIdChange: (String) -> Unit,
    locked: Boolean,
    onPickFromBrowser: () -> Unit,
    onApply: () -> Unit
) {
    GlassCard {
        GlassSectionHeader(
            title = "Krea 2 交付包一键模板",
            subtitle = "选择或填入网盘 XI-Krea2-ComfyUI 目录 ID，自动填齐 12 项映射、SHA-256 与必检节点/权重。",
            icon = Icons.Rounded.AutoAwesome
        )
        Spacer(Modifier.height(12.dp))
        GlassTextField(
            value = rootId,
            onValueChange = onRootIdChange,
            label = "Google Drive 根目录 ID",
            placeholder = "从右侧网盘浏览器点选，或粘贴真实 Folder ID",
            enabled = !locked
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassSecondaryButton(
                text = "从网盘浏览选取",
                icon = Icons.Rounded.FolderOpen,
                enabled = !locked,
                onClick = onPickFromBrowser
            )
            GlassPrimaryButton(
                text = "套用 Krea 2 模板",
                enabled = !locked && rootId.isNotBlank(),
                onClick = onApply,
                modifier = Modifier.weight(1f)
            )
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
    val folders = ui.mappingsDraft.folders

    GlassCard(elevated = true) {
        GlassSectionHeader(
            title = "目录分类映射 (${folders.size})",
            subtitle = "logs 必填且可写；input/output/workflows 须可写；LoRA 用 loras，扩散模型用 diffusion_models。",
            icon = Icons.Rounded.Folder,
            trailing = {
                GlassSecondaryButton(
                    text = "新增分类",
                    icon = Icons.Rounded.Add,
                    enabled = !locked,
                    onClick = onAddClick
                )
            }
        )

        Spacer(Modifier.height(12.dp))

        if (folders.isEmpty()) {
            Text(
                text = "暂未配置目录映射。请点击「新增分类」或使用上方 Krea 2 一键模板。",
                style = MaterialTheme.typography.bodyMedium,
                color = pal.textSecondary
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                folders.toSortedMap().forEach { (kind, binding) ->
                    val resolved = ui.preflight?.folders?.get(kind)
                    val err = ui.preflight?.errors?.get(kind)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.72f))
                            .border(
                                1.dp,
                                when {
                                    err != null -> pal.danger.copy(alpha = 0.55f)
                                    resolved != null -> pal.success.copy(alpha = 0.4f)
                                    else -> pal.glassBorderTop.copy(alpha = 0.65f)
                                },
                                RoundedCornerShape(pal.controlRadius)
                            )
                            .clickable(enabled = !locked) { onEditCategory(kind) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = HumanLabels.categoryLabel(kind),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = pal.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (kind in RequestValidators.WRITABLE_CATEGORIES) {
                                    GlassBadge("需可写", pal.info, pal.infoSoft)
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = buildString {
                                    append("ID: ").append(binding.folderId)
                                    if (binding.relative.isNotBlank()) {
                                        append("  /  ").append(binding.relative)
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (err != null) {
                                Text(err, style = MaterialTheme.typography.bodySmall, color = pal.danger)
                            } else if (resolved != null) {
                                Text(
                                    "已核验：${resolved.name} (${if (resolved.writable) "可写" else "只读"})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = pal.success
                                )
                            }
                        }
                        if (!locked) {
                            IconButton(onClick = { onPickDriveForCategory(kind) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = "选网盘目录", tint = pal.accentPrimary, modifier = Modifier.size(19.dp))
                            }
                            IconButton(onClick = { vm.removeFolderMapping(kind) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Delete, contentDescription = "移除分类", tint = pal.danger, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (ui.mappingsDirty) {
                GlassSecondaryButton(
                    text = "还原",
                    enabled = !locked && !ui.isSavingMappings,
                    onClick = { vm.resetMappingsDraft() }
                )
            }
            GlassPrimaryButton(
                text = if (ui.isSavingMappings) "保存中…" else if (ui.mappingsDirty) "保存映射 *" else "保存映射",
                icon = Icons.Rounded.Save,
                enabled = !locked && !ui.isSavingMappings && folders.isNotEmpty(),
                onClick = { vm.saveMappings() },
                modifier = Modifier.weight(1f)
            )
            GlassSecondaryButton(
                text = if (ui.isPreflighting) "预检中…" else "执行预检",
                icon = Icons.Rounded.Tune,
                enabled = !ui.isPreflighting && !ui.mappingsDirty && ui.hasSavedToken,
                onClick = { vm.runPreflight() }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BundleAndChecksCard(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    locked: Boolean
) {
    val pal = LocalGlassPalette.current
    val draft = ui.mappingsDraft
    var nodesText by remember(draft.requiredNodes) { mutableStateOf(draft.requiredNodes.joinToString(", ")) }
    var reqModelCat by remember { mutableStateOf("loras") }
    var reqModelFiles by remember(draft.requiredModels, reqModelCat) {
        mutableStateOf(draft.requiredModels[reqModelCat].orEmpty().joinToString("\n"))
    }

    GlassCard {
        GlassSectionHeader(
            title = "交付包校验与开机核对清单",
            subtitle = "配置 bundle 时需填写两份 SHA-256；可指定必需节点与模型文件名让预检逐项核对。",
            icon = Icons.Rounded.Tune
        )
        Spacer(Modifier.height(12.dp))
        GlassTextField(
            value = draft.bundleSha256.orEmpty(),
            onValueChange = { vm.updateBundleDigests(it, draft.requirementsSha256.orEmpty()) },
            label = "bundle_sha256 (ComfyUI-Colab.tar.gz)",
            placeholder = "64 位十六进制 SHA-256（可选，配 bundle 时必填）",
            enabled = !locked
        )
        Spacer(Modifier.height(10.dp))
        GlassTextField(
            value = draft.requirementsSha256.orEmpty(),
            onValueChange = { vm.updateBundleDigests(draft.bundleSha256.orEmpty(), it) },
            label = "requirements_sha256 (colab-requirements.txt)",
            placeholder = "64 位十六进制 SHA-256（可选，配 bundle 时必填）",
            enabled = !locked
        )
        Spacer(Modifier.height(12.dp))
        GlassTextField(
            value = nodesText,
            onValueChange = { raw ->
                nodesText = raw
                vm.updateRequiredNodes(raw.split(",", "，", "\n").map { it.trim() }.filter { it.isNotEmpty() })
            },
            label = "required_nodes（逗号分隔）",
            placeholder = "如：LoraLoaderModelOnly, UNETLoader, VAELoader",
            singleLine = false,
            minLines = 2,
            maxLines = 3,
            enabled = !locked
        )

        Spacer(Modifier.height(12.dp))
        Text("required_models 按分类配置（每行一个文件名）", style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
        Spacer(Modifier.height(6.dp))
        val modelCats = remember(draft.folders.keys, ui.capabilities.modelCategories) {
            (draft.folders.keys.filter { it in ui.capabilities.modelCategories } + listOf("loras", "diffusion_models", "text_encoders", "vae", "upscale_models", "ultralytics", "ultralytics_bbox"))
                .distinct()
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            modelCats.forEach { cat ->
                val count = draft.requiredModels[cat]?.size ?: 0
                val selected = cat == reqModelCat
                val shape = RoundedCornerShape(pal.pillRadius)
                Text(
                    text = if (count > 0) "$cat ($count)" else cat,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) pal.onAccentPrimary else pal.textSecondary,
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) pal.accentPrimary else pal.glassInputBg)
                        .clickable { reqModelCat = cat }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        GlassTextField(
            value = reqModelFiles,
            onValueChange = { raw ->
                reqModelFiles = raw
                vm.updateRequiredModels(reqModelCat, raw.lines().map { it.trim() }.filter { it.isNotEmpty() })
            },
            label = "分类「$reqModelCat」必检模型文件",
            placeholder = "每行一个文件名，例如 my-character.safetensors",
            singleLine = false,
            minLines = 2,
            maxLines = 5,
            enabled = !locked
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
                title = "Google Drive 目录浏览器",
                subtitle = when (val t = ui.driveTargetCategory) {
                    "__krea_root__" -> "正在为「Krea 2 根目录」选择文件夹"
                    null -> "支持「我的云端硬盘」与账号可直访文件夹（不承诺共享云端硬盘/快捷方式）"
                    else -> "正在为分类「$t」选择目标文件夹"
                },
                icon = Icons.Rounded.FolderOpen,
                trailing = {
                    GlassSecondaryButton(
                        text = "刷新",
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

        // Breadcrumbs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ui.driveStack.forEachIndexed { idx, crumb ->
                if (idx > 0) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = pal.textMuted, modifier = Modifier.size(16.dp))
                }
                Text(
                    text = crumb.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (idx == ui.driveStack.lastIndex) pal.accentPrimary else pal.textSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { vm.navigateDriveBreadcrumb(idx) }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }

        val currentFolder = ui.driveStack.lastOrNull()
        if (currentFolder != null && currentFolder.id != "root") {
            Spacer(Modifier.height(6.dp))
            GlassPrimaryButton(
                text = "选用当前目录「${currentFolder.name}」",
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
                CircularProgressIndicator(color = pal.accentPrimary, modifier = Modifier.size(28.dp))
            }
        } else if (ui.driveItems.isEmpty()) {
            Text(
                text = if (ui.snapshot.google.drive == null) "请先在「连接与日志」完成 Google Drive 授权后再浏览目录。" else "此目录下没有子文件夹，或点击「刷新」加载。",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textMuted
            )
        } else {
            Column(
                modifier = if (embeddedInDialog) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ui.driveItems.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(pal.controlRadius))
                            .background(pal.glassInputBg.copy(alpha = 0.72f))
                            .border(1.dp, pal.glassBorderTop.copy(alpha = 0.6f), RoundedCornerShape(pal.controlRadius))
                            .clickable { vm.browseDriveFolder(item.id, folderName = item.name) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = pal.accentPrimary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = if (item.writable) "可写 · ${item.id.take(12)}…" else "只读 · ${item.id.take(12)}…",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (item.writable) pal.success else pal.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        TextButton(onClick = { onSelectFolder(item.id) }) {
                            Text("选用", color = pal.accentPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (ui.driveNextPage != null) {
                    GlassSecondaryButton(
                        text = if (ui.isLoadingDrive) "加载中…" else "加载下一页目录",
                        enabled = !ui.isLoadingDrive,
                        onClick = { vm.loadMoreDriveFolders() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (embeddedInDialog) {
        Column { content() }
    } else {
        GlassCard { content() }
    }
}

@Composable
private fun PreflightDetailCard(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val preflight = ui.preflight

    GlassCard {
        GlassSectionHeader(
            title = "预检核验报告",
            subtitle = "校验真实文件夹 ID、读写权限、交付包 SHA-256 与必需模型文件",
            icon = Icons.Rounded.CheckCircle
        )
        Spacer(Modifier.height(12.dp))
        if (preflight == null) {
            Text("保存映射后点击「执行预检」，核验通过即可获得 10 分钟有效的开机预检编号。", style = MaterialTheme.typography.bodyMedium, color = pal.textSecondary)
        } else {
            val remaining = ui.preflightRemainingSec
            if (preflight.ok) {
                InlineNoticeBox(
                    text = if (remaining > 0L) "全部核验通过 · 预检号 ${preflight.id?.take(8)}… · 剩余 ${HumanLabels.formatDurationSeconds(remaining.toInt())}"
                    else "预检已过期，请重新点击「执行预检」",
                    color = if (remaining > 0L) pal.success else pal.warning,
                    bg = if (remaining > 0L) pal.successSoft else pal.warningSoft,
                    icon = if (remaining > 0L) Icons.Rounded.CheckCircle else Icons.Rounded.Warning
                )
            } else {
                InlineNoticeBox(
                    text = "存在 ${preflight.errors.size} 项未通过，当前无法开机（id 为 null）。",
                    color = pal.danger,
                    bg = pal.dangerSoft,
                    icon = Icons.Rounded.Error
                )
            }
            if (preflight.errors.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    preflight.errors.forEach { (k, msg) ->
                        Text("• [$k] $msg", style = MaterialTheme.typography.bodySmall, color = pal.danger)
                    }
                }
            }
            if (preflight.folders.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = pal.glassBorderTop.copy(alpha = 0.5f))
                Spacer(Modifier.height(8.dp))
                preflight.folders.forEach { (k, f) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("$k -> ${f.name}", style = MaterialTheme.typography.bodySmall, color = pal.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (f.writable) "可写" else "只读", style = MaterialTheme.typography.labelMedium, color = if (f.writable) pal.success else pal.textMuted)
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
        containerColor = pal.glassElevatedTop,
        titleContentColor = pal.textPrimary,
        title = { Text(if (lockCategory) "编辑映射：$category" else "新增目录映射", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!lockCategory) {
                    Box {
                        GlassSecondaryButton(
                            text = "分类：$category",
                            onClick = { catMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        )
                        DropdownMenu(
                            expanded = catMenuExpanded,
                            onDismissRequest = { catMenuExpanded = false }
                        ) {
                            availableCategories.forEach { opt ->
                                DropdownMenuItem(
                                    text = { Text(HumanLabels.categoryLabel(opt)) },
                                    onClick = {
                                        category = opt
                                        catMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                GlassTextField(
                    value = folderId,
                    onValueChange = { folderId = it },
                    label = "folder_id（Google Drive 文件夹 ID）",
                    placeholder = "8–160 位字母、数字、_ 或 -"
                )
                GlassTextField(
                    value = relative,
                    onValueChange = { relative = it },
                    label = "relative 相对子路径（选中最终目录时可留空）",
                    placeholder = "例如 models/loras（禁止绝对路径和 ..）"
                )
            }
        },
        confirmButton = {
            GlassPrimaryButton(
                text = "确定",
                enabled = folderId.trim().isNotEmpty(),
                onClick = { onConfirm(category, folderId.trim(), relative.trim()) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = pal.textSecondary)
            }
        }
    )
}
