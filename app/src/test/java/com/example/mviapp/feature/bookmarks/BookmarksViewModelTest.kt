package com.example.mviapp.feature.bookmarks

import com.example.mviapp.core.bookmark.Bookmark
import com.example.mviapp.core.bookmark.BookmarkRepository
import com.example.mviapp.core.mvi.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** 收藏夹 ViewModel：Flow 订阅、删除/清空、一次性事件与仓库异常隔离。 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val a = Bookmark("1", "第一篇", "https://example.com/a")
    private val b = Bookmark("2", "第二篇", "https://example.com/b")

    private class FakeBookmarkRepository : BookmarkRepository {
        private val _flow = MutableStateFlow<List<Bookmark>>(emptyList())
        override val bookmarks: StateFlow<List<Bookmark>> = _flow.asStateFlow()

        val items = mutableListOf<Bookmark>()
        val removedUrls = mutableListOf<String>()
        var loadError: Throwable? = null
        private var lastVisited: String? = null

        init {
            publish()
        }

        fun publish() {
            _flow.value = items.toList()
        }

        override suspend fun getAll(): List<Bookmark> {
            loadError?.let { throw it }
            return items.toList()
        }

        override suspend fun add(title: String, url: String) {
            items += Bookmark(url.hashCode().toString(), title, url)
            publish()
        }

        override suspend fun remove(url: String) {
            removedUrls += url
            items.removeAll { it.url == url }
            publish()
        }

        override suspend fun isBookmarked(url: String): Boolean = items.any { it.url == url }

        override suspend fun toggle(title: String, url: String): Boolean {
            val exists = isBookmarked(url)
            if (exists) remove(url) else add(title, url)
            return !exists
        }

        override suspend fun getLastVisited(): String? = lastVisited

        override suspend fun setLastVisited(url: String) {
            lastVisited = url
        }
    }

    private fun TestScope.collectEffects(vm: BookmarksViewModel): MutableList<BookmarksEffect> {
        val effects = mutableListOf<BookmarksEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiEffect.collect { effects += it }
        }
        return effects
    }

    private fun TestScope.viewModel(
        repository: FakeBookmarkRepository = FakeBookmarkRepository().apply { items += listOf(a, b) },
    ): Pair<BookmarksViewModel, FakeBookmarkRepository> {
        val vm = BookmarksViewModel(repository)
        advanceUntilIdle()
        return vm to repository
    }

    @Test
    fun `initial load shows all bookmarks and clears loading`() = runTest {
        val (vm, _) = viewModel()

        assertEquals(listOf(a, b), vm.uiState.value.items)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `repository flow changes are reflected without a new intent`() = runTest {
        val (vm, repository) = viewModel()

        repository.add("第三篇", "https://example.com/c")
        advanceUntilIdle()

        assertEquals(3, vm.uiState.value.items.size)
        assertEquals("第三篇", vm.uiState.value.items.last().title)
    }

    @Test
    fun `remove deletes the bookmark and emits toast`() = runTest {
        val (vm, repository) = viewModel()
        val effects = collectEffects(vm)

        vm.dispatch(BookmarksIntent.Remove(a.url))
        advanceUntilIdle()

        assertEquals(listOf(b), vm.uiState.value.items)
        assertEquals(listOf(a.url), repository.removedUrls)
        assertEquals(listOf(BookmarksEffect.ShowToast("已删除")), effects)
    }

    @Test
    fun `clear all removes every bookmark and emits toast`() = runTest {
        val (vm, repository) = viewModel()
        val effects = collectEffects(vm)

        vm.dispatch(BookmarksIntent.ClearAll)
        advanceUntilIdle()

        assertEquals(emptyList<Bookmark>(), repository.items)
        assertEquals(listOf(a.url, b.url), repository.removedUrls)
        assertEquals(listOf(BookmarksEffect.ShowToast("已清空收藏夹")), effects)
        // ViewModel 直接收敛状态，不依赖连续 Flow 广播的最后一次是否被 collectLatest 处理
        assertEquals(emptyList<Bookmark>(), vm.uiState.value.items)
    }

    @Test
    fun `opening a bookmark emits navigation effect`() = runTest {
        val (vm, _) = viewModel()
        val effects = collectEffects(vm)

        vm.openBookmark(a.url)
        advanceUntilIdle()

        assertEquals(listOf(BookmarksEffect.OpenUrl(a.url)), effects)
    }

    @Test
    fun `a failing load does not block later intents`() = runTest {
        val repository = FakeBookmarkRepository().apply {
            items += listOf(a, b)
            loadError = IllegalStateException("JSON 损坏")
        }
        val vm = BookmarksViewModel(repository)
        advanceUntilIdle()
        val effects = collectEffects(vm)

        repository.loadError = null
        vm.dispatch(BookmarksIntent.Remove(b.url))
        advanceUntilIdle()

        assertEquals(listOf(a), vm.uiState.value.items)
        assertEquals(listOf(BookmarksEffect.ShowToast("已删除")), effects)
    }
}
