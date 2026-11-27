package app.xicolab.studio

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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.xicolab.studio.security.AppThemeMode
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.screens.DashboardScreen
import app.xicolab.studio.ui.screens.DownloadsScreen
import app.xicolab.studio.ui.screens.MappingsScreen
import app.xicolab.studio.ui.screens.PluginsScreen
import app.xicolab.studio.ui.screens.SettingsAndLogsScreen
import app.xicolab.studio.ui.screens.WorkbenchScreen
import app.xicolab.studio.ui.theme.AmbientGlassBackdrop
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.ui.theme.ThemeSwitcherPill
import app.xicolab.studio.ui.theme.XIcolabGlassTheme
import app.xicolab.studio.viewmodel.AppDestination
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: ComfyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val ui by viewModel.ui.collectAsState()
            val isDark = ui.themeMode == AppThemeMode.OBSIDIAN_LUXE
            val immersive = ui.destination == AppDestination.WORKBENCH && ui.workbenchFullscreen

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                    navigationBarStyle = if (isDark) SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                )
            }

            LaunchedEffect(immersive) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (immersive) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }

            XIcolabGlassTheme(mode = ui.themeMode, language = ui.language) {
                XIcolabAppShell(ui = ui, vm = viewModel)
            }
        }
    }
}

@Composable
private fun XIcolabAppShell(ui: ComfyUiState, vm: ComfyViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onAppResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hideChrome = ui.destination == AppDestination.WORKBENCH && ui.workbenchFullscreen
    val insetMod = if (hideChrome) Modifier.fillMaxSize()
    else Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()

    AmbientGlassBackdrop {
        BoxWithConstraints(modifier = insetMod) {
            val isExpandedTablet = maxWidth >= 900.dp
            val isMediumRail = maxWidth >= 600.dp && maxWidth < 900.dp
            val isWideContent = maxWidth >= 820.dp

            if (isExpandedTablet || isMediumRail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (!hideChrome) {
                        GlassNavigationSidebar(ui = ui, vm = vm, expanded = isExpandedTablet)
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (!hideChrome) {
                            DesktopLikeTopStatusBar(ui = ui, vm = vm, showCompactTheme = isMediumRail)
                            if (ui.snapshot.sessions.isNotEmpty()) {
                                SessionSwitcherBar(ui = ui, vm = vm)
                            }
                        }
                        if (ui.isDisconnected && !hideChrome) {
                            OfflineRecoveryStrip(ui = ui, onRetry = { vm.refreshStateOnce(silent = false) })
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            DestinationHost(ui = ui, vm = vm, isWideLayout = isWideContent)
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (!hideChrome) {
                        CompactTopHeader(ui = ui, vm = vm)
                        if (ui.snapshot.sessions.isNotEmpty()) {
                            SessionSwitcherBar(ui = ui, vm = vm)
                        }
                    }
                    if (ui.isDisconnected && !hideChrome) {
                        OfflineRecoveryStrip(ui = ui, onRetry = { vm.refreshStateOnce(silent = false) })
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        DestinationHost(ui = ui, vm = vm, isWideLayout = false)
                    }
                    if (!hideChrome) {
                        FloatingGlassBottomBar(
                            current = ui.destination,
                            ui = ui,
                            workbenchReady = ui.activeSession.workbenchAvailable,
                            onSelect = { vm.selectDestination(it) }
                        )
                    }
                }
            }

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
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
                    modifier = Modifier.clickable { vm.dismissToast() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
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
private fun SessionSwitcherBar(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    val activeId = ui.activeSession.id
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ui.snapshot.sessions.forEach { sess ->
            val selected = sess.id == activeId
            val shape = RoundedCornerShape(pal.pillRadius)
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(if (selected) pal.accentSoftBg else pal.glassInputBg.copy(alpha = 0.85f))
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) pal.accentPrimary else pal.glassBorderTop,
                        shape = shape
                    )
                    .clickable { sess.id?.let { vm.selectSession(it) } }
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (sess.phase.isActive) pal.success else pal.textMuted)
                )
                Text(
                    text = sess.shortCardTitle(en),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) pal.accentPrimary else pal.textPrimary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
                if (sess.canDismiss && sess.id != null) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = pal.textMuted,
                        modifier = Modifier
                            .size(15.dp)
                            .clickable { vm.dismissSession(sess.id) }
                    )
                }
            }
        }
        if (ui.canLaunchSession) {
            val shape = RoundedCornerShape(pal.pillRadius)
            Row(
                modifier = Modifier
                    .clip(shape)
                    .background(pal.glassInputBg.copy(alpha = 0.72f))
                    .border(1.dp, pal.glassBorderTop, shape)
                    .clickable { vm.selectDestination(AppDestination.DASHBOARD) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = pal.accentPrimary, modifier = Modifier.size(15.dp))
                Text(t("新建实例", "New"), style = MaterialTheme.typography.labelMedium, color = pal.textSecondary)
            }
        }
    }
}

@Composable
private fun DestinationHost(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
    when (ui.destination) {
        AppDestination.DASHBOARD -> DashboardScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.WORKBENCH -> WorkbenchScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.MAPPINGS -> MappingsScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.DOWNLOADS -> DownloadsScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.PLUGINS -> PluginsScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
        AppDestination.SETTINGS -> SettingsAndLogsScreen(ui = ui, vm = vm, isWideLayout = isWideLayout)
    }
}

@Composable
private fun GlassNavigationSidebar(ui: ComfyUiState, vm: ComfyViewModel, expanded: Boolean) {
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = if (expanded) 4.dp else 0.dp)
        ) {
            BrandAvatar()
            if (expanded) {
                Column {
                    Text("XIcolab", style = MaterialTheme.typography.titleMedium, color = pal.textPrimary, fontWeight = FontWeight.Bold)
                    Text(t("云端 ComfyUI 控制台", "Cloud ComfyUI Studio"), style = MaterialTheme.typography.bodySmall, color = pal.textMuted, fontSize = 11.5.sp)
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AppDestination.entries.forEach { dest ->
                val selected = ui.destination == dest
                val itemShape = RoundedCornerShape(pal.controlRadius)
                val bg = if (selected) pal.accentSoftBg else Color.Transparent
                val fg = if (selected) pal.accentPrimary else pal.textSecondary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(itemShape)
                        .background(bg)
                        .border(if (selected) 1.dp else 0.dp, if (selected) pal.accentPrimary.copy(alpha = 0.35f) else Color.Transparent, itemShape)
                        .clickable { vm.selectDestination(dest) }
                        .padding(horizontal = if (expanded) 12.dp else 0.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center
                ) {
                    Icon(destinationIcon(dest), contentDescription = dest.title(ui.language), tint = fg, modifier = Modifier.size(21.dp))
                    if (expanded) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = dest.title(ui.language),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) pal.textPrimary else pal.textSecondary,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (dest == AppDestination.WORKBENCH && ui.activeSession.workbenchAvailable) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(pal.success))
                        }
                    }
                }
            }
        }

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
                    text = t("算力余额：", "Balance: ") + (bal?.let { String.format(Locale.US, "%.2f CU", it) } ?: "—"),
                    style = MaterialTheme.typography.labelMedium,
                    color = pal.textPrimary
                )
                Text(
                    text = t("延迟：", "Latency: ") + (ui.controlRttMs?.let { "${it} ms" } ?: "—"),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textMuted,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(10.dp))
            ThemeSwitcherPill(current = ui.themeMode, onSelect = { vm.setThemeMode(it) }, compact = true, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DesktopLikeTopStatusBar(ui: ComfyUiState, vm: ComfyViewModel, showCompactTheme: Boolean) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    val session = ui.activeSession
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(ui.destination.title(ui.language), style = MaterialTheme.typography.headlineSmall, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${session.phase.label(en)} · ${session.displayGpuLabel(en)}", style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showCompactTheme) ThemeSwitcherPill(current = ui.themeMode, onSelect = { vm.setThemeMode(it) }, compact = true)
            GlassBadge(
                text = when {
                    ui.isDisconnected -> t("离线", "Offline")
                    ui.isConnected -> ui.controlRttMs?.let { t("在线 · ${it}ms", "Online · ${it}ms") } ?: t("在线", "Online")
                    else -> t("未连接", "Disconnected")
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
                Icon(Icons.Rounded.Refresh, contentDescription = t("刷新", "Refresh"), tint = pal.textPrimary)
            }
        }
    }
}

@Composable
private fun CompactTopHeader(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BrandAvatar(Modifier.padding(end = 10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("XIcolab · ${ui.destination.shortTitle(ui.language)}", style = MaterialTheme.typography.titleLarge, color = pal.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = "${ui.activeSession.phase.label(en)} · ${ui.controlRttMs?.let { "${it}ms" } ?: t("未连接", "Offline")}",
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
private fun BrandAvatar(modifier: Modifier = Modifier) {
    Image(
        painterResource(R.drawable.xicolab_avatar),
        contentDescription = "XIcolab",
        modifier = modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
    )
}

@Composable
private fun FloatingGlassBottomBar(
    current: AppDestination,
    ui: ComfyUiState,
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
                    .background(if (selected) pal.accentSoftBg else Color.Transparent)
                    .clickable { onSelect(dest) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box {
                    Icon(
                        imageVector = destinationIcon(dest),
                        contentDescription = dest.shortTitle(ui.language),
                        tint = if (selected) pal.accentPrimary else pal.textSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                    if (dest == AppDestination.WORKBENCH && workbenchReady) {
                        Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(pal.success))
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = dest.shortTitle(ui.language),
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
                text = ui.connectionError ?: t("暂时无法连接到控制端", "Unable to reach controller."),
                style = MaterialTheme.typography.bodySmall,
                color = pal.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = t("重连", "Retry"),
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
    AppDestination.PLUGINS -> Icons.Rounded.Extension
    AppDestination.SETTINGS -> Icons.Rounded.Settings
}
