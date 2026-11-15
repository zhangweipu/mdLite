package com.example.mviapp.core.bookmark

import android.content.Context
import com.example.mviapp.core.storage.JsonListStore
import com.example.mviapp.core.storage.SharedPrefsStringStore
import com.example.mviapp.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 书签仓库接口
 */
interface BookmarkRepository {

    /** 所有书签的 Flow（可观察） */
    val bookmarks: StateFlow<List<Bookmark>>

    /** 获取所有书签（按添加时间倒序） */
    suspend fun getAll(): List<Bookmark>

    /** 添加书签 */
    suspend fun add(title: String, url: String)

    /** 删除书签 */
    suspend fun remove(url: String)

    /** 是否已收藏 */
    suspend fun isBookmarked(url: String): Boolean

    /** 切换收藏状态（已收藏则取消，未收藏则添加） */
    suspend fun toggle(title: String, url: String): Boolean

    /** 获取上次访问的网址 */
    suspend fun getLastVisited(): String?

    /** 保存上次访问的网址 */
    suspend fun setLastVisited(url: String)
}

/**
 * 基于 SharedPreferences + [JsonListStore] 的书签实现。
 *
 * 读-改-写统一在 [JsonListStore] 的互斥锁内完成，避免并发覆盖；
 * JSON 损坏时拒绝写入，不会用空列表覆盖用户数据。
 */
@Singleton
class SharedPreferencesBookmarkRepository @Inject constructor(
    @ApplicationContext context: Context,
    @ApplicationScope private val appScope: CoroutineScope,
) : BookmarkRepository {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val store = JsonListStore(
        store = SharedPrefsStringStore(prefs),
        key = KEY_BOOKMARKS,
        serializer = ListSerializer(Bookmark.serializer()),
    )

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    override val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()

    init {
        // 构造时同步读盘会阻塞主线程，改为应用级作用域异步加载
        appScope.launch(Dispatchers.IO) {
            _bookmarks.value = store.read().sortedByDescending { it.createdAt }
        }
    }

    override suspend fun getAll(): List<Bookmark> = withContext(Dispatchers.IO) {
        store.read().sortedByDescending { it.createdAt }.also { _bookmarks.value = it }
    }

    override suspend fun add(title: String, url: String) {
        val id = url.toMd5()
        withContext(Dispatchers.IO) {
            val next = store.mutate { current ->
                if (current.any { it.id == id }) {
                    current
                } else {
                    listOf(Bookmark(id = id, title = title.ifBlank { url }, url = url)) + current
                }
            }
            _bookmarks.value = next.sortedByDescending { it.createdAt }
        }
    }

    override suspend fun remove(url: String) {
        val id = url.toMd5()
        withContext(Dispatchers.IO) {
            val next = store.mutate { current -> current.filterNot { it.id == id } }
            _bookmarks.value = next.sortedByDescending { it.createdAt }
        }
    }

    override suspend fun isBookmarked(url: String): Boolean {
        val id = url.toMd5()
        return _bookmarks.value.any { it.id == id }
    }

    override suspend fun toggle(title: String, url: String): Boolean {
        return if (isBookmarked(url)) {
            remove(url)
            false
        } else {
            add(title, url)
            true
        }
    }

    override suspend fun getLastVisited(): String? = withContext(Dispatchers.IO) {
        prefs.getString(KEY_LAST_VISITED, null)
    }

    override suspend fun setLastVisited(url: String) {
        withContext(Dispatchers.IO) {
            prefs.edit().putString(KEY_LAST_VISITED, url).apply()
        }
    }

    private fun String.toMd5(): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val PREFS_NAME = "browser_data"
        const val KEY_BOOKMARKS = "bookmarks"
        const val KEY_LAST_VISITED = "last_visited"
    }
}
