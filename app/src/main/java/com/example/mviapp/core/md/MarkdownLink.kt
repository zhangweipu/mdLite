package com.example.mviapp.core.md

import com.example.mviapp.core.common.documentName
import com.example.mviapp.core.common.percentDecode

/**
 * Markdown 链接经 [MarkdownLinkResolver] 归一化后的目标类型。
 *
 * 渲染层只负责把「原始 url 字符串」交出来，具体是打开网页、打开另一篇文档、
 * 页内跳转还是交给系统其他应用，全部由这里判定，UI 与导航层不再各自解析字符串。
 */
sealed interface MarkdownLink {

    /** http/https 网页，交给应用内浏览器页面 */
    data class Web(val url: String) : MarkdownLink

    /** 另一篇文档：assets 相对路径、本地绝对路径、file:// 或 content:// URI */
    data class Document(val path: String) : MarkdownLink {
        /**
         * 打开跨文档链接时的顶栏标题。复用 [documentName] 处理 SAF URI 与百分号编码，
         * 再去掉扩展名，导航层不必自己解析路径字符串。
         */
        fun displayTitle(): String {
            val name = path.documentName()
            return name.substringBeforeLast('.').ifBlank { name }.ifBlank { path }
        }
    }

    /** 当前文档内的标题锚点（#xxx），由阅读页滚动到对应块 */
    data class Anchor(val slug: String) : MarkdownLink

    /** mailto:/tel: 等需要交给系统其他应用处理的链接 */
    data class External(val uri: String) : MarkdownLink

    /** 无法安全处理的目标（危险协议、越界的 assets 路径等） */
    data class Unsupported(val reason: String) : MarkdownLink
}

/**
 * Markdown 链接解析器（纯 Kotlin，不依赖 Android 框架，便于 JVM 单测）。
 *
 * 需要处理三类来源的链接：
 * - 内置文档：`assets/md/README.md` 里的 `[架构](architecture.md)`
 * - 本地文件：普通绝对路径、`file://`，以及 SAF 返回的 `content://...`
 * - 网络：`https://...`、裸 URL、`www.` 开头
 *
 * 安全约束：`javascript:` / `data:` 等协议一律拒绝；内置 assets 文档的相对链接
 * 归一化后不允许跳出 assets 根目录，避免文档诱导读取应用打包的其他资源。
 */
object MarkdownLinkResolver {

    private val SCHEME = Regex("""^([a-zA-Z][a-zA-Z0-9+.\-]*):""")
    private val DANGEROUS_SCHEMES = setOf("javascript", "data", "vbscript", "about", "blob")
    private const val HEX = "0123456789ABCDEF"

    /**
     * @param rawUrl          Markdown 里书写的原始目标，可能带尖括号或可选标题
     * @param currentFilePath 当前文档路径（用于解析相对链接）
     */
    fun resolve(rawUrl: String, currentFilePath: String): MarkdownLink {
        val url = cleanUrl(rawUrl)
        if (url.isEmpty()) return MarkdownLink.Unsupported("链接为空")

        if (url.startsWith("#")) {
            val slug = slugify(url.drop(1).percentDecode())
            return if (slug.isEmpty()) {
                MarkdownLink.Unsupported("锚点为空")
            } else {
                MarkdownLink.Anchor(slug)
            }
        }

        val scheme = SCHEME.find(url)?.groupValues?.get(1)?.lowercase()
        if (scheme != null) {
            return when {
                scheme == "http" || scheme == "https" -> MarkdownLink.Web(url)
                scheme in DANGEROUS_SCHEMES ->
                    MarkdownLink.Unsupported("不支持的链接协议：$scheme")
                scheme == "file" || scheme == "content" -> MarkdownLink.Document(url)
                else -> MarkdownLink.External(url)
            }
        }
        if (url.startsWith("www.", ignoreCase = true)) {
            return MarkdownLink.Web("https://$url")
        }

        // 跨文档锚点（other.md#section）暂只打开目标文档，忽略其中的 fragment；
        // 查询串同样不参与本地路径解析。
        val path = url.substringBefore('#').substringBefore('?')
        if (path.isBlank()) return MarkdownLink.Unsupported("链接目标为空")
        return resolveDocument(path, currentFilePath)
    }

    /** GitHub 风格标题 slug：小写、空白转连字符、丢弃标点，中文标题保留 */
    fun slugify(text: String): String {
        val out = StringBuilder()
        var pendingDash = false
        for (ch in text.trim().lowercase()) {
            when {
                ch.isLetterOrDigit() || ch == '_' -> {
                    out.append(ch)
                    pendingDash = false
                }
                ch.isWhitespace() || ch == '-' -> {
                    if (!pendingDash && out.isNotEmpty()) {
                        out.append('-')
                        pendingDash = true
                    }
                }
                else -> Unit // 丢弃标点
            }
        }
        return out.toString().trimEnd('-')
    }

    /** 去掉尖括号与可选的链接标题： `[x](<url> "title")` → `url`（幂等，解析层与 resolver 共用） */
    fun cleanUrl(raw: String): String {
        var url = raw.trim()
        // 先去掉可选的链接标题，再剥尖括号：<url> "title" 两种写法都要支持
        val space = url.indexOfFirst { it.isWhitespace() }
        if (space > 0) {
            val rest = url.substring(space).trimStart()
            if (rest.startsWith('"') || rest.startsWith('\'') || rest.startsWith('(')) {
                url = url.substring(0, space).trimEnd()
            }
        }
        if (url.startsWith("<") && url.endsWith(">")) {
            url = url.removePrefix("<").removeSuffix(">").trim()
        }
        return url
    }

    private fun resolveDocument(path: String, base: String): MarkdownLink {
        if (path.startsWith("/")) {
            return MarkdownLink.Document(normalizePath(path))
        }
        if (base.startsWith("content://", ignoreCase = true)) {
            val sibling = contentSibling(base, path)
            return if (sibling == null) {
                MarkdownLink.Unsupported("无法解析该本地文档的同级链接")
            } else {
                MarkdownLink.Document(sibling)
            }
        }

        val isFileScheme = base.startsWith("file://")
        val basePath = if (isFileScheme) base.removePrefix("file://") else base
        val isAbsoluteBase = basePath.startsWith("/")
        val parent = basePath.substringBeforeLast('/', "")
        val combined = if (parent.isEmpty()) path else "$parent/$path"
        val normalized = normalizePath(combined)
        if (isFileScheme) return MarkdownLink.Document("file://$normalized")

        // 只有内置文档（assets 相对路径）才需要限制在 assets 根目录内；
        // 本地绝对路径的 base 本来就允许 ../ 在用户目录树中导航。
        if (!isAbsoluteBase &&
            (normalized.isBlank() || normalized.startsWith("/") ||
                normalized == ".." || normalized.startsWith("../"))
        ) {
            return MarkdownLink.Unsupported("链接指向内置文档目录之外的文件")
        }
        return MarkdownLink.Document(normalized)
    }

    /**
     * SAF document URI 的同级文件解析。
     *
     * `content://.../document/primary%3ABooks%2Fnovel.md` 的最后一段其实是
     * 编码后的「目录 + 文件名」，把文件名替换成相对链接再编码回去即可。
     * 只返回数字 ID、没有目录信息的 provider 无法推导，返回 null。
     */
    private fun contentSibling(base: String, relative: String): String? {
        val schemeEnd = base.indexOf("://")
        if (schemeEnd < 0) return null
        val lastSlash = base.lastIndexOf('/')
        if (lastSlash <= schemeEnd + 2) return null
        val prefix = base.substring(0, lastSlash + 1)
        val segment = base.substring(lastSlash + 1)
            .substringBefore('?')
            .substringBefore('#')
        if (segment.isEmpty()) return null
        val decoded = segment.percentDecode()
        val slash = decoded.lastIndexOf('/')
        if (slash < 0) return null
        val target = normalizePath(decoded.substring(0, slash + 1) + relative)
        if (target.isBlank() || target == ".." || target.startsWith("../")) return null
        return prefix + target.percentEncode()
    }

    /** 归一化 `.` 与 `..`，绝对路径保留开头的 `/` */
    private fun normalizePath(path: String): String {
        val absolute = path.startsWith("/")
        val segments = ArrayDeque<String>()
        path.split('/').forEach { part ->
            when {
                part.isEmpty() || part == "." -> Unit
                part == ".." -> {
                    if (segments.isNotEmpty() && segments.last() != "..") {
                        segments.removeLast()
                    } else if (!absolute) {
                        segments.addLast("..")
                    }
                }
                else -> segments.addLast(part)
            }
        }
        val joined = segments.joinToString("/")
        return if (absolute) "/$joined" else joined
    }

    /** UTF-8 百分号编码，`:` 与 `/` 也编码（与 SAF document URI 的写法一致） */
    private fun String.percentEncode(): String {
        val out = StringBuilder(length)
        for (byte in toByteArray(Charsets.UTF_8)) {
            val value = byte.toInt() and 0xFF
            val ch = value.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
                ch == '-' || ch == '.' || ch == '_' || ch == '~'
            ) {
                out.append(ch)
            } else {
                out.append('%')
                    .append(HEX[(value ushr 4) and 0xF])
                    .append(HEX[value and 0xF])
            }
        }
        return out.toString()
    }
}
