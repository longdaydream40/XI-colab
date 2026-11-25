package app.easycolab.studio.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.easycolab.studio.model.HumanLabels
import app.easycolab.studio.model.SessionPhase
import app.easycolab.studio.model.WorkbenchAuthGuard
import app.easycolab.studio.model.WorkbenchSessionInfo
import app.easycolab.studio.ui.theme.GlassBadge
import app.easycolab.studio.ui.theme.GlassCard
import app.easycolab.studio.ui.theme.GlassPrimaryButton
import app.easycolab.studio.ui.theme.GlassSecondaryButton
import app.easycolab.studio.ui.theme.LocalGlassPalette
import app.easycolab.studio.viewmodel.AppDestination
import app.easycolab.studio.viewmodel.ComfyUiState
import app.easycolab.studio.viewmodel.ComfyViewModel

@Composable
fun WorkbenchScreen(
    ui: ComfyUiState,
    vm: ComfyViewModel,
    isWideLayout: Boolean
) {
    val pal = LocalGlassPalette.current
    val context = LocalContext.current
    val session = ui.snapshot.session
    var maskUrl by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageProgress by remember { mutableIntStateOf(100) }

    LaunchedEffect(session.phase, session.workbenchAvailable) {
        if (session.phase == SessionPhase.RUNNING && session.workbenchAvailable && ui.workbench == null && !ui.isLoadingWorkbench) {
            vm.loadWorkbench()
        }
    }

    if (session.phase != SessionPhase.RUNNING || !session.workbenchAvailable) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isWideLayout) 28.dp else 16.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassCard(
                elevated = true,
                modifier = Modifier.fillMaxWidth(if (isWideLayout) 0.62f else 1f)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Brush,
                        contentDescription = null,
                        tint = pal.accentPrimary,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = "ComfyUI 画布尚未就绪",
                        style = MaterialTheme.typography.titleLarge,
                        color = pal.textPrimary
                    )
                    Text(
                        text = "当前阶段：${session.phase.labelZh} · ${HumanLabels.detailLabel(session.detail)}\n工作台仅在实例进入 running 状态后通过独立 HTTPS 隧道直连加载，不经过控制机转发。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = pal.textSecondary
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassPrimaryButton(
                            text = "前往算力总览开机",
                            onClick = { vm.selectDestination(AppDestination.DASHBOARD) }
                        )
                        GlassSecondaryButton(
                            text = "刷新状态",
                            icon = Icons.Rounded.Refresh,
                            onClick = { vm.refreshStateOnce(silent = false) }
                        )
                    }
                }
            }
        }
        return
    }

    val workbench = ui.workbench
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = if (ui.workbenchFullscreen) 6.dp else if (isWideLayout) 16.dp else 10.dp,
                vertical = if (ui.workbenchFullscreen) 6.dp else 10.dp
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Slim Frosted Control Strip above Canvas
        GlassCard(
            elevated = true,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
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
                    GlassBadge(
                        text = session.displayGpuLabel,
                        accentColor = pal.success,
                        backgroundColor = pal.successSoft,
                        dot = true
                    )
                    if (workbench != null) {
                        Text(
                            text = if (maskUrl) "https://••••••.trycloudflare.com" else workbench.url.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        IconButton(onClick = { maskUrl = !maskUrl }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = if (maskUrl) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                contentDescription = "切换隧道地址显示",
                                tint = pal.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (isWideLayout) {
                        GlassBadge(
                            text = "队列 ${session.queueRunning}/${session.queuePending} · 空闲 ${HumanLabels.formatDurationSeconds(session.idleSeconds)}",
                            accentColor = pal.info,
                            backgroundColor = pal.infoSoft
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { webViewRef?.reload() ?: vm.loadWorkbench() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新画布", tint = pal.textPrimary, modifier = Modifier.size(20.dp))
                    }
                    if (workbench != null) {
                        IconButton(
                            onClick = {
                                copyWorkbenchPassword(context, workbench)
                                vm.showToast("已复制工作台密码（用户名：${workbench.username}）")
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "复制工作台密码", tint = pal.textPrimary, modifier = Modifier.size(19.dp))
                        }
                        IconButton(
                            onClick = {
                                // Never embed password in URL; browser prompts HTTP Basic Auth dialog natively.
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(workbench.url.toString()))
                                runCatching { context.startActivity(intent) }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, contentDescription = "在系统浏览器打开", tint = pal.textPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                    IconButton(
                        onClick = { vm.setWorkbenchFullscreen(!ui.workbenchFullscreen) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (ui.workbenchFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            contentDescription = "切换画布全屏",
                            tint = pal.accentPrimary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    IconButton(
                        onClick = { vm.stopSession() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = "停止实例", tint = pal.danger, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // Direct ComfyUI WebView inside rounded glass frame
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(if (ui.workbenchFullscreen) 12.dp else pal.cardRadius))
                .background(pal.glassElevatedBottom)
                .border(1.dp, pal.glassBorderTop, RoundedCornerShape(if (ui.workbenchFullscreen) 12.dp else pal.cardRadius)),
            contentAlignment = Alignment.Center
        ) {
            when {
                ui.isLoadingWorkbench -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = pal.accentPrimary)
                        Text("正在获取工作台直连凭据…", style = MaterialTheme.typography.bodyMedium, color = pal.textSecondary)
                    }
                }
                workbench == null -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = pal.warning, modifier = Modifier.size(36.dp))
                        Text(ui.workbenchError ?: "未能加载 ComfyUI 入口", color = pal.textPrimary)
                        GlassPrimaryButton(text = "重新获取工作台入口", onClick = { vm.loadWorkbench() })
                    }
                }
                else -> {
                    ComfySecureWebView(
                        workbench = workbench,
                        onProgress = { pageProgress = it },
                        onWebViewReady = { webViewRef = it }
                    )
                    if (pageProgress < 100) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp)
                        ) {
                            GlassBadge(
                                text = "画布加载中 $pageProgress%",
                                accentColor = pal.accentPrimary,
                                backgroundColor = pal.glassElevatedTop
                            )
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
    onWebViewReady: (WebView) -> Unit
) {
    val activeUrl = workbench.url.toString()
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    var holder by remember { mutableStateOf<WebView?>(null) }
    var pendingFiles by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    fun completeSelection(files: List<Uri>) {
        val callback = pendingFiles
        pendingFiles = null
        callback?.onReceiveValue(files.filter { it.scheme == "content" }.takeIf { it.isNotEmpty() }?.toTypedArray())
    }
    val chooseFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        completeSelection(listOfNotNull(uri))
    }
    val chooseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::completeSelection)

    DisposableEffect(Unit) {
        onDispose {
            pendingFiles?.onReceiveValue(null)
            pendingFiles = null
            holder?.apply {
                stopLoading()
                destroy()
            }
            holder = null
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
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
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgress(newProgress)
                    }

                    override fun onShowFileChooser(
                        webView: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
                    ): Boolean {
                        val page = webView.url?.let(Uri::parse)
                        val active = Uri.parse(lastLoadedUrl.orEmpty())
                        if (page?.scheme != "https" || page.host != active.host ||
                            (page.port != -1 && page.port != 443) || pendingFiles != null) {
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
                // Security invariant from docs/backend/API.zh-CN.md:
                // - Proceed HTTP Basic Auth ONLY if host matches active workbench host AND realm == "EasyColab ComfyUI".
                // - Cancel all other auth challenges.
                // - NEVER override onReceivedSslError.
                // - NEVER send the control pairing token to ComfyUI.
                webViewClient = object : WebViewClient() {
                    override fun onReceivedHttpAuthRequest(
                        view: WebView?,
                        handler: HttpAuthHandler?,
                        host: String?,
                        realm: String?
                    ) {
                        if (handler == null) return
                        if (WorkbenchAuthGuard.shouldProceed(host, realm, workbench.url)) {
                            handler.proceed(workbench.username, workbench.password)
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
            webView.webViewClient = object : WebViewClient() {
                override fun onReceivedHttpAuthRequest(
                    view: WebView?,
                    handler: HttpAuthHandler?,
                    host: String?,
                    realm: String?
                ) {
                    if (handler == null) return
                    if (WorkbenchAuthGuard.shouldProceed(host, realm, workbench.url)) {
                        handler.proceed(workbench.username, workbench.password)
                    } else {
                        handler.cancel()
                    }
                }
            }
            if (lastLoadedUrl != activeUrl) {
                lastLoadedUrl = activeUrl
                webView.loadUrl(activeUrl)
            }
        }
    )
}

private fun copyWorkbenchPassword(context: Context, workbench: WorkbenchSessionInfo) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("XIcolab 工作台密码", workbench.password))
}
