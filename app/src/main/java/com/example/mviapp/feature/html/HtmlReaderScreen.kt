package com.example.mviapp.feature.html

import android.os.Build
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Button
import com.example.mviapp.core.ui.AppLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mviapp.core.link.ReaderLink
import com.example.mviapp.core.link.ReaderLinkRouter
import com.example.mviapp.core.md.MarkdownLink
import com.example.mviapp.core.ui.AppTopBar
import com.example.mviapp.core.ui.ObservableWebView
import com.example.mviapp.core.ui.disableFileUrlCrossOriginAccess
import com.example.mviapp.core.ui.display.ReaderDisplayCss
import com.example.mviapp.core.ui.rememberAppBarScrollController
import com.example.mviapp.core.ui.theme.LocalEInkMode
import com.example.mviapp.core.ui.theme.LocalEInkMonochrome
import com.example.mviapp.core.ui.theme.LocalReaderTextScale

/**
 * HTML 阅读页
 *
 * 使用系统 WebView 完整渲染 HTML（保留 CSS、布局、图片等），
 * 记录/恢复滚动位置，支持置顶。
 *
 * 链接不再在阅读页 WebView 内直接导航：[ReaderLinkRouter] 把点击目标归一化后，
 * 网页 / 其它文档 / 系统协议全部交给 [onOpenLink] 统一分流，锚点在本页内定位。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HtmlReaderScreen(
    filePath: String,
    fileTitle: String,
    onOpenDrawer: () -> Unit,
    onOpenLink: (MarkdownLink) -> Unit = {},
    viewModel: HtmlReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val topBarController = rememberAppBarScrollController()
    // WebView 只在 factory 里创建一次，链接回调必须读取最新的分发器与文档路径
    val currentOnOpenLink by rememberUpdatedState(onOpenLink)
    val currentFilePath by rememberUpdatedState(filePath)
    var textMode by remember { mutableStateOf(false) }
    // 记录 WebView 最后一次有效滚动值，避免 WebView 已销毁或切到文本模式时把进度写成 0
    val lastScrollYState = remember { mutableIntStateOf(0) }
    val currentTextMode by rememberUpdatedState(textMode)
    val plainScrollState = rememberScrollState()

    val eInkMode = LocalEInkMode.current
    val darkTheme = isSystemInDarkTheme()
    val textScale = LocalReaderTextScale.current
    val monochrome = LocalEInkMonochrome.current
    val readerCss = remember(eInkMode, darkTheme, textScale, monochrome) {
        when {
            // 墨水屏强制纯白底黑字，深浅色都由高对比样式接管
            eInkMode -> ReaderDisplayCss.highContrast(textScale, monochrome)
            // 普通深色模式下 WebView 默认仍是白底，注入暗色样式避免整屏刺眼
            darkTheme -> ReaderDisplayCss.dark()
            else -> ""
        }
    }

    // 页面离开时直接写盘（Intent 队列此刻已随 ViewModel 取消），并按当前模式选取滚动来源
    DisposableEffect(viewModel) {
        onDispose {
            val y = if (currentTextMode) plainScrollState.value else lastScrollYState.intValue
            viewModel.savePositionNow(y)
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(topBarController.nestedScrollConnection),
        topBar = {
            AppTopBar(
                title = fileTitle,
                onOpenDrawer = onOpenDrawer,
                controller = topBarController,
                actions = {
                    val success = state as? HtmlReaderState.Success
                    if (success != null) {
                        IconButton(onClick = { textMode = !textMode }) {
                            Icon(
                                imageVector = Icons.Filled.Description,
                                contentDescription = if (textMode) "切换到网页模式" else "切换到文本模式",
                            )
                        }
                        IconButton(onClick = { viewModel.dispatch(HtmlReaderIntent.TogglePin) }) {
                            Icon(
                                imageVector = if (success.pinned) {
                                    Icons.Filled.PushPin
                                } else {
                                    Icons.Outlined.PushPin
                                },
                                contentDescription = if (success.pinned) "取消置顶" else "置顶",
                                tint = if (success.pinned) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val s = state) {
                is HtmlReaderState.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (eInkMode) {
                        Text("正在加载…", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        AppLoadingIndicator()
                    }
                }

                is HtmlReaderState.Success -> {
                    if (textMode) {
                        PlainTextContent(content = s.content, scrollState = plainScrollState)
                    } else {
                        // 切换墨水屏模式 / 字号时重建 WebView 以重新注入样式
                        key(readerCss) {
                            AndroidView(
                                factory = { context ->
                                    ObservableWebView(context).apply {
                                        // 注入 CSS 之前 WebView 自身是白底，深色模式会闪一下白屏
                                        setBackgroundColor(
                                            if (darkTheme && !eInkMode) {
                                                android.graphics.Color.rgb(0x12, 0x13, 0x16)
                                            } else {
                                                android.graphics.Color.WHITE
                                            },
                                        )
                                        // 原生 WebView 不参与 Compose 嵌套滚动，手动把滚动位置同步给顶部栏
                                        onScrollYChanged = { y ->
                                            lastScrollYState.intValue = y
                                            topBarController.onWebViewScroll(y)
                                        }
                                        // 锚点定位用 evaluateJavascript，页面内脚本需要保持开启；
                                        // 但没有 addJavascriptInterface，页面无法调用应用代码，
                                        // 且所有导航（含 javascript:/data:）都在 WebViewClient 里被拦截。
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        // 本地文档的虚拟 https origin 不能读取设备文件，
                                        // 也不能借 file:// 跨域拿其它本地内容（旧系统默认是 true）
                                        settings.allowFileAccess = false
                                        settings.disableFileUrlCrossOriginAccess()
                                        settings.javaScriptCanOpenWindowsAutomatically = false
                                        settings.setGeolocationEnabled(false)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                            settings.setSafeBrowsingEnabled(true)
                                        }
                                        // 虚拟 base 是 https，默认策略会拦掉文档里 http:// 的图片；
                                        // 阅读的是本地文件，这里按兼容模式放行子资源（导航仍全部拦截）
                                        settings.mixedContentMode =
                                            android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                        // 墨水屏不做整页缩放：非整数缩放会让字边缘发虚
                                        settings.loadWithOverviewMode = !eInkMode
                                        settings.useWideViewPort = true
                                        webViewClient = object : WebViewClient() {
                                            // 部分厂商 WebView 会同时回调新旧两个重载，去掉重复分发
                                            private var lastUrl: String = ""
                                            private var lastAt: Long = 0L

                                            // 所有导航都在此拦截：外链不再在阅读页 WebView 内打开，
                                            // javascript:/data: 等危险协议也不会被执行。
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView,
                                                request: WebResourceRequest,
                                            ): Boolean = handleLinkClick(
                                                view,
                                                request.url?.toString().orEmpty(),
                                            )

                                            @Suppress("DEPRECATION")
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView,
                                                url: String,
                                            ): Boolean = handleLinkClick(view, url)

                                            private fun handleLinkClick(
                                                view: WebView,
                                                rawUrl: String,
                                            ): Boolean {
                                                val now = System.currentTimeMillis()
                                                if (rawUrl == lastUrl && now - lastAt < 300L) {
                                                    return true
                                                }
                                                lastUrl = rawUrl
                                                lastAt = now
                                                val link = ReaderLinkRouter.resolveClick(
                                                    rawUrl,
                                                    currentFilePath,
                                                )
                                                return when (link) {
                                                    is ReaderLink.Fragment -> {
                                                        // 虚拟 base 下让 WebView 自己处理 #frag 会重载页面，
                                                        // 用脚本直接定位 id/name，阅读位置不丢。
                                                        view.evaluateJavascript(
                                                            ReaderLinkRouter.anchorScrollScript(link.id),
                                                            null,
                                                        )
                                                        true
                                                    }
                                                    is ReaderLink.Open -> {
                                                        currentOnOpenLink(link.target)
                                                        true
                                                    }
                                                }
                                            }

                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                if (s.restoreY > 0) {
                                                    view?.scrollTo(0, s.restoreY)
                                                }
                                            }

                                            override fun onReceivedError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                error: WebResourceError?,
                                            ) {
                                                // 主页面加载失败时自动回退到文本模式，避免白屏。
                                                // 虚拟 base 的子资源请求会失败，但不属于主框架，无需回退。
                                                if (request?.isForMainFrame == true) {
                                                    textMode = true
                                                }
                                            }
                                        }
                                        loadDataWithBaseURL(
                                            ReaderLinkRouter.DOCUMENT_BASE_URL,
                                            ReaderDisplayCss.injectInto(s.content, readerCss),
                                            "text/html",
                                            "UTF-8",
                                            null,
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                                onRelease = { view -> view.destroy() },
                            )
                        }
                    }
                }

                is HtmlReaderState.Error -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = s.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = { viewModel.dispatch(HtmlReaderIntent.Retry) }) {
                        Text("重试")
                    }
                }
            }
        }
    }
}

/** 文本模式：直接显示 HTML 原文（去掉标签前先简单处理），保证任何环境都能阅读 */
@Composable
private fun PlainTextContent(content: String, scrollState: ScrollState) {
    val text = remember(content) {
        content
            .replace(Regex("""(?is)<script[^>]*>.*?</script>"""), "")
            .replace(Regex("""(?is)<style[^>]*>.*?</style>"""), "")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}
