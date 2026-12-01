package app.xicolab.studio.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.xicolab.studio.R
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.model.WorkbenchAuthGuard
import app.xicolab.studio.model.WorkbenchSessionInfo
import app.xicolab.studio.ui.i18n.t
import app.xicolab.studio.ui.theme.GlassBadge
import app.xicolab.studio.ui.theme.GlassCard
import app.xicolab.studio.ui.theme.GlassPrimaryButton
import app.xicolab.studio.ui.theme.GlassSecondaryButton
import app.xicolab.studio.ui.theme.LocalGlassPalette
import app.xicolab.studio.ui.theme.TechoSticker
import app.xicolab.studio.viewmodel.AppDestination
import app.xicolab.studio.viewmodel.ComfyUiState
import app.xicolab.studio.viewmodel.ComfyViewModel

@Composable
fun WorkbenchScreen(ui: ComfyUiState, vm: ComfyViewModel, isWideLayout: Boolean) {
    val pal = LocalGlassPalette.current
    val context = LocalContext.current
    val en = ui.language.isEn
    val session = ui.activeSession
    var maskUrl by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageProgress by remember { mutableIntStateOf(100) }

    LaunchedEffect(session.id, session.phase, session.workbenchAvailable) {
        if (session.phase == SessionPhase.RUNNING && session.workbenchAvailable && ui.workbench == null && !ui.isLoadingWorkbench) {
            vm.loadWorkbench()
        }
    }

    if (session.phase != SessionPhase.RUNNING || !session.workbenchAvailable) {
        Box(
            modifier = Modifier.fillMaxSize().padding(if (isWideLayout) 28.dp else 16.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassCard(modifier = Modifier.fillMaxWidth(if (isWideLayout) 0.56f else 1f)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (pal.isTecho) {
                        TechoSticker(drawableRes = R.drawable.techo_kitten_nap, width = 148.dp)
                    } else {
                        Icon(Icons.Rounded.Brush, contentDescription = null, tint = pal.textMuted, modifier = Modifier.size(34.dp))
                    }
                    Text(t("画布尚未就绪", "Canvas Not Ready"), style = MaterialTheme.typography.titleLarge, color = pal.textPrimary)
                    Text(
                        text = if (session.isCpuDownloadOnly) {
                            t("当前为 CPU 无卡下载实例，请切换到 GPU 实例使用画布。", "Selected instance is in CPU mode. Switch to a GPU instance for Canvas.")
                        } else {
                            t("当前状态：${session.phase.label(false)} · ${HumanLabels.detailLabel(session.detail, false)}", "Status: ${session.phase.label(true)} · ${HumanLabels.detailLabel(session.detail, true)}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.textSecondary
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassPrimaryButton(text = t("前往实例页", "Go to Instances"), onClick = { vm.selectDestination(AppDestination.DASHBOARD) })
                        GlassSecondaryButton(text = t("刷新", "Refresh"), icon = Icons.Rounded.Refresh, onClick = { vm.refreshStateOnce(silent = false) })
                    }
                }
            }
        }
        return
    }

    val workbench = ui.workbench
    val fullscreen = ui.workbenchFullscreen
    val outerPadH = if (fullscreen) 0.dp else if (isWideLayout) 16.dp else 12.dp
    val outerPadV = if (fullscreen) 0.dp else 10.dp

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = outerPadH, vertical = outerPadV),
        verticalArrangement = Arrangement.spacedBy(if (fullscreen) 0.dp else 8.dp)
    ) {
        if (!fullscreen) {
            GlassCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GlassBadge(session.displayGpuLabel(en), pal.success, pal.successSoft, dot = true, pulse = true)
                        if (workbench != null) {
                            Text(
                                text = if (maskUrl) "https://••••••.trycloudflare.com" else workbench.url.toString(),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                color = pal.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            IconButton(onClick = { maskUrl = !maskUrl }, modifier = Modifier.size(30.dp)) {
                                Icon(
                                    if (maskUrl) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                    contentDescription = null,
                                    tint = pal.textMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = {
                                val wv = webViewRef
                                if (wv != null && workbench != null) {
                                    val curUrl = wv.url
                                    if (curUrl.isNullOrBlank() ||
                                        curUrl.equals("about:blank", ignoreCase = true) ||
                                        curUrl.startsWith("chrome-error://", ignoreCase = true)
                                    ) {
                                        wv.loadUrl(workbench.url.toString())
                                    } else {
                                        wv.reload()
                                    }
                                } else {
                                    vm.loadWorkbench()
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = t("刷新", "Reload"), tint = pal.textSecondary, modifier = Modifier.size(18.dp))
                        }
                        if (workbench != null) {
                            IconButton(
                                onClick = {
                                    copyWorkbenchPassword(context, workbench)
                                    vm.showToast(if (en) "Password copied (user: ${workbench.username})" else "已复制密码（账号：${workbench.username}）")
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = t("复制密码", "Copy Password"), tint = pal.textSecondary, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(workbench.url.toString()))
                                    runCatching { context.startActivity(intent) }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.OpenInBrowser, contentDescription = t("浏览器打开", "Open in Browser"), tint = pal.textSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(onClick = { vm.setWorkbenchFullscreen(true) }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = t("全屏", "Fullscreen"), tint = pal.textPrimary, modifier = Modifier.size(19.dp))
                        }
                        IconButton(onClick = { vm.stopSession() }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Stop, contentDescription = t("停止", "Stop"), tint = pal.danger, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        val frameShape = RoundedCornerShape(if (fullscreen) 0.dp else pal.cardRadius)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(frameShape)
                .background(pal.glassSurfaceTop)
                .then(if (fullscreen) Modifier else Modifier.border(1.dp, pal.glassBorderTop, frameShape)),
            contentAlignment = Alignment.Center
        ) {
            when {
                ui.isLoadingWorkbench -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = pal.textPrimary, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                        Text(t("正在连接 ComfyUI 画布…", "Connecting to ComfyUI canvas..."), style = MaterialTheme.typography.bodySmall, color = pal.textSecondary)
                    }
                }
                workbench == null -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = pal.warning, modifier = Modifier.size(30.dp))
                        Text(ui.workbenchError ?: t("未能加载画布", "Failed to load canvas"), style = MaterialTheme.typography.bodyMedium, color = pal.textPrimary)
                        GlassPrimaryButton(text = t("重试", "Retry"), onClick = { vm.loadWorkbench() })
                    }
                }
                else -> {
                    key(workbench.url.toString()) {
                        ComfySecureWebView(
                            workbench = workbench,
                            onProgress = { pageProgress = it },
                            onWebViewReady = { webViewRef = it },
                            onWebViewDisposed = { disposed ->
                                if (webViewRef === disposed) webViewRef = null
                            }
                        )
                    }
                    if (pageProgress < 100) {
                        Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) {
                            GlassBadge(
                                text = t("加载中 $pageProgress%", "Loading $pageProgress%"),
                                accentColor = pal.textSecondary,
                                backgroundColor = pal.glassSurfaceTop
                            )
                        }
                    }
                    if (fullscreen) {
                        Surface(
                            shape = RoundedCornerShape(pal.pillRadius),
                            color = pal.glassSurfaceTop,
                            shadowElevation = 6.dp,
                            border = BorderStroke(1.dp, pal.borderStrong),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .clickable { vm.setWorkbenchFullscreen(false) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.FullscreenExit, contentDescription = null, tint = pal.textPrimary, modifier = Modifier.size(16.dp))
                                Text(t("退出全屏", "Exit Fullscreen"), style = MaterialTheme.typography.labelMedium, color = pal.textPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ComfySecureWebView(
    workbench: WorkbenchSessionInfo,
    onProgress: (Int) -> Unit,
    onWebViewReady: (WebView) -> Unit,
    onWebViewDisposed: (WebView) -> Unit
) {
    val activeUrl = workbench.url.toString()
    val latestWorkbench by rememberUpdatedState(workbench)
    val latestOnProgress by rememberUpdatedState(onProgress)
    val latestOnDisposed by rememberUpdatedState(onWebViewDisposed)
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    var holder by remember { mutableStateOf<WebView?>(null) }
    var pendingFiles by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    fun completeSelection(files: List<Uri>) {
        val callback = pendingFiles
        pendingFiles = null
        callback?.onReceiveValue(files.filter { it.scheme == "content" }.takeIf { it.isNotEmpty() }?.toTypedArray())
    }
    val chooseFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> completeSelection(listOfNotNull(uri)) }
    val chooseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::completeSelection)

    DisposableEffect(Unit) {
        onDispose {
            pendingFiles?.onReceiveValue(null)
            pendingFiles = null
            holder?.let { wv ->
                wv.stopLoading()
                wv.destroy()
                latestOnDisposed(wv)
            }
            holder = null
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    allowFileAccess = false
                    allowContentAccess = false
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) = latestOnProgress(newProgress)
                    override fun onShowFileChooser(webView: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                        if (!WorkbenchAuthGuard.shouldAllowNavigation(webView.url, latestWorkbench.url) || pendingFiles != null) {
                            return false
                        }
                        pendingFiles = callback
                        try {
                            val mimeTypes = params.acceptTypes.filter { '/' in it }.distinct().toTypedArray().ifEmpty { arrayOf("*/*") }
                            if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) chooseFiles.launch(mimeTypes)
                            else chooseFile.launch(mimeTypes)
                        } catch (_: android.content.ActivityNotFoundException) {
                            pendingFiles = null
                            callback.onReceiveValue(null)
                        }
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        return !WorkbenchAuthGuard.shouldAllowNavigation(request?.url?.toString(), latestWorkbench.url)
                    }

                    override fun onReceivedHttpAuthRequest(view: WebView?, handler: HttpAuthHandler?, host: String?, realm: String?) {
                        if (handler == null) return
                        val wb = latestWorkbench
                        if (WorkbenchAuthGuard.shouldProceed(host, realm, wb.url, view?.url)) {
                            handler.proceed(wb.username, wb.password)
                        } else {
                            handler.cancel()
                        }
                    }
                }
                holder = this
                onWebViewReady(this)
                lastLoadedUrl = activeUrl
                loadUrl(activeUrl)
            }
        },
        update = { webView ->
            if (lastLoadedUrl != activeUrl) {
                lastLoadedUrl = activeUrl
                webView.loadUrl(activeUrl)
            }
        }
    )
}

private fun copyWorkbenchPassword(context: Context, workbench: WorkbenchSessionInfo) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("XIcolab Password", workbench.password)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}
