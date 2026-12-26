package com.example.mviapp.core.folder

import com.example.mviapp.core.storage.StringStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文章分类仓库回归：文件夹增删改、文章加入/移出/批量同步、损坏保护。
 * 直接用内存 [StringStore]，不依赖 Android Context。
 */
class ArticleFolderRepositoryTest {

    private class InMemoryStringStore : StringStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String): String? = map[key]
        override fun put(key: String, value: String) {
            map[key] = value
        }
    }

    private fun repository(store: InMemoryStringStore = InMemoryStringStore()) =
        ArticleFolderStoreRepository(store)

    @Test
    fun `createFolder trims name and rejects blank or duplicate`() = runTest {
        val repo = repository()

        assertNull(repo.createFolder("   "))
        val tech = repo.createFolder(" 技术 ")!!
        assertNotNull(tech)
        assertEquals("技术", tech.name)
        assertNull(repo.createFolder("技术"))

        val study = repo.createFolder("学习")!!
        assertEquals(listOf("技术", "学习"), repo.getFolders().map { it.name })
        assertTrue(tech.id != study.id)
    }

    @Test
    fun `setArticleFolders adds to multiple folders and removes without duplicates`() = runTest {
        val repo = repository()
        val a = repo.createFolder("A")!!
        val b = repo.createFolder("B")!!

        repo.setArticleFolders("md/README.md", "自述", setOf(a.id, b.id))
        repo.setArticleFolders("md/README.md", "自述", setOf(a.id, b.id))
        assertEquals(1, repo.getFolders().first { it.id == a.id }.items.size)
        assertEquals(1, repo.getFolders().first { it.id == b.id }.items.size)

        repo.setArticleFolders("md/README.md", "自述", setOf(b.id))
        val folders = repo.getFolders()
        assertTrue(folders.first { it.id == a.id }.items.isEmpty())
        assertEquals("md/README.md", folders.first { it.id == b.id }.items.single().source)
        assertEquals("自述", folders.first { it.id == b.id }.items.single().title)
    }

    @Test
    fun `renameFolder renameArticle removeArticle and deleteFolder`() = runTest {
        val repo = repository()
        val a = repo.createFolder("A")!!
        val b = repo.createFolder("B")!!
        repo.setArticleFolders("content://1", "原文", setOf(a.id, b.id))

        assertFalse(repo.renameFolder(a.id, "  "))
        assertTrue(repo.renameFolder(a.id, " 编程 "))
        repo.renameArticle("content://1", "新标题")
        assertEquals("编程", repo.getFolders().first { it.id == a.id }.name)
        assertEquals(
            "新标题",
            repo.getFolders().first { it.id == b.id }.items.single().title,
        )

        repo.removeArticle(a.id, "content://1")
        assertTrue(repo.getFolders().first { it.id == a.id }.items.isEmpty())

        repo.deleteFolder(b.id)
        assertEquals(listOf("编程"), repo.getFolders().map { it.name })
    }

    @Test
    fun `corrupted json refuses writes so raw data is preserved`() = runTest {
        val store = InMemoryStringStore().apply { put("folders", "{not json") }
        val repo = repository(store)

        assertTrue(repo.getFolders().isEmpty())
        try {
            repo.createFolder("新文件夹")
        } catch (_: IllegalStateException) {
            // 预期：损坏时拒绝写入
        }
        assertEquals("{not json", store.map["folders"])
    }
}
