package com.example.mviapp.feature.browser

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.example.mviapp.core.bookmark.Bookmark
import com.example.mviapp.core.bookmark.BookmarkRepository
import com.example.mviapp.core.clipboard.ClipboardReader
import com.example.mviapp.core.download.BatchDownloadLauncher
import com.example.mviapp.core.download.BatchDownloadProgress
import com.example.mviapp.core.download.DownloadItem
import com.example.mviapp.core.download.DownloadRepository
import com.example.mviapp.core.download.DownloadStatus
import com.example.mviapp.core.download.WebFileCandidate
import com.example.mviapp.core.download.WebPageFileScanner
import com.example.mviapp.core.folder.ArticleFolder
import com.example.mviapp.core.folder.ArticleFolderRepository
import com.example.mviapp.core.folder.FolderItem
import com.example.mviapp.core.mvi.MainDispatcherRule
import com.example.mviapp.core.qrcode.QrCodeScanner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 浏览器一键下载主路径回归：页面链接扫描、后缀筛选、同名过滤、
 * 分类文件夹选择、目录选择前后状态保存，以及 Effect 分发。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeBookmarkRepository : BookmarkRepository {
        override val bookmarks: StateFlow<List<Bookmark>> = MutableStateFlow(emptyList())
        override suspend fun getAll(): List<Bookmark> = emptyList()
        override suspend fun add(title: String, url: String) {}
        override suspend fun remove(url: String) {}
        override suspend fun isBookmarked(url: String): Boolean = false
        override suspend fun toggle(title: String, url: String): Boolean = false
        override suspend fun getLastVisited(): String? = null
        override suspend fun setLastVisited(url: String) {}
    }

    private class FakeClipboardReader : ClipboardReader {
        override fun readText(): String? = null
    }

    private class FakeQrCodeScanner : QrCodeScanner {
        override suspend fun scanFromUri(imageUri: Uri): String? = null
        override suspend fun scanFromBitmap(bitmap: Bitmap): String? = null
    }

    private class FakeDownloadRepository(
        initial: List<DownloadItem> = emptyList(),
    ) : DownloadRepository {
        private val _downloads = MutableStateFlow(initial)
        override val downloads: StateFlow<List<DownloadItem>> = _downloads
        override suspend fun getAll(): List<DownloadItem> = _downloads.value
        override suspend fun startDownload(
            url: String,
            fileName: String,
            destinationUri: Uri,
            referer: String?,
        ): DownloadItem = error("unused")
        override suspend fun updateProgress(id: String, progress: Int, downloadedSize: Long, totalSize: Long) {}
        override suspend fun markCompleted(id: String, localPath: String) {}
        override suspend fun markFailed(id: String, errorMessage: String) {}
        override suspend fun remove(id: String) {}
        override suspend fun clear() {}
    }

    private class FakeFolderRepository : ArticleFolderRepository {
        var folders: List<ArticleFolder> = emptyList()
        override suspend fun getFolders(): List<ArticleFolder> = folders
        override suspend fun createFolder(name: String): ArticleFolder? = null
        override suspend fun renameFolder(id: Long, newName: String): Boolean = false
        override suspend fun deleteFolder(id: Long) {}
        override suspend fun setArticleFolders(source: String, title: String, folderIds: Set<Long>) {}
        override suspend fun removeArticle(folderId: Long, source: String) {}
        override suspend fun renameArticle(source: String, newTitle: String) {}
    }

    private class FakeBatchLauncher : BatchDownloadLauncher {
        override val progress: StateFlow<BatchDownloadProgress> = MutableStateFlow(BatchDownloadProgress())
        var calls: List<Triple<List<WebFileCandidate>, Long?, String?>> = emptyList()
        var accepted = true

        override fun startBatch(
            candidates: List<WebFileCandidate>,
            targetDirUri: Uri?,
            folderId: Long?,
            referer: String?,
        ): Boolean {
            calls += Triple(candidates, folderId, referer)
            return accepted
        }
    }

    private val pageCandidates = listOf(
        WebFileCandidate("https://example.com/files/1.epub", "1.epub", "epub"),
        WebFileCandidate("https://example.com/files/2.epub", "2.epub", "epub"),
        WebFileCandidate("https://example.com/files/1.md", "1.md", "md"),
        WebFileCandidate("https://example.com/files/3.pdf", "3.pdf", "pdf"),
    )

    private fun TestScope.viewModel(
        downloadRepository: DownloadRepository = FakeDownloadRepository(),
        folderRepository: FakeFolderRepository = FakeFolderRepository(),
        batchLauncher: FakeBatchLauncher = FakeBatchLauncher(),
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ): BrowserViewModel = BrowserViewModel(
        clipboardReader = FakeClipboardReader(),
        downloadRepository = downloadRepository,
        bookmarkRepository = FakeBookmarkRepository(),
        qrCodeScanner = FakeQrCodeScanner(),
        folderRepository = folderRepository,
        batchUseCase = batchLauncher,
        savedStateHandle = savedStateHandle,
    ).also { advanceUntilIdle() }

    private fun TestScope.collectEffects(vm: BrowserViewModel): MutableList<BrowserEffect> {
        val effects = mutableListOf<BrowserEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiEffect.collect { effects += it }
        }
        return effects
    }

    private fun scanJson(candidates: List<WebFileCandidate>): String =
        Json.encodeToString(ListSerializer(WebFileCandidate.serializer()), candidates)
            .let { Json.encodeToString(String.serializer(), it) }

    @Test
    fun `empty scan emits toast and does not open dialog`() = runTest {
        val vm = viewModel()
        val effects = collectEffects(vm)

        vm.dispatch(BrowserIntent.PageFilesScanned(""))
        advanceUntilIdle()

        assertNull(vm.uiState.value.batchState)
        assertEquals(listOf(BrowserEffect.ShowToast("当前页面没有可下载的文件链接")), effects)
    }

    @Test
    fun `scan lists extensions and filters already downloaded names`() = runTest {
        val downloads = FakeDownloadRepository(
            listOf(DownloadItem("1", "1.epub", "https://example.com/files/1.epub", status = DownloadStatus.Completed)),
        )
        val vm = viewModel(downloadRepository = downloads)

        vm.dispatch(BrowserIntent.PageFilesScanned(scanJson(pageCandidates)))
        advanceUntilIdle()

        val batch = vm.uiState.value.batchState!!
        assertEquals(listOf("epub", "md", "pdf"), batch.extensionCounts.map { it.extension })
        assertEquals(setOf("epub", "md", "pdf"), batch.selectedExtensions)
        assertEquals(listOf("2.epub", "1.md", "3.pdf"), batch.available.map { it.name })
        assertEquals(1, batch.skippedByDuplicate)
        assertEquals(0, batch.skippedByExtension)
    }

    @Test
    fun `toggling extensions and selecting folder recomputes available list`() = runTest {
        val folderRepo = FakeFolderRepository().apply {
            folders = listOf(
                ArticleFolder(
                    id = 7L,
                    name = "面试题",
                    items = listOf(FolderItem("content://x/1.md", "1.md")),
                )
            )
        }
        val vm = viewModel(folderRepository = folderRepo)

        vm.dispatch(BrowserIntent.PageFilesScanned(scanJson(pageCandidates)))
        vm.dispatch(BrowserIntent.SetBatchExtensions(setOf("epub", "md")))
        vm.dispatch(BrowserIntent.SelectBatchFolder(7L))
        advanceUntilIdle()

        val batch = vm.uiState.value.batchState!!
        assertEquals(7L, batch.selectedFolderId)
        assertEquals(listOf("1.epub", "2.epub"), batch.available.map { it.name })
        assertEquals(1, batch.skippedByDuplicate)
        assertEquals(1, batch.skippedByExtension)
    }

    @Test
    fun `start batch requests folder and confirm launches with saved candidates`() = runTest {
        val batchLauncher = FakeBatchLauncher()
        val savedStateHandle = SavedStateHandle()
        val vm = viewModel(batchLauncher = batchLauncher, savedStateHandle = savedStateHandle)
        val effects = collectEffects(vm)

        vm.dispatch(BrowserIntent.PageFilesScanned(scanJson(pageCandidates)))
        vm.dispatch(BrowserIntent.SetBatchExtensions(setOf("epub")))
        vm.dispatch(BrowserIntent.SelectBatchFolder(7L))
        vm.dispatch(BrowserIntent.StartBatchDownload)
        advanceUntilIdle()

        assertEquals(
            listOf(BrowserEffect.RequestBatchFolder(2)),
            effects,
        )
        // SAF 目录选择期间状态已持久化，重建后仍能拿到待下载清单
        assertTrue(savedStateHandle.contains("pending_batch_files"))

        vm.dispatch(BrowserIntent.ConfirmBatchDownload(null))
        advanceUntilIdle()

        assertEquals(1, batchLauncher.calls.size)
        assertEquals(listOf("1.epub", "2.epub"), batchLauncher.calls[0].first.map { it.name })
        assertEquals(7L, batchLauncher.calls[0].second)
        assertNull(vm.uiState.value.batchState)
        assertTrue(!savedStateHandle.contains("pending_batch_files"))
    }
}
