package com.example.mviapp.feature.download

import android.net.Uri
import com.example.mviapp.core.download.DownloadItem
import com.example.mviapp.core.download.DownloadRepository
import com.example.mviapp.core.download.DownloadStatus
import com.example.mviapp.core.folder.ArticleFolder
import com.example.mviapp.core.folder.ArticleFolderRepository
import com.example.mviapp.core.folder.FolderItem
import com.example.mviapp.core.mvi.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
 * 下载管理 ViewModel 回归：下载列表主路径、与首页共用的分类文件夹操作、
 * 一次性 Effect 分发，以及分类仓库异常时下载列表不受影响。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadListViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** 纯内存实现，不切 Dispatchers.IO，保证 runTest 可确定性驱动 */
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
                    shouldContain && !has -> folder.copy(items = folder.items + FolderItem(source, title))
                    !shouldContain && has -> folder.copy(items = folder.items.filterNot { it.source == source })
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

    private class FakeDownloadRepository(
        initial: List<DownloadItem> = emptyList(),
    ) : DownloadRepository {
        private val _downloads = MutableStateFlow(initial)
        override val downloads: StateFlow<List<DownloadItem>> = _downloads
        var error: Throwable? = null

        override suspend fun getAll(): List<DownloadItem> {
            error?.let { throw it }
            return _downloads.value
        }

        override suspend fun startDownload(
            url: String,
            fileName: String,
            destinationUri: Uri,
            referer: String?,
        ): DownloadItem = error("unused in unit tests")

        override suspend fun updateProgress(id: String, progress: Int, downloadedSize: Long, totalSize: Long) {
            _downloads.value = _downloads.value.map {
                if (it.id == id) it.copy(progress = progress, downloadedSize = downloadedSize, totalSize = totalSize) else it
            }
        }

        override suspend fun markCompleted(id: String, localPath: String) {
            _downloads.value = _downloads.value.map {
                if (it.id == id) it.copy(status = DownloadStatus.Completed, localPath = localPath, progress = 100) else it
            }
        }

        override suspend fun markFailed(id: String, errorMessage: String) {
            _downloads.value = _downloads.value.map {
                if (it.id == id) it.copy(status = DownloadStatus.Failed, errorMessage = errorMessage) else it
            }
        }

        override suspend fun remove(id: String) {
            _downloads.value = _downloads.value.filterNot { it.id == id }
        }

        override suspend fun clear() {
            _downloads.value = emptyList()
        }
    }

    private val sampleItems = listOf(
        DownloadItem(
            id = "1",
            fileName = "book.epub",
            url = "https://example.com/book.epub",
            localPath = "content://download/book.epub",
            status = DownloadStatus.Completed,
        ),
        DownloadItem(
            id = "2",
            fileName = "pending.pdf",
            url = "https://example.com/pending.pdf",
            status = DownloadStatus.Downloading,
            progress = 40,
        ),
    )

    private fun TestScope.viewModel(
        downloads: FakeDownloadRepository = FakeDownloadRepository(sampleItems),
        folders: ArticleFolderRepository = FakeFolderRepository(),
    ): DownloadListViewModel = DownloadListViewModel(downloads, folders).also { advanceUntilIdle() }

    private fun TestScope.collectEffects(vm: DownloadListViewModel): List<DownloadListEffect> {
        val effects = mutableListOf<DownloadListEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiEffect.collect { effects += it }
        }
        return effects
    }

    @Test
    fun `loads downloads and folders on start`() = runTest {
        val folderRepo = FakeFolderRepository()
        folderRepo.createFolder("技术")
        val vm = viewModel(folders = folderRepo)

        assertEquals(sampleItems, vm.uiState.value.items)
        assertEquals(listOf("技术"), vm.uiState.value.folders.map { it.name })
        assertEquals(false, vm.uiState.value.isLoading)
        assertEquals(DownloadListViewMode.All, vm.uiState.value.viewMode)
    }

    @Test
    fun `remove and clear all records`() = runTest {
        val downloads = FakeDownloadRepository(sampleItems)
        val vm = viewModel(downloads = downloads)
        val effects = collectEffects(vm)

        vm.dispatch(DownloadListIntent.Remove("2"))
        advanceUntilIdle()
        assertEquals(listOf("1"), vm.uiState.value.items.map { it.id })

        vm.dispatch(DownloadListIntent.ClearAll)
        advanceUntilIdle()
        assertEquals(emptyList<DownloadItem>(), vm.uiState.value.items)
        assertEquals(
            listOf(DownloadListEffect.ShowToast("已删除"), DownloadListEffect.ShowToast("已清空下载记录")),
            effects,
        )
    }

    @Test
    fun `toggle folders view and open specific folder`() = runTest {
        val folderRepo = FakeFolderRepository()
        val folder = folderRepo.createFolder("技术")!!
        val vm = viewModel(folders = folderRepo)

        vm.dispatch(DownloadListIntent.ToggleFoldersView)
        advanceUntilIdle()
        assertEquals(DownloadListViewMode.Folders, vm.uiState.value.viewMode)
        assertNull(vm.uiState.value.selectedFolderId)

        vm.dispatch(DownloadListIntent.OpenFolder(folder.id))
        advanceUntilIdle()
        assertEquals(folder.id, vm.uiState.value.selectedFolderId)

        vm.dispatch(DownloadListIntent.ToggleFoldersView)
        advanceUntilIdle()
        assertEquals(DownloadListViewMode.All, vm.uiState.value.viewMode)
        assertNull(vm.uiState.value.selectedFolderId)
    }

    @Test
    fun `create folder validates blank and duplicate and can add article`() = runTest {
        val vm = viewModel()
        val effects = collectEffects(vm)
        val source = sampleItems.first().localPath

        vm.dispatch(DownloadListIntent.CreateFolder("  "))
        vm.dispatch(DownloadListIntent.CreateFolder(" 技术 ", source, "book.epub"))
        vm.dispatch(DownloadListIntent.CreateFolder("技术"))
        advanceUntilIdle()

        assertEquals(listOf("技术"), vm.uiState.value.folders.map { it.name })
        assertEquals(source, vm.uiState.value.folders.single().items.single().source)
        assertEquals("book.epub", vm.uiState.value.folders.single().items.single().title)
        assertEquals(
            listOf(
                DownloadListEffect.ShowToast("文件夹名称不能为空"),
                DownloadListEffect.ShowToast("已创建并加入分类"),
                DownloadListEffect.ShowToast("已存在同名文件夹"),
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
        val source = sampleItems.first().localPath

        vm.dispatch(DownloadListIntent.SetArticleFolders(source, "book.epub", setOf(a.id, b.id)))
        advanceUntilIdle()
        assertEquals(listOf(source), vm.uiState.value.folders[0].items.map { it.source })
        assertEquals(listOf(source), vm.uiState.value.folders[1].items.map { it.source })

        vm.dispatch(DownloadListIntent.SetArticleFolders(source, "book.epub", setOf(b.id)))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.folders[0].items.isEmpty())

        vm.dispatch(DownloadListIntent.RemoveArticleFromFolder(b.id, source))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.folders[1].items.isEmpty())
        assertEquals("分类已保存", (effects[0] as DownloadListEffect.ShowToast).message)
        assertEquals("已移出文件夹", (effects[2] as DownloadListEffect.ShowToast).message)
    }

    @Test
    fun `rename and delete folder clears selected folder id`() = runTest {
        val folderRepo = FakeFolderRepository()
        val folder = folderRepo.createFolder("技术")!!
        val vm = viewModel(folders = folderRepo)
        val effects = collectEffects(vm)

        vm.dispatch(DownloadListIntent.OpenFolder(folder.id))
        vm.dispatch(DownloadListIntent.RenameFolder(folder.id, " 阅读 "))
        advanceUntilIdle()
        assertEquals("阅读", vm.uiState.value.folders.single().name)
        assertEquals(folder.id, vm.uiState.value.selectedFolderId)

        vm.dispatch(DownloadListIntent.DeleteFolder(folder.id))
        advanceUntilIdle()
        assertEquals(emptyList<ArticleFolder>(), vm.uiState.value.folders)
        assertNull(vm.uiState.value.selectedFolderId)
        assertEquals(
            listOf(
                DownloadListEffect.ShowToast("重命名成功"),
                DownloadListEffect.ShowToast("已删除文件夹"),
            ),
            effects,
        )
    }

    @Test
    fun `folder repository failure does not break download list`() = runTest {
        val brokenFolders = FakeFolderRepository().apply {
            error = IllegalStateException("bad json")
        }
        val vm = viewModel(folders = brokenFolders)

        assertEquals(sampleItems, vm.uiState.value.items)
        assertEquals(emptyList<ArticleFolder>(), vm.uiState.value.folders)
    }
}
