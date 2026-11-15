package com.example.mviapp.core.epub

import com.example.mviapp.core.common.percentDecode
import com.example.mviapp.core.link.ReaderLinkRouter
import com.example.mviapp.core.md.MarkdownLink
import com.example.mviapp.core.md.MarkdownLinkResolver

/** EPUB 正文里 `<a>` 的解析结果 */
sealed interface EpubLink {
    /** 当前章节内的锚点，交给 WebView 原生同文档跳转 */
    data class Fragment(val id: String) : EpubLink

    /** 书内另一章，交给 ViewModel 的 JumpToChapter */
    data class Chapter(val index: Int) : EpubLink

    /** 书外的网页 / 系统协议 / 其它文档，复用统一分流 */
    data class Outside(val link: MarkdownLink) : EpubLink

    /** 书里引用了不存在的章节，不能让 WebView 直接加载缓存里的原始 XHTML */
    data class Missing(val reason: String) : EpubLink
}

/**
 * EPUB 链接解析器（纯 Kotlin）。
 *
 * 书内链接不能按普通文件链接处理：若放任 WebView 加载 `file://.../c2.xhtml`，
 * 用户会看到没有主题样式、没有图片、也不记录阅读进度的裸 XHTML，且退出后
 * 章节状态与磁盘进度完全脱节。这里把 href 映射回 spine 的章节索引。
 *
 * EPUB 的 href 相对的是**当前章节所在目录**，而 [chapterPaths] 是 ZIP 根相对路径，
 * 因此复用 [EpubPaths.resolve] 做目录合并、百分号解码与 `..` 归一化。
 */
object EpubLinkResolver {

    /**
     * @param rawHref            WebView 还原出的书内 href（可带 `#fragment`）
     * @param currentChapterPath 当前章节的 ZIP 根相对路径
     * @param chapterPaths       按阅读顺序排列的全部章节路径
     */
    fun resolve(
        rawHref: String,
        currentChapterPath: String,
        chapterPaths: List<String>,
    ): EpubLink {
        val href = rawHref.trim()
        if (href.isEmpty()) return EpubLink.Missing("链接为空")

        if (ReaderLinkRouter.isExternalScheme(href)) {
            return EpubLink.Outside(MarkdownLinkResolver.resolve(href, ""))
        }
        if (href.startsWith("#")) {
            val id = href.drop(1).percentDecode()
            return if (id.isEmpty()) EpubLink.Missing("锚点为空") else EpubLink.Fragment(id)
        }

        val rawPath = href.substringBefore('#').substringBefore('?')
        val fragment = if (href.contains('#')) {
            href.substringAfter('#').substringBefore('?').percentDecode().ifEmpty { null }
        } else {
            null
        }
        if (rawPath.isBlank()) {
            return fragment?.let { EpubLink.Fragment(it) } ?: EpubLink.Missing("链接目标为空")
        }

        val target = EpubPaths.resolve(EpubPaths.parentDir(currentChapterPath), rawPath)
        if (target.isBlank()) return EpubLink.Missing("链接目标为空")

        val index = findChapter(target, chapterPaths)
        if (index < 0) return EpubLink.Missing("书中没有对应章节")

        // 同章锚点不重灌章节，否则会丢掉当前滚动位置
        if (fragment != null && EpubPaths.matches(target, currentChapterPath)) {
            return EpubLink.Fragment(fragment)
        }
        // 跨章 fragment 与 Markdown 阅读页一致：只打开目标文档，忽略其中的锚点
        return EpubLink.Chapter(index)
    }

    /** 先精确匹配 ZIP 路径；URL 只剩文件名时，全书唯一同名章节才算命中 */
    private fun findChapter(target: String, chapterPaths: List<String>): Int {
        val exact = chapterPaths.indexOfFirst { EpubPaths.matches(it, target) }
        if (exact >= 0) return exact
        val fileName = target.substringAfterLast('/')
        val byName = chapterPaths.indices.filter { index ->
            EpubPaths.matches(chapterPaths[index].substringAfterLast('/'), fileName)
        }
        return byName.singleOrNull() ?: -1
    }
}
