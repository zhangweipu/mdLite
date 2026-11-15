package com.example.mviapp.core.link

import com.example.mviapp.core.common.percentDecode
import com.example.mviapp.core.md.MarkdownLink
import com.example.mviapp.core.md.MarkdownLinkResolver

/**
 * WebView 里点击 `<a>` 之后归一化出的目标。
 *
 * [Fragment] 是当前文档内的锚点，由阅读页自己定位；[Open] 复用 Markdown 阅读页的
 * [MarkdownLink] 分流结果，保证「网页走内部浏览器 / 文档走阅读页 / mailto 走系统 /
 * 危险协议被拒绝」在三个阅读页里完全一致。
 */
sealed interface ReaderLink {
    /** 当前文档内的锚点 id（HTML 的 id / name，不是 Markdown 的 slug） */
    data class Fragment(val id: String) : ReaderLink

    /** 需要离开当前文档的目标 */
    data class Open(val target: MarkdownLink) : ReaderLink
}

/**
 * 阅读页 WebView 的链接归一化工具（纯 Kotlin，不依赖 Android 框架，便于 JVM 单测）。
 *
 * 两个阅读页的 base 完全不同：
 * - HTML 页用 [DOCUMENT_BASE_URL] 作为 `loadDataWithBaseURL` 的虚拟 base，让相对 href
 *   能被 WebView 解析成可拦截的绝对 URL，而不会真的发起网络请求（`.invalid` 是保留域）；
 * - EPUB 页的 base 是解压缓存目录的真实 `file://` URL，书内 href 需要还原成
 *   ZIP 内相对路径后才能映射到章节索引。
 */
object ReaderLinkRouter {

    /**
     * HTML 阅读页的虚拟 base。
     *
     * 原来传 `null` 时 WebView 用 `about:blank` 作基准，相对链接无法解析成有效 URL，
     * 点击往往什么也不发生。换成固定的 `.invalid` 域名后，相对 href 会变成
     * `https://mdlite.invalid/next.html`，在 [resolveClick] 里剥掉前缀即可还原。
     * 所有导航都在 `shouldOverrideUrlLoading` 里被拦截，请求不会真的发出去。
     */
    const val DOCUMENT_BASE_URL = "https://mdlite.invalid/"

    private val SCHEME = Regex("""^([a-zA-Z][a-zA-Z0-9+.\-]*):""")

    /**
     * 把 WebView 回调的 URL 变成可分流目标。
     *
     * @param rawUrl          WebView 给出的绝对 URL（也可能是 `#frag` 或相对路径）
     * @param currentFilePath 当前文档路径，用于解析相对链接的同级文件
     */
    fun resolveClick(rawUrl: String, currentFilePath: String): ReaderLink {
        val url = rawUrl.trim()
        if (url.isEmpty()) return ReaderLink.Open(MarkdownLink.Unsupported("链接为空"))

        if (url.startsWith(DOCUMENT_BASE_URL, ignoreCase = true)) {
            val rest = url.substring(DOCUMENT_BASE_URL.length)
            if (rest.startsWith("#")) return fragment(rest.drop(1))
            if (rest.isBlank()) return ReaderLink.Open(MarkdownLink.Unsupported("链接为空"))
            // 相对 href 以当前文档为基准：内置 assets 文档限制不跳出根目录，
            // SAF content URI 会推导同级文件，与 Markdown 阅读页行为一致。
            return ReaderLink.Open(MarkdownLinkResolver.resolve(rest, currentFilePath))
        }
        if (url.startsWith("#")) return fragment(url.drop(1))
        return ReaderLink.Open(MarkdownLinkResolver.resolve(url, currentFilePath))
    }

    /** 是否带「非书内」协议：http/https/mailto/javascript/data 等 */
    fun isExternalScheme(rawUrl: String): Boolean {
        val scheme = SCHEME.find(rawUrl.trim())?.groupValues?.get(1)?.lowercase()
            ?: return false
        return scheme != "file" && scheme != "content"
    }

    /**
     * EPUB 章节里点击 `<a>` 时，把 WebView 回调的绝对 URL 还原成书内相对 href。
     * 返回 null 表示这不是书内链接，应交给 [resolveClick] 分流。
     */
    fun bookRelativeHref(rawUrl: String, baseUrl: String?, currentChapterPath: String): String? {
        val url = rawUrl.trim()
        if (url.isEmpty()) return null
        if (url.startsWith("#")) return url
        if (isExternalScheme(url)) return null

        // 少数 WebView 版本会直接回调未拼 base 的相对路径
        if (!url.startsWith("file://", ignoreCase = true)) return url

        val base = baseUrl ?: "file:///android_asset/"
        if (!url.startsWith(base, ignoreCase = true)) {
            // Chromium 已消解 `..` 时路径可能越出章节目录；只保留文件名，
            // 由 EpubLinkResolver 在全书范围内做唯一同名兜底匹配。
            return url.substringAfterLast('/')
        }
        val rest = url.substring(base.length)
        return rest.ifEmpty { currentChapterPath.substringAfterLast('/') }
    }

    /**
     * 生成滚动到锚点的 JavaScript。
     *
     * `id` 来自文档里的 href，可能含引号或 `</script>` 片段，必须逐字符转义，
     * 否则点击一个恶意锚点就等于在页面里注入脚本。返回 `true/false` 便于扩展提示。
     */
    fun anchorScrollScript(fragment: String): String {
        val id = jsStringLiteral(fragment)
        return "(function(){var e=document.getElementById($id)||" +
            "document.getElementsByName($id)[0];" +
            "if(e){e.scrollIntoView({block:'start'});return true;}return false;})();"
    }

    private fun fragment(raw: String): ReaderLink {
        val id = raw.percentDecode()
        return if (id.isEmpty()) {
            ReaderLink.Open(MarkdownLink.Unsupported("锚点为空"))
        } else {
            ReaderLink.Fragment(id)
        }
    }

    /** 单引号 JS 字符串字面量，转义引号、反斜杠、换行与 `<` */
    private fun jsStringLiteral(value: String): String {
        val out = StringBuilder("'")
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '\'' -> out.append("\\'")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '<' -> out.append("\\u003c")
                else -> out.append(ch)
            }
        }
        return out.append("'").toString()
    }
}
