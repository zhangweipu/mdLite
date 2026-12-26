package com.example.mviapp.core.download

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网页文件链接解析、后缀统计与同名过滤回归。
 */
class WebPageFileScannerTest {

    private val candidates = listOf(
        WebFileCandidate("https://example.com/files/a.epub", "a.epub", "epub"),
        WebFileCandidate("https://example.com/files/b.EPUB", "b.EPUB", "EPUB"),
        WebFileCandidate("https://example.com/files/a.md", "a.md", "md"),
        WebFileCandidate("https://example.com/files/c.md", "c.md", "md"),
        WebFileCandidate("https://example.com/files/d.pdf", "d.pdf", "pdf"),
        WebFileCandidate("https://example.com/files/a.epub?utm=1", "a.epub", "epub"),
        WebFileCandidate("https://example.com/files/2026-12-26-android%E9%9D%A2%E8%AF%95%E9%A2%98.epub", "2026-12-26-android面试题.epub", "epub"),
    )

    @Test
    fun `parse decodes evaluateJavascript double encoded string`() {
        val rawJson = Json.encodeToString(ListSerializer(WebFileCandidate.serializer()), candidates)
        // WebView.evaluateJavascript 把 JS 字符串返回值再做一次 JSON 编码
        val evaluateResult = Json.encodeToString(String.serializer(), rawJson)

        assertEquals(candidates, WebPageFileScanner.parse(evaluateResult))
        assertEquals(candidates, WebPageFileScanner.parse(rawJson))
    }

    @Test
    fun `parse returns empty list for null or malformed results`() {
        assertTrue(WebPageFileScanner.parse(null).isEmpty())
        assertTrue(WebPageFileScanner.parse("").isEmpty())
        assertTrue(WebPageFileScanner.parse("null").isEmpty())
        assertTrue(WebPageFileScanner.parse("not json").isEmpty())
        assertEquals(emptyList<WebFileCandidate>(), WebPageFileScanner.parse("\"[]\""))
    }

    @Test
    fun `extensionCounts sorts by count descending then name`() {
        assertEquals(
            listOf(ExtensionCount("epub", 4), ExtensionCount("md", 2), ExtensionCount("pdf", 1)),
            WebPageFileScanner.extensionCounts(candidates),
        )
    }

    @Test
    fun `filter applies extension allowlist and downloads deduplication case insensitively`() {
        val result = WebPageFileScanner.filter(
            candidates = candidates,
            allowedExtensions = setOf("EPUB", "md"),
            alreadyDownloadedNames = setOf("A.EPUB", "已下载.md"),
        )

        assertEquals(listOf("b.EPUB", "a.md", "c.md", "2026-12-26-android面试题.epub"), result.available.map { it.name })
        assertEquals(1, result.skippedByExtension)
        assertEquals(2, result.skippedByDuplicate)
    }

    @Test
    fun `filter deduplicates repeated names inside the same page`() {
        val repeated = listOf(
            WebFileCandidate("https://example.com/1/a.epub", "a.epub", "epub"),
            WebFileCandidate("https://example.com/2/a.epub", "a.epub", "epub"),
        )
        val result = WebPageFileScanner.filter(repeated, setOf("epub"), emptySet())

        assertEquals(1, result.available.size)
        assertEquals(1, result.skippedByDuplicate)
    }
}
