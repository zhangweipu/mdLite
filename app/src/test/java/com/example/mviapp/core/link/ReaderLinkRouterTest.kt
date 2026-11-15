package com.example.mviapp.core.link

import com.example.mviapp.core.md.MarkdownLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLinkRouterTest {

    private val base = ReaderLinkRouter.DOCUMENT_BASE_URL

    @Test
    fun `relative document under placeholder base resolves against current file`() {
        val link = ReaderLinkRouter.resolveClick(base + "architecture.md", "md/README.md")

        assertTrue(link is ReaderLink.Open)
        assertEquals(
            "md/architecture.md",
            ((link as ReaderLink.Open).target as MarkdownLink.Document).path,
        )
    }

    @Test
    fun `relative document keeps local absolute parent`() {
        val link = ReaderLinkRouter.resolveClick(base + "b.html", "/sdcard/docs/a.html")

        assertTrue(link is ReaderLink.Open)
        assertEquals(
            "/sdcard/docs/b.html",
            ((link as ReaderLink.Open).target as MarkdownLink.Document).path,
        )
    }

    @Test
    fun `placeholder base fragment becomes in page anchor`() {
        val link = ReaderLinkRouter.resolveClick(base + "#%E4%B8%AD%E6%96%87", "md/README.md")

        assertEquals(ReaderLink.Fragment("中文"), link)
    }

    @Test
    fun `bare fragment becomes in page anchor`() {
        assertEquals(
            ReaderLink.Fragment("section-2"),
            ReaderLinkRouter.resolveClick("#section-2", "md/README.md"),
        )
    }

    @Test
    fun `external web link is routed to browser`() {
        val link = ReaderLinkRouter.resolveClick("https://example.com/a?b=1", "md/README.md")

        assertTrue(link is ReaderLink.Open)
        assertEquals(
            "https://example.com/a?b=1",
            ((link as ReaderLink.Open).target as MarkdownLink.Web).url,
        )
    }

    @Test
    fun `www link gets https prefix`() {
        val link = ReaderLinkRouter.resolveClick(base + "www.example.com", "md/README.md")

        assertTrue(link is ReaderLink.Open)
        assertEquals(
            "https://www.example.com",
            ((link as ReaderLink.Open).target as MarkdownLink.Web).url,
        )
    }

    @Test
    fun `dangerous schemes are rejected instead of executed`() {
        listOf("javascript:alert(1)", "data:text/html,<script>1</script>").forEach { url ->
            val link = ReaderLinkRouter.resolveClick(url, "md/README.md")
            assertTrue("$url 应被拒绝", link is ReaderLink.Open)
            assertTrue((link as ReaderLink.Open).target is MarkdownLink.Unsupported)
        }
    }

    @Test
    fun `mailto is delegated to system apps`() {
        val link = ReaderLinkRouter.resolveClick("mailto:a@b.com", "md/README.md")

        assertTrue(link is ReaderLink.Open)
        assertEquals(
            "mailto:a@b.com",
            ((link as ReaderLink.Open).target as MarkdownLink.External).uri,
        )
    }

    @Test
    fun `empty link is rejected`() {
        val link = ReaderLinkRouter.resolveClick("  ", "md/README.md")
        assertTrue((link as ReaderLink.Open).target is MarkdownLink.Unsupported)
    }

    @Test
    fun `anchor script escapes quotes backslashes and markup`() {
        val script = ReaderLinkRouter.anchorScrollScript("a'b\\c</script>")

        assertTrue(script.contains("\\'"))
        assertTrue(script.contains("\\\\"))
        assertTrue(script.contains("\\u003c"))
        assertFalse(script.contains("</script>"))
        assertTrue(script.contains("getElementById"))
        assertTrue(script.contains("getElementsByName"))
    }

    @Test
    fun `book relative href strips file base`() {
        val baseUrl = "file:///data/cache/epub/1/OEBPS/Text/"
        assertEquals(
            "chapter2.xhtml#p1",
            ReaderLinkRouter.bookRelativeHref(
                baseUrl + "chapter2.xhtml#p1",
                baseUrl,
                "OEBPS/Text/chapter1.xhtml",
            ),
        )
    }

    @Test
    fun `book relative href falls back to file name outside base`() {
        assertEquals(
            "chapter9.xhtml",
            ReaderLinkRouter.bookRelativeHref(
                "file:///data/cache/epub/1/OEBPS/Other/chapter9.xhtml",
                "file:///data/cache/epub/1/OEBPS/Text/",
                "OEBPS/Text/chapter1.xhtml",
            ),
        )
    }

    @Test
    fun `external urls are not book relative`() {
        assertEquals(
            null,
            ReaderLinkRouter.bookRelativeHref(
                "https://example.com/x",
                "file:///data/cache/epub/1/OEBPS/Text/",
                "OEBPS/Text/chapter1.xhtml",
            ),
        )
        assertEquals(
            "#note1",
            ReaderLinkRouter.bookRelativeHref(
                "#note1",
                "file:///data/cache/epub/1/OEBPS/Text/",
                "OEBPS/Text/chapter1.xhtml",
            ),
        )
    }

    @Test
    fun `external scheme detection`() {
        assertTrue(ReaderLinkRouter.isExternalScheme("https://a"))
        assertTrue(ReaderLinkRouter.isExternalScheme("javascript:alert(1)"))
        assertFalse(ReaderLinkRouter.isExternalScheme("file:///a/b.xhtml"))
        assertFalse(ReaderLinkRouter.isExternalScheme("chapter2.xhtml"))
    }
}
