package com.example.mviapp.feature.home

import android.net.Uri
import com.example.mviapp.core.folder.ArticleFolder
import com.example.mviapp.core.folder.ArticleFolderRepository
import com.example.mviapp.core.folder.FolderItem
import com.example.mviapp.core.history.ReadingHistoryRepository
import com.example.mviapp.core.history.ReadingRecord
import com.example.mviapp.core.md.MdFile
import com.example.mviapp.core.md.MdRepository
import com.example.mviapp.core.mvi.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 首页 ViewModel 的主路径回归：加载/失败/刷新/静默刷新、记录增删置顶与重命名、
 * 分类文件夹的创建/重命名/删除、文章加入与移出、以及一次性 Effect 的分发。
 * 仓库全部用内存 fake，不依赖 Android Context。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sampleFiles = listOf(MdFile("README.md", "自述", "简介"))
    private val sampleRecords = listOf(
        ReadingRecord("A", "content://a", readAt = 100L),
        ReadingRecord("B", "content://b", readAt = 200L),
    )

    private class FakeMdRepository : MdRepository {
        var files: List<MdFile> = emptyList()
        var error: Throwable? = null

        override suspend fun getFiles(): List<MdFile> {
            error?.let { throw it }
            return files
        }

        override suspend fun readFile(filePath: String): String = ""
        override suspend fun readUri(uri: Uri): String = ""
    }

    private class FakeHistoryRepository : ReadingHistoryRepository {
        val records = mutableListOf<ReadingRecord>()
        var error: Throwable? = null
        val pinnedCalls = mutableListOf<Pair<String, Boolean>>()
        val removedSources = mutableListOf<String>()
        var cleared = 0
        var renamed: Triple<String, String, String>? = null

        override suspend fun add(title: String, source: String) {}

        override suspend fun rename(source: String, newSource: String, newTitle: String) {
            renamed = Triple(source, newSource, newTitle)
            records.replaceAll { if (it.source == source) it.copy(title = newTitle) else it }
        }

        override suspend fun setPinned(source: String, pinned: Boolean) {
            pinnedCalls += source to pinned
            records.replaceAll { if (it.source == source) it.copy(pinned = pinned) else it }
        }

        override suspend fun isPinned(source: String): Boolean =
            records.firstOrNull { it.source == source }?.pinned ?: false

        override suspend fun remove(source: String) {
            removedSources += source
            records.removeAll { it.source == source }
        }

        override suspend fun clear() {
            cleared++
            records.clear()
        }

        override suspend fun getRecent(limit: Int): List<ReadingRecord> {
            error?.let { throw it }
            return records
                .sortedWith(
                    compareByDescending<ReadingRecord> { it.pinned }
                        .thenByDescending { it.readAt },
                )
                .take(limit)
        }
    }

    private class FakeFolderRepository : ArticleFolderRepository {
        var folders: List<ArticleFolder> = emptyList()
        var error: Throwable? = null
        private var nextId = 1L

        override suspend fun getFolders(): List<ArticleFolder> {
            error?.let { throw it }
            return folders
        }

        override suspend fun createFolder(name: String): ArticleFolder? {
            val trimmed = name.trim()
            if (trimmed.isBlank() || folders.any { it.name == trimmed }) return null
            val folder = ArticleFolder(id = nextId++, name = trimmed, createdAt = nextId)
            folders = folders + folder
            return folder
        }

        override suspend fun renameFolder(id: Long, newName: String): Boolean {
            val trimmed = newName.trim()
            if (trimmed.isBlank()) return false
            var changed = false
            folders = folders.map { folder ->
                if (folder.id == id && folder.name != trimmed) {
                    changed = true
                    folder.copy(name = trimmed)
                } else {
                    folder
                }
            }
            return changed
        }

        override suspend fun deleteFolder(id: Long) {
            folders = folders.filterNot { it.id == id }
        }

        override suspend fun setArticleFolders(source: String, title: String, folderIds: Set<Long>) {
            folders = folders.map { folder ->
                val shouldContain = folder.id in folderIds
                val has = folder.contains(source)
                when {
                    shouldContain && !has -> folder.copy(
                        items = folder.items + FolderItem(source, title),
                    )
                    !shouldContain && has -> folder.copy(
                        items = folder.items.filterNot { it.source == source },
                    )
                    else -> folder
                }
            }
        }

        override suspend fun removeArticle(folderId: Long, source: String) {
            folders = folders.map { folder ->
                if (folder.id == folderId) {
                    folder.copy(items = folder.items.filterNot { it.source == source })
                } else {
                    folder
                }
            }
        }

        override suspend fun renameArticle(source: String, newTitle: String) {
            folders = folders.map { folder ->
                folder.copy(
                    items = folder.items.map { item ->
                        if (item.source == source) item.copy(title = newTitle) else item
                    },
                )
            }
        }
    }

    /** Effect 收集放在 backgroundScope，测试结束自动取消，不会挂住 runTest */
    private fun TestScope.collectEffects(vm: HomeViewModel): MutableList<HomeEffect> {
        val effects = mutableListOf<HomeEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiEffect.collect { effects += it }
        }
        return effects
    }

    private fun TestScope.viewModel(
        md: FakeMdRepository = FakeMdRepository().apply { files = sampleFiles },
        history: FakeHistoryRepository = FakeHistoryRepository().apply {
            records.addAll(sampleRecords)
        },
        folders: FakeFolderRepository = FakeFolderRepository(),
    ): HomeViewModel {
        val vm = HomeViewModel(md, history, folders)
        advanceUntilIdle()
        return vm
    }

    private fun HomeState.success(): HomeState.Success {
        assertTrue("期望 Success，实际是 $this", this is HomeState.Success)
        return this as HomeState.Success
    }

    @Test
    fun `initial load renders document list and recent reads`() = runTest {
        val state = viewModel().uiState.value.success()

        assertEquals(sampleFiles, state.files)
        // 按阅读时间倒序
        assertEquals(listOf("content://b", "content://a"), state.recentReads.map { it.source })
        assertEquals(false, state.isRefreshing)
        assertEquals(HomeViewMode.All, state.viewMode)
        assertNull(state.selectedFolderId)
    }

    @Test
    fun `initial load failure falls into error state`() = runTest {
        val md = FakeMdRepository().apply { error = IllegalStateException("磁盘不可读") }

        val state = viewModel(md = md).uiState.value

        assertEquals(HomeState.Error("磁盘不可读"), state)
    }

    @Test
    fun `retry recovers from error state`() = runTest {
        val md = FakeMdRepository().apply {
            files = sampleFiles
            error = IllegalStateException("boom")
        }
        val vm = viewModel(md = md)
        assertEquals(HomeState.Error("boom"), vm.uiState.value)

        md.error = null
        vm.dispatch(HomeIntent.Retry)
        advanceUntilIdle()

        assertEquals(sampleFiles, vm.uiState.value.success().files)
    }

    @Test
    fun `refresh keeps data and emits a single toast`() = runTest {
        val vm = viewModel()
        val effects = collectEffects(vm)

        vm.dispatch(HomeIntent.Refresh)
        advanceUntilIdle()

        assertEquals(sampleFiles, vm.uiState.value.success().files)
        assertEquals(false, vm.uiState.value.success().isRefreshing)
        assertEquals(listOf(HomeEffect.ShowToast("刷新成功")), effects)
    }

    @Test
    fun `refresh failure does not clear existing data`() = runTest {
        val md = FakeMdRepository().apply { files = sampleFiles }
        val vm = viewModel(md = md)
        val effects = collectEffects(vm)
        md.error = IllegalStateException("刷新失败")

        vm.dispatch(HomeIntent.Refresh)
        advanceUntilIdle()

        assertEquals(sampleFiles, vm.uiState.value.success().files)
        assertEquals(false, vm.uiState.value.success().isRefreshing)
        assertEquals(listOf(HomeEffect.ShowToast("刷新失败")), effects)
    }

    @Test
    fun `silent refresh failure keeps current state and emits nothing`() = runTest {
        val history = FakeHistoryRepository().apply { records.addAll(sampleRecords) }
        val vm = viewModel(history = history)
        val before = vm.uiState.value
        val effects = collectEffects(vm)
        history.error = IllegalStateException("offline")

        vm.dispatch(HomeIntent.RefreshSilent)
        advanceUntilIdle()

        assertEquals(before, vm.uiState.value)
        assertEquals(emptyList<HomeEffect>(), effects)
    }

    @Test
    fun `folder repository failure does not break home loading`() = runTest {
        val folders = FakeFolderRepository().apply { error = IllegalStateException("bad json") }
        val vm = viewModel(folders = folders)

        assertEquals(sampleFiles, vm.uiState.value.success().files)
        assertEquals(emptyList<ArticleFolder>(), vm.uiState.value.success().folders)
    }

    @Test
    fun `toggling pin moves the record to the front`() = runTest {
        val history = FakeHistoryRepository().apply { records.addAll(sampleRecords) }
        val vm = viewModel(history = history)

        vm.dispatch(HomeIntent.TogglePin("content://a"))
        advanceUntilIdle()

        assertEquals(listOf("content://a", "content://b"), vm.uiState.value.success().recentReads.map { it.source })
        assertEquals(listOf("content://a" to true), history.pinnedCalls)
    }

    @Test
    fun `delete and clear recent records`() = runTest {
        val history = FakeHistoryRepository().apply { records.addAll(sampleRecords) }
        val vm = viewModel(history = history)

        vm.dispatch(HomeIntent.DeleteRecent("content://b"))
        advanceUntilIdle()
        assertEquals(listOf("content://a"), vm.uiState.value.success().recentReads.map { it.source })

        vm.dispatch(HomeIntent.ClearRecent)
        advanceUntilIdle()
        assertEquals(emptyList<ReadingRecord>(), vm.uiState.value.success().recentReads)
        assertEquals(listOf("content://b"), history.removedSources)
        assertEquals(1, history.cleared)
    }

    @Test
    fun `renaming validates input and updates the title`() = runTest {
        val history = FakeHistoryRepository().apply { records.addAll(sampleRecords) }
        val folderRepo = FakeFolderRepository()
        val folder = folderRepo.createFolder("技术")!!
        folderRepo.setArticleFolders("content://a", "A", setOf(folder.id))
        val vm = viewModel(history = history, folders = folderRepo)
        val effects = collectEffects(vm)

        vm.dispatch(HomeIntent.RenameTitle("content://a", "A", "  "))
        vm.dispatch(HomeIntent.RenameTitle("md/README.md", "自述", "新名字"))
        vm.dispatch(HomeIntent.RenameTitle("content://a", "A", "  新名字  "))
        advanceUntilIdle()

        assertEquals(
            listOf(
                HomeEffect.ShowToast("名称不能为空"),
                HomeEffect.ShowToast("内置文档不能重命名"),
                HomeEffect.ShowToast("重命名成功"),
            ),
            effects,
        )
        assertEquals("新名字", vm.uiState.value.success().recentReads.first { it.source == "content://a" }.title)
        assertEquals("新名字", vm.uiState.value.success().folders.single().items.single().title)
        assertEquals(Triple("content://a", "content://a", "新名字"), history.renamed)
    }

    @Test
    fun `clicking a file emits navigation effect`() = runTest {
        val vm = viewModel()
        val effects = collectEffects(vm)

        vm.dispatch(HomeIntent.ClickFile("md/README.md", "自述"))
        advanceUntilIdle()

        assertEquals(listOf(HomeEffect.NavigateToReader("md/README.md", "自述")), effects)
    }

    @Test
    fun `toggle folders view and open specific folder`() = runTest {
        val folderRepo = FakeFolderRepository()
        val folder = folderRepo.createFolder("技术")!!
        val vm = viewModel(folders = folderRepo)

        vm.dispatch(HomeIntent.ToggleFoldersView)
        advanceUntilIdle()
        assertEquals(HomeViewMode.Folders, vm.uiState.value.success().viewMode)
        assertNull(vm.uiState.value.success().selectedFolderId)

        vm.dispatch(HomeIntent.OpenFolder(folder.id))
        advanceUntilIdle()
        assertEquals(folder.id, vm.uiState.value.success().selectedFolderId)

        vm.dispatch(HomeIntent.ToggleFoldersView)
        advanceUntilIdle()
        assertEquals(HomeViewMode.All, vm.uiState.value.success().viewMode)
        assertNull(vm.uiState.value.success().selectedFolderId)
    }

    @Test
    fun `create folder validates blank and duplicate and can add article`() = runTest {
        val folderRepo = FakeFolderRepository()
        val vm = viewModel(folders = folderRepo)
        val effects = collectEffects(vm)

        vm.dispatch(HomeIntent.CreateFolder("  "))
        vm.dispatch(HomeIntent.CreateFolder(" 技术 ", "md/README.md", "自述"))
        vm.dispatch(HomeIntent.CreateFolder("技术"))
        advanceUntilIdle()

        assertEquals(listOf("技术"), vm.uiState.value.success().folders.map { it.name })
        assertEquals("md/README.md", vm.uiState.value.success().folders.single().items.single().source)
        assertEquals(
            listOf(
                HomeEffect.ShowToast("文件夹名称不能为空"),
                HomeEffect.ShowToast("已创建并加入分类"),
                HomeEffect.ShowToast("已存在同名文件夹"),
            ),
            effects,
        )
    }

    @Test
    fun `set article folders and remove article from folder`() = runTest {
        val folderRepo = FakeFolderRepository()
        val a = folderRepo.createFolder("A")!!
        val b = folderRepo.createFolder("B")!!
        val vm = viewModel(folders = folderRepo)
        val effects = collectEffects(vm)

        vm.dispatch(HomeIntent.SetArticleFolders("md/README.md", "自述", setOf(a.id, b.id)))
        advanceUntilIdle()
        assertEquals(listOf("md/README.md"), vm.uiState.value.success().folders[0].items.map { it.source })
        assertEquals(listOf("md/README.md"), vm.uiState.value.success().folders[1].items.map { it.source })

        vm.dispatch(HomeIntent.SetArticleFolders("md/README.md", "自述", setOf(b.id)))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.success().folders[0].items.isEmpty())

        vm.dispatch(HomeIntent.RemoveArticleFromFolder(b.id, "md/README.md"))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.success().folders[1].items.isEmpty())
        assertEquals("分类已保存", (effects[0] as HomeEffect.ShowToast).message)
        assertEquals("已移出文件夹", (effects[2] as HomeEffect.ShowToast).message)
    }

    @Test
    fun `rename and delete folder clears selected folder`() = runTest {
        val folderRepo = FakeFolderRepository()
        val folder = folderRepo.createFolder("旧名")!!
        val vm = viewModel(folders = folderRepo)
        val effects = collectEffects(vm)

        vm.dispatch(HomeIntent.OpenFolder(folder.id))
        vm.dispatch(HomeIntent.RenameFolder(folder.id, "  新名 "))
        advanceUntilIdle()
        assertEquals("新名", vm.uiState.value.success().folders.single().name)

        vm.dispatch(HomeIntent.RenameFolder(folder.id, "  "))
        advanceUntilIdle()

        vm.dispatch(HomeIntent.DeleteFolder(folder.id))
        advanceUntilIdle()
        assertEquals(emptyList<ArticleFolder>(), vm.uiState.value.success().folders)
        assertNull(vm.uiState.value.success().selectedFolderId)
        assertEquals(
            listOf(
                HomeEffect.ShowToast("重命名成功"),
                HomeEffect.ShowToast("文件夹名称不能为空"),
                HomeEffect.ShowToast("已删除文件夹"),
            ),
            effects,
        )
    }
}
