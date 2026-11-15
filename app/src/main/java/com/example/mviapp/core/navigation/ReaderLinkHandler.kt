package com.example.mviapp.core.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import com.example.mviapp.core.md.MarkdownLink

/**
 * 所有阅读页共用的链接打开器。
 *
 * 之前只有 Markdown 阅读页在 AppNavHost 里内联了一份分发逻辑，HTML/EPUB 的 WebView
 * 点击链接会直接在阅读页内导航。统一到这里后，三个阅读页的链接行为一致，
 * 且 Unsupported（危险协议、越界路径）也只在一处给出提示。
 *
 * 锚点由各阅读页在本页消化，不会派发到这里。
 */
@Composable
fun rememberReaderLinkOpener(navController: NavHostController): (MarkdownLink) -> Unit {
    val context = LocalContext.current
    return remember(navController, context) {
        { link -> openReaderLink(context, navController, link) }
    }
}

fun openReaderLink(
    context: Context,
    navController: NavHostController,
    link: MarkdownLink,
) {
    when (link) {
        is MarkdownLink.Web -> navController.navigate(Screen.Browser.buildRoute(link.url)) {
            launchSingleTop = true
        }

        // 文档类链接复用阅读页路由，路由内部会按扩展名 / MIME 分流
        is MarkdownLink.Document -> navController.navigate(
            Screen.Reader.buildRoute(link.path, link.displayTitle())
        )

        is MarkdownLink.External -> {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link.uri))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure {
                Toast.makeText(context, "没有可处理该链接的应用", Toast.LENGTH_SHORT).show()
            }
        }

        is MarkdownLink.Unsupported ->
            Toast.makeText(context, link.reason, Toast.LENGTH_SHORT).show()

        // 锚点由阅读页内部处理
        is MarkdownLink.Anchor -> Unit
    }
}
