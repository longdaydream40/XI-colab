package app.xicolab.studio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.security.AppThemeMode
import app.xicolab.studio.security.ConnectionMode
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
import app.xicolab.studio.ui.theme.StatusDot
import app.xicolab.studio.ui.theme.ThemeSwitcherPill
import app.xicolab.studio.ui.theme.XIcolabGlassTheme
import app.xicolab.studio.viewmodel.AppDestination
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: ComfyViewModel by viewModels()
    private var notificationPermissionRequested: Boolean = false
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Foreground service continues cleanly regardless of notification grant. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val ui by viewModel.ui.collectAsState()
            val isDark = ui.themeMode == AppThemeMode.OBSIDIAN_LUXE
            val immersive = ui.destination == AppDestination.WORKBENCH && ui.workbenchFullscreen

            LaunchedEffect(ui.connectionMode) {
                if (ui.connectionMode == ConnectionMode.LOCAL_DIRECT &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !notificationPermissionRequested &&
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionRequested = true
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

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

    AmbientGlassBackdrop {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isExpandedTablet = maxWidth >= 900.dp
            val isMediumRail = maxWidth >= 600.dp && maxWidth < 900.dp
            val isWideContent = maxWidth >= 820.dp

            if (isExpandedTablet || isMediumRail) {
                val tabletMod = if (hideChrome) Modifier.fillMaxSize()
                else Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                Row(modifier = tabletMod) {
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
                val phoneTopMod = if (hideChrome) Modifier.fillMaxSize()
                else Modifier.fillMaxSize().statusBarsPadding()
                Column(modifier = phoneTopMod) {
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
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 20.dp, end = 20.dp)
            ) {
                val pal = LocalGlassPalette.current
                val dotColor = if (ui.toastIsError) pal.danger else pal.success
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = pal.glassSurfaceTop,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, pal.borderStrong),
                    modifier = Modifier.clickable { vm.dismissToast() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusDot(color = dotColor, size = 6.dp)
                        Text(
                            text = ui.toastMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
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
    val barBg = if (pal.isTecho) pal.bgTop.copy(alpha = 0.86f) else pal.bgTop
    Column(modifier = Modifier.fillMaxWidth().background(barBg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ui.snapshot.sessions.forEach { sess ->
                val selected = sess.id == activeId
                val chipShape = RoundedCornerShape(pal.controlRadius)
                val dotColor = when (sess.phase) {
                    SessionPhase.RUNNING -> pal.success
                    SessionPhase.QUEUED, SessionPhase.ALLOCATING, SessionPhase.BOOTING,
                    SessionPhase.STOPPING, SessionPhase.RELEASE_PENDING -> pal.warning
                    SessionPhase.FAILED -> pal.danger
                    SessionPhase.IDLE, SessionPhase.STOPPED -> pal.textMuted
                }
                Row(
                    modifier = Modifier
                        .clip(chipShape)
                        .background(if (selected) pal.surfaceSubtle else Color.Transparent)
                        .then(
                            if (selected) Modifier.border(1.dp, pal.glassBorderTop, chipShape)
                            else Modifier
                        )
                        .clickable { sess.id?.let { vm.selectSession(it) } }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusDot(
                        color = dotColor,
                        pulse = sess.phase == SessionPhase.RUNNING,
                        size = 6.dp
                    )
                    Text(
                        text = sess.shortCardTitle(en),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) pal.textPrimary else pal.textSecondary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    if (sess.canDismiss && sess.id != null) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = pal.textMuted,
                            modifier = Modifier
                                .size(13.dp)
                                .clickable { vm.dismissSession(sess.id) }
                        )
                    }
                }
            }
            if (ui.canLaunchSession) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(pal.controlRadius))
                        .clickable { vm.selectDestination(AppDestination.DASHBOARD) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = pal.textSecondary, modifier = Modifier.size(14.dp))
                    Text(
                        text = t("新建实例", "New"),
                        style = MaterialTheme.typography.labelMedium,
                        color = pal.textSecondary
                    )
                }
            }
        }
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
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
    val isTecho = pal.isTecho
    val railShape = RoundedCornerShape(if (isTecho) 22.dp else 0.dp)
    val railContainerMod = if (isTecho) {
        Modifier
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
            .width(if (expanded) 236.dp else 68.dp)
            .fillMaxHeight()
            .shadow(10.dp, railShape, ambientColor = pal.glassShadow, spotColor = pal.glassShadow)
            .clip(railShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xD8FFFDF9),
                        Color(0xC8F9F4EB),
                        Color(0xCEE6F1F8)
                    )
                )
            )
            .border(1.dp, Color(0xECFFFDF8), railShape)
            .padding(vertical = 16.dp, horizontal = if (expanded) 12.dp else 8.dp)
    } else {
        Modifier
            .width(if (expanded) 228.dp else 64.dp)
            .fillMaxHeight()
            .background(pal.glassRailBg)
            .padding(vertical = 14.dp, horizontal = if (expanded) 10.dp else 8.dp)
    }
    Row(modifier = Modifier.fillMaxHeight()) {
        Column(
            modifier = railContainerMod,
            horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (expanded) 6.dp else 0.dp, vertical = 2.dp)
            ) {
                BrandAvatar()
                if (expanded) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = "XIcolab",
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = if (isTecho) FontFamily.Serif else FontFamily.Default,
                                fontWeight = FontWeight.Bold,
                                color = pal.textPrimary,
                                maxLines = 1
                            )
                            if (isTecho) {
                                Image(
                                    painter = painterResource(R.drawable.techo_maple_leaf),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = t("云端 ComfyUI 控制台", "Cloud ComfyUI Studio"),
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        StatusDot(
                            color = if (ui.snapshot.activeCount > 0) pal.success else pal.textMuted,
                            size = 6.dp
                        )
                        Text(
                            text = "${ui.snapshot.activeCount}/${ui.capabilities.maxParallelSessions}",
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.textMuted
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (isTecho) 4.dp else 2.dp)) {
                AppDestination.entries.forEach { dest ->
                    val selected = ui.destination == dest
                    val itemShape = RoundedCornerShape(if (isTecho) 999.dp else pal.controlRadius)
                    val bg = if (selected) pal.surfaceSelected else Color.Transparent
                    val iconTint = if (selected) (if (isTecho) Color(0xFF3E6B8E) else pal.textPrimary) else pal.textMuted
                    val labelColor = if (selected) (if (isTecho) Color(0xFF2C475D) else pal.textPrimary) else pal.textSecondary
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(itemShape)
                            .background(bg)
                            .clickable { vm.selectDestination(dest) }
                    ) {
                        if (selected && !isTecho) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .width(2.dp)
                                    .height(14.dp)
                                    .background(pal.accentSecondary)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = if (expanded) 10.dp else 0.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center
                        ) {
                            Icon(
                                imageVector = destinationIcon(dest),
                                contentDescription = dest.title(ui.language),
                                tint = iconTint,
                                modifier = Modifier.size(17.dp)
                            )
                            if (expanded) {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = dest.title(ui.language),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = labelColor,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (dest == AppDestination.WORKBENCH && ui.activeSession.workbenchAvailable) {
                                    StatusDot(color = pal.success, size = 6.dp)
                                }
                            }
                        }
                    }
                }
            }

            if (expanded) {
                val bal = ui.snapshot.usage.balance
                HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(t("算力余额", "Balance"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                        Text(
                            text = bal?.let { String.format(Locale.US, "%.2f CU", it) } ?: "—",
                            style = MaterialTheme.typography.labelMedium,
                            color = pal.textPrimary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(t("延迟", "Latency"), style = MaterialTheme.typography.labelSmall, color = pal.textMuted)
                        Text(
                            text = ui.controlRttMs?.let { "$it ms" } ?: "—",
                            style = MaterialTheme.typography.labelMedium,
                            color = pal.textPrimary
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                ThemeSwitcherPill(
                    current = ui.themeMode,
                    onSelect = { vm.setThemeMode(it) },
                    compact = false,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (!isTecho) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(pal.glassBorderTop)
            )
        }
    }
}

@Composable
private fun DesktopLikeTopStatusBar(ui: ComfyUiState, vm: ComfyViewModel, showCompactTheme: Boolean) {
    val pal = LocalGlassPalette.current
    val en = ui.language.isEn
    val session = ui.activeSession
    val topBg = if (pal.isTecho) pal.bgTop.copy(alpha = 0.88f) else pal.bgTop
    Column(modifier = Modifier.fillMaxWidth().background(topBg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = ui.destination.title(ui.language),
                    style = MaterialTheme.typography.headlineSmall,
                    color = pal.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${session.phase.label(en)} · ${session.displayGpuLabel(en)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showCompactTheme) {
                    ThemeSwitcherPill(current = ui.themeMode, onSelect = { vm.setThemeMode(it) }, compact = true)
                }
                GlassBadge(
                    text = when {
                        ui.isDisconnected -> t("离线", "Offline")
                        ui.isConnected -> ui.controlRttMs?.let { t("在线 · ${it} ms", "Online · ${it} ms") } ?: t("在线", "Online")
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
                    dot = true,
                    pulse = ui.isConnected && !ui.isDisconnected
                )
                IconButton(
                    onClick = { vm.refreshStateOnce(silent = false) },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = t("刷新", "Refresh"),
                        tint = pal.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
    }
}

@Composable
private fun CompactTopHeader(ui: ComfyUiState, vm: ComfyViewModel) {
    val pal = LocalGlassPalette.current
    val statusDotColor = when {
        ui.isDisconnected -> pal.warning
        ui.isConnected -> pal.success
        else -> pal.textMuted
    }
    val headerBg = if (pal.isTecho) pal.bgTop.copy(alpha = 0.88f) else pal.bgTop
    Column(modifier = Modifier.fillMaxWidth().background(headerBg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                BrandAvatar()
                Text(
                    text = ui.destination.title(ui.language),
                    style = MaterialTheme.typography.titleLarge,
                    color = pal.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusDot(
                    color = statusDotColor,
                    pulse = ui.isConnected && !ui.isDisconnected,
                    size = 6.dp
                )
                ThemeSwitcherPill(
                    current = ui.themeMode,
                    onSelect = { vm.setThemeMode(it) },
                    compact = true
                )
                IconButton(
                    onClick = { vm.refreshStateOnce(silent = false) },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = t("刷新", "Refresh"),
                        tint = pal.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
    }
}

@Composable
private fun BrandAvatar(modifier: Modifier = Modifier) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(if (pal.isTecho) 8.dp else 6.dp)
    val res = if (pal.isTecho) R.drawable.techo_xicolab_avatar else R.drawable.xicolab_avatar
    val borderMod = if (pal.isTecho) Modifier.border(1.dp, pal.glassBorderTop, shape) else Modifier
    Image(
        painterResource(res),
        contentDescription = "XIcolab",
        modifier = modifier.size(28.dp).clip(shape).then(borderMod)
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
    if (pal.isTecho) {
        val dockShape = RoundedCornerShape(20.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .shadow(10.dp, dockShape, ambientColor = pal.glassShadow, spotColor = pal.glassShadow)
                    .clip(dockShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xE0FFFDF9), Color(0xD4EDF5FA))
                        )
                    )
                    .border(1.dp, Color(0xECFFFDF8), dockShape)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppDestination.entries.forEach { dest ->
                    val selected = current == dest
                    val fg = if (selected) Color(0xFF2C475D) else pal.textMuted
                    val pillBg = if (selected) Color(0xC6C4DEF0) else Color.Transparent
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillBg)
                            .clickable { onSelect(dest) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box {
                            Icon(
                                imageVector = destinationIcon(dest),
                                contentDescription = dest.shortTitle(ui.language),
                                tint = fg,
                                modifier = Modifier.size(19.dp)
                            )
                            if (dest == AppDestination.WORKBENCH && workbenchReady) {
                                StatusDot(
                                    color = pal.success,
                                    size = 6.dp,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 5.dp, y = (-2).dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = dest.shortTitle(ui.language),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = fg,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(pal.glassRailBg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = pal.glassBorderTop, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppDestination.entries.forEach { dest ->
                val selected = current == dest
                val fg = if (selected) pal.textPrimary else pal.textMuted
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelect(dest) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box {
                        Icon(
                            imageVector = destinationIcon(dest),
                            contentDescription = dest.shortTitle(ui.language),
                            tint = fg,
                            modifier = Modifier.size(19.dp)
                        )
                        if (dest == AppDestination.WORKBENCH && workbenchReady) {
                            StatusDot(
                                color = pal.success,
                                size = 6.dp,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 5.dp, y = (-2).dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = dest.shortTitle(ui.language),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.5.sp,
                        color = fg,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineRecoveryStrip(ui: ComfyUiState, onRetry: () -> Unit) {
    val pal = LocalGlassPalette.current
    val shape = RoundedCornerShape(pal.controlRadius)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(pal.surfaceSubtle)
            .border(1.dp, pal.glassBorderTop, shape),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .fillMaxHeight()
                .background(pal.warning)
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = pal.warning, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = ui.connectionError ?: t("暂时无法连接到控制端", "Unable to reach controller."),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = t("重连", "Retry"),
                style = MaterialTheme.typography.labelMedium,
                color = pal.textPrimary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .border(1.dp, pal.borderStrong, RoundedCornerShape(4.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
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
