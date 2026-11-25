package app.easycolab.studio

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.easycolab.studio.model.SessionPhase
import app.easycolab.studio.security.AppThemeMode
import app.easycolab.studio.ui.screens.DashboardScreen
import app.easycolab.studio.ui.screens.DownloadsScreen
import app.easycolab.studio.ui.screens.MappingsScreen
import app.easycolab.studio.ui.screens.SettingsAndLogsScreen
import app.easycolab.studio.ui.screens.WorkbenchScreen
import app.easycolab.studio.ui.theme.AmbientGlassBackdrop
import app.easycolab.studio.ui.theme.EasyColabGlassTheme
import app.easycolab.studio.ui.theme.GlassBadge
import app.easycolab.studio.ui.theme.LocalGlassPalette
import app.easycolab.studio.ui.theme.ThemeSwitcherPill
import app.easycolab.studio.viewmodel.AppDestination
import app.easycolab.studio.viewmodel.ComfyUiState
import app.easycolab.studio.viewmodel.ComfyViewModel
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: ComfyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val ui by viewModel.ui.collectAsState()
            val isDark = ui.themeMode == AppThemeMode.OBSIDIAN_LUXE

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
            }

            EasyColabGlassTheme(mode = ui.themeMode) {
                EasyColabAppShell(ui = ui, vm = viewModel)
            }
        }
    }
}

@Composable
private fun EasyColabAppShell(ui: ComfyUiState, vm: ComfyViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AmbientGlassBackdrop {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            val isExpandedTablet = maxWidth >= 900.dp
            val isMediumRail = maxWidth >= 600.dp && maxWidth < 900.dp
            val isWideContent = maxWidth >= 820.dp
            val hideChrome = ui.destination == AppDestination.WORKBENCH && ui.workbenchFullscreen

            if (isExpandedTablet || isMediumRail) {
                // Tablet Landscape (Expanded Sidebar) or Tablet Portrait / Foldable (Compact Rail)
                Row(modifier = Modifier.fillMaxSize()) {
                    if (!hideChrome) {
                        GlassNavigationSidebar(
                            ui = ui,
                            vm = vm,
                            expanded = isExpandedTablet
                        )
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (!hideChrome) {
                            DesktopLikeTopStatusBar(ui = ui, vm = vm, showCompactTheme = isMediumRail)
                        }
                        if (ui.isDisconnected) {
                            OfflineRecoveryStrip(ui = ui, onRetry = { vm.refreshStateOnce(silent = false) })
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            DestinationHost(ui = ui, vm = vm, isWideLayout = isWideContent)
                        }
                    }
                }
            } else {
                // Compact Phone Portrait Layout
                Column(modifier = Modifier.fillMaxSize()) {
                    if (!hideChrome) {
                        CompactTopHeader(ui = ui, vm = vm)
                    }
                    if (ui.isDisconnected) {
                        OfflineRecoveryStrip(ui = ui, onRetry = { vm.refreshStateOnce(silent = false) })
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        DestinationHost(ui = ui, vm = vm, isWideLayout = false)
                    }
                    if (!hideChrome) {
                        FloatingGlassBottomBar(
                            current = ui.destination,
                            workbenchReady = ui.snapshot.session.workbenchAvailable,
                            onSelect = { vm.selectDestination(it) }
                        )
                    }
                }
            }

            // Floating Glass Toast Overlay
            AnimatedVisibility(
                visible = ui.toastMessage != null,
                enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp, start = 20.dp, end = 20.dp)
            ) {
                val pal = LocalGlassPalette.current
                val accent = if (ui.toastIsError) pal.danger else pal.accentPrimary
                Surface(
                    shape = CircleShape,
                    color = pal.glassElevatedTop,
                    shadowElevation = 12.dp,
                    border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                    modifier = Modifier.clickable { vm.dismissToast() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                        Text(
                            text = ui.toastMessage.orEmpty(),
                            style = MaterialTheme.typography.labelLarge,
                            color = pal.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DestinationHost(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    isWideLayout: Boolean
) {
    when (ui.destination) {
        AppDestination.DASHBOARD -> DashboardScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.WORKBENCH -> WorkbenchScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.MAPPINGS -> MappingsScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.DOWNLOADS -> DownloadsScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.SETTINGS -> SettingsAndLogsScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
    }
}

@Composable
private fun GlassNavigationSidebar(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    expanded: Boolean
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(pal.cardRadius)
    Column(
        modifier = Modifier
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp)
            .width(if (expanded) 232.dp else 82.dp)
            .fillMaxHeight()
            .shadow(12.dp, shape, ambientColor = pal.glassShadow, spotColor = pal.glassShadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(pal.glassElevatedTop, pal.glassRailBg)))
            .border(1.dp, Brush.linearGradient(listOf(pal.glassBorderTop, pal.glassBorderBottom)), shape)
            .padding(vertical = 16.dp, horizontal = if (expanded) 14.dp else 10.dp),
        horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally
    ) {
        // Brand Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = if (expanded) 4.dp else 0.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(pal.accentPrimary),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Brush, contentDescription = null, tint = pal.onAccentPrimary, modifier = Modifier.size(21.dp))
            }
            if (expanded) {
                Column {
                    Text("EasyColab", style = MaterialTheme.typography.titleMedium, color = pal.textPrimary, fontWeight = FontWeight.Bold)
                    Text("ComfyUI 控制台", style = MaterialTheme.typography.bodySmall, color = pal.textMuted, fontSize = 11.5.sp)
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        // Navigation Items
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AppDestination.entries.forEach { dest ->
                val selected = ui.destination == dest
                val itemShape = RoundedCornerShape(pal.controlRadius)
                val bg = if (selected) pal.accentSoftBg else androidx.compose.ui.graphics.Color.Transparent
                val fg = if (selected) pal.accentPrimary else pal.textSecondary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(itemShape)
                        .background(bg)
                        .border(
                            width = if (selected) 1.dp else 0.dp,
                            color = if (selected) pal.accentPrimary.copy(alpha = 0.35f) else androidx.compose.ui.graphics.Color.Transparent,
                            shape = itemShape
                        )
                        .clickable { vm.selectDestination(dest) }
                        .padding(horizontal = if (expanded) 12.dp else 0.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center
                ) {
                    Icon(destinationIcon(dest), contentDescription = dest.titleZh, tint = fg, modifier = Modifier.size(21.dp))
                    if (expanded) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = dest.titleZh,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) pal.textPrimary else pal.textSecondary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (dest == AppDestination.WORKBENCH && ui.snapshot.session.workbenchAvailable) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(pal.success))
                        }
                    }
                }
            }
        }

        // Expanded Sidebar Footer: CU mini-summary + Theme Switcher
        if (expanded) {
            val bal = ui.snapshot.usage.balance
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(pal.controlRadius))
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "账号余额：${bal?.let { String.format(Locale.US, "%.2f CU", it) } ?: "—"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = pal.textPrimary
                )
                Text(
                    text = "控制往返：${ui.controlRttMs?.let { "${it} ms" } ?: "未测"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textMuted,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(10.dp))
            ThemeSwitcherPill(
                current = ui.themeMode,
                onSelect = { vm.setThemeMode(it) },
                compact = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun DesktopLikeTopStatusBar(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    showCompactTheme: Boolean
) {
    val pal = LocalGlassPalette.current
    val session = ui.snapshot.session
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = ui.destination.titleZh,
                style = MaterialTheme.typography.headlineSmall,
                color = pal.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${session.phase.labelZh} · ${session.displayGpuLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showCompactTheme) {
                ThemeSwitcherPill(current = ui.themeMode, onSelect = { vm.setThemeMode(it) }, compact = true)
            }
            GlassBadge(
                text = when {
                    ui.isDisconnected -> "控制端失联"
                    ui.isConnected -> ui.controlRttMs?.let { "在线 · ${it}ms" } ?: "在线"
                    else -> "未连接"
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
            IconButton(onClick = { vm.refreshStateOnce(silent = false) }) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = pal.textPrimary)
            }
        }
    }
}

@Composable
private fun CompactTopHeader(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "EasyColab · ${ui.destination.shortZh}",
                style = MaterialTheme.typography.titleLarge,
                color = pal.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${ui.snapshot.session.phase.labelZh} · ${ui.controlRttMs?.let { "控制 ${it}ms" } ?: "未连接"}",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        ThemeSwitcherPill(current = ui.themeMode, onSelect = { vm.setThemeMode(it) }, compact = true)
    }
}

@Composable
private fun FloatingGlassBottomBar(
    current: AppDestination,
    workbenchReady: Boolean,
    onSelect: (AppDestination) -> Unit
) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(pal.cardRadius)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .shadow(12.dp, shape, ambientColor = pal.glassShadow, spotColor = pal.glassShadow)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(pal.glassElevatedTop, pal.glassRailBg)))
            .border(1.dp, Brush.linearGradient(listOf(pal.glassBorderTop, pal.glassBorderBottom)), shape)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppDestination.entries.forEach { dest ->
            val selected = current == dest
            val pillShape = RoundedCornerShape(pal.controlRadius)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(pillShape)
                    .background(if (selected) pal.accentSoftBg else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onSelect(dest) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box {
                    Icon(
                        imageVector = destinationIcon(dest),
                        contentDescription = dest.shortZh,
                        tint = if (selected) pal.accentPrimary else pal.textSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                    if (dest == AppDestination.WORKBENCH && workbenchReady) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(pal.success)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = dest.shortZh,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 11.sp,
                    color = if (selected) pal.accentPrimary else pal.textSecondary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun OfflineRecoveryStrip(ui: ComfyUiState, onRetry: () -> Unit) {
    val pal = LocalGlassPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(pal.controlRadius))
            .background(pal.warningSoft)
            .border(1.dp, pal.warning.copy(alpha = 0.45f), RoundedCornerShape(pal.controlRadius))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = pal.warning, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = ui.connectionError ?: "与控制端失联，界面已保留上次状态快照。",
                style = MaterialTheme.typography.bodySmall,
                color = pal.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "重试",
            style = MaterialTheme.typography.labelLarge,
            color = pal.warning,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onRetry)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

private fun destinationIcon(dest: AppDestination): ImageVector = when (dest) {
    AppDestination.DASHBOARD -> Icons.Rounded.Dashboard
    AppDestination.WORKBENCH -> Icons.Rounded.Brush
    AppDestination.MAPPINGS -> Icons.Rounded.Folder
    AppDestination.DOWNLOADS -> Icons.Rounded.Download
    AppDestination.SETTINGS -> Icons.Rounded.Settings
}
