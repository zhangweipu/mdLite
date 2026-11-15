package com.example.mviapp.core.epub

import com.example.mviapp.core.md.MarkdownLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubLinkResolverTest {

    private val chapters = listOf(
        "OEBPS/Text/chapter1.xhtml",
        "OEBPS/Text/chapter2.xhtml",
        "OEBPS/Text/chapter3.xhtml",
    )
    private val current = chapters[0]

    @Test
    fun `relative chapter href maps to spine index`() {
        val link = EpubLinkResolver.resolve("../Text/chapter2.xhtml", current, chapters)

        assertEquals(EpubLink.Chapter(1), link)
    }

    @Test
    fun `same chapter filename maps to spine index`() {
        assertEquals(
            EpubLink.Chapter(2),
            EpubLinkResolver.resolve("chapter3.xhtml", current, chapters),
        )
    }

    @Test
    fun `bare fragment stays in current chapter`() {
        assertEquals(
            EpubLink.Fragment("note1"),
            EpubLinkResolver.resolve("#note1", current, chapters),
        )
    }

    @Test
    fun `same chapter href with fragment stays in page`() {
        assertEquals(
            EpubLink.Fragment("note1"),
            EpubLinkResolver.resolve("chapter1.xhtml#note1", current, chapters),
        )
    }

    @Test
    fun `cross chapter fragment opens target chapter and ignores fragment`() {
        assertEquals(
            EpubLink.Chapter(1),
            EpubLinkResolver.resolve("chapter2.xhtml#p2", current, chapters),
        )
    }

    @Test
    fun `percent encoded href is decoded before matching`() {
        assertEquals(
            EpubLink.Chapter(1),
            EpubLinkResolver.resolve("chapter2%2Exhtml", current, chapters),
        )
    }

    @Test
    fun `unique filename match recovers when directory is lost`() {
        assertEquals(
            EpubLink.Chapter(2),
            EpubLinkResolver.resolve("../Other/chapter3.xhtml", current, chapters),
        )
    }

    @Test
    fun `web link is delegated to shared dispatcher`() {
        val link = EpubLinkResolver.resolve("https://example.com/book", current, chapters)

        assertTrue(link is EpubLink.Outside)
        assertEquals(
            "https://example.com/book",
            ((link as EpubLink.Outside).link as MarkdownLink.Web).url,
        )
    }

    @Test
    fun `mailto is delegated to system apps`() {
        val link = EpubLinkResolver.resolve("mailto:author@book.com", current, chapters)

        assertTrue(link is EpubLink.Outside)
        assertTrue((link as EpubLink.Outside).link is MarkdownLink.External)
    }

    @Test
    fun `dangerous scheme is rejected`() {
        val link = EpubLinkResolver.resolve("javascript:alert(1)", current, chapters)

        assertTrue(link is EpubLink.Outside)
        assertTrue((link as EpubLink.Outside).link is MarkdownLink.Unsupported)
    }

    @Test
    fun `missing chapter never falls through to raw xhtml`() {
        val link = EpubLinkResolver.resolve("chapter99.xhtml", current, chapters)

        assertTrue(link is EpubLink.Missing)
        assertTrue((link as EpubLink.Missing).reason.contains("没有对应章节"))
    }

    @Test
    fun `empty link is rejected`() {
        assertTrue(EpubLinkResolver.resolve("  ", current, chapters) is EpubLink.Missing)
        assertTrue(EpubLinkResolver.resolve("#", current, chapters) is EpubLink.Missing)
    }
}
