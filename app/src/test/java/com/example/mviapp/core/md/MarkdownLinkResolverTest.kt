package com.example.mviapp.core.md

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownLinkResolverTest {

    @Test
    fun `relative link in bundled asset resolves inside md directory`() {
        val link = MarkdownLinkResolver.resolve("architecture.md", "md/README.md")

        assertEquals(MarkdownLink.Document("md/architecture.md"), link)
    }

    @Test
    fun `parent directory segments are normalized`() {
        val link = MarkdownLinkResolver.resolve("../guide/intro.md", "md/navigation.md")

        assertEquals(MarkdownLink.Document("guide/intro.md"), link)
    }

    @Test
    fun `path escaping assets root is rejected`() {
        val link = MarkdownLinkResolver.resolve("../../secret.txt", "md/README.md")

        assertTrue(link is MarkdownLink.Unsupported)
    }

    @Test
    fun `http and https links open in app browser`() {
        assertEquals(
            MarkdownLink.Web("https://developer.android.com/develop/ui/compose"),
            MarkdownLinkResolver.resolve(
                "https://developer.android.com/develop/ui/compose",
                "md/compose.md",
            ),
        )
        assertEquals(
            MarkdownLink.Web("http://example.com"),
            MarkdownLinkResolver.resolve("http://example.com", "md/README.md"),
        )
    }

    @Test
    fun `www prefix gets https scheme`() {
        val link = MarkdownLinkResolver.resolve("www.example.com/docs", "md/README.md")

        assertEquals(MarkdownLink.Web("https://www.example.com/docs"), link)
    }

    @Test
    fun `optional title and angle brackets are stripped`() {
        assertEquals(
            MarkdownLink.Web("https://example.com/a"),
            MarkdownLinkResolver.resolve("<https://example.com/a> \"标题\"", "md/README.md"),
        )
        assertEquals(
            MarkdownLink.Document("md/b.md"),
            MarkdownLinkResolver.resolve("b.md '说明'", "md/a.md"),
        )
    }

    @Test
    fun `heading anchor is slugified`() {
        val link = MarkdownLinkResolver.resolve("#功能 特性", "md/README.md")

        assertEquals(MarkdownLink.Anchor("功能-特性"), link)
    }

    @Test
    fun `cross document fragment opens target document`() {
        val link = MarkdownLinkResolver.resolve("architecture.md#设计", "md/README.md")

        assertEquals(MarkdownLink.Document("md/architecture.md"), link)
    }

    @Test
    fun `mail and tel links are delegated to other apps`() {
        assertEquals(
            MarkdownLink.External("mailto:a@example.com"),
            MarkdownLinkResolver.resolve("mailto:a@example.com", "md/README.md"),
        )
        assertEquals(
            MarkdownLink.External("tel:10086"),
            MarkdownLinkResolver.resolve("tel:10086", "md/README.md"),
        )
    }

    @Test
    fun `dangerous schemes are rejected`() {
        val link = MarkdownLinkResolver.resolve("javascript:alert(1)", "md/README.md")

        assertTrue(link is MarkdownLink.Unsupported)
    }

    @Test
    fun `absolute local path resolves against its parent directory`() {
        val base = "/storage/emulated/0/Documents/book/a.md"
        val link = MarkdownLinkResolver.resolve("b.md", base)

        assertEquals(MarkdownLink.Document("/storage/emulated/0/Documents/book/b.md"), link)
    }

    @Test
    fun `file scheme base keeps the scheme`() {
        val base = "file:///storage/emulated/0/book/a.md"
        val link = MarkdownLinkResolver.resolve("b.md", base)

        assertEquals(MarkdownLink.Document("file:///storage/emulated/0/book/b.md"), link)
    }

    @Test
    fun `absolute content uri is used as is`() {
        val uri = "content://com.example.provider/document/42"

        assertEquals(MarkdownLink.Document(uri), MarkdownLinkResolver.resolve(uri, "md/README.md"))
    }

    @Test
    fun `relative link next to a SAF document uri resolves to sibling`() {
        val base = "content://com.android.externalstorage.documents/document/" +
            "primary%3ABooks%2Fnovel.md"

        val link = MarkdownLinkResolver.resolve("chapter2.md", base)

        assertEquals(
            MarkdownLink.Document(
                "content://com.android.externalstorage.documents/document/" +
                    "primary%3ABooks%2Fchapter2.md",
            ),
            link,
        )
    }

    @Test
    fun `SAF uri without directory info cannot resolve a relative link`() {
        val base = "content://com.example.provider/document/42"

        val link = MarkdownLinkResolver.resolve("chapter2.md", base)

        assertTrue(link is MarkdownLink.Unsupported)
    }

    @Test
    fun `chinese sibling filename is percent encoded as utf8`() {
        val base = "content://com.android.externalstorage.documents/document/" +
            "primary%3ABooks%2Fnovel.md"

        val link = MarkdownLinkResolver.resolve("第二章.md", base)

        assertEquals(
            MarkdownLink.Document(
                "content://com.android.externalstorage.documents/document/" +
                    "primary%3ABooks%2F%E7%AC%AC%E4%BA%8C%E7%AB%A0.md",
            ),
            link,
        )
    }

    @Test
    fun `empty link is rejected`() {
        assertTrue(MarkdownLinkResolver.resolve("  ", "md/README.md") is MarkdownLink.Unsupported)
    }

    @Test
    fun `document link derives a display title from its path`() {
        assertEquals("architecture", MarkdownLink.Document("md/architecture.md").displayTitle())
        assertEquals("第二章", MarkdownLink.Document("/sdcard/Books/第二章.md").displayTitle())
        assertEquals("README", MarkdownLink.Document("README").displayTitle())
        assertEquals(
            "chapter2",
            MarkdownLink.Document(
                "content://com.android.externalstorage.documents/document/" +
                    "primary%3ABooks%2Fchapter2.md",
            ).displayTitle(),
        )
    }
}
