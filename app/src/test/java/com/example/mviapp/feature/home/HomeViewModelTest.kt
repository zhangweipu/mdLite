package com.example.mviapp.feature.home

import android.net.Uri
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 首页 ViewModel 的主路径回归：加载/失败/刷新/静默刷新、记录增删置顶与重命名、
 * 以及一次性 Effect 的分发。仓库全部用内存 fake，不依赖 Android Context。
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
    ): HomeViewModel {
        val vm = HomeViewModel(md, history)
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
        val vm = viewModel(history = history)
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
}
