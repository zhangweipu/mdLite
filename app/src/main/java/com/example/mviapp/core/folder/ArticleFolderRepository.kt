package com.example.mviapp.core.folder

import android.content.Context
import com.example.mviapp.core.storage.JsonListStore
import com.example.mviapp.core.storage.SharedPrefsStringStore
import com.example.mviapp.core.storage.StringStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 文章分类数据访问契约。
 *
 * 分类独立于阅读历史：清空或删除「最近阅读」不会清掉用户手动归档的文章。
 */
interface ArticleFolderRepository {

    /** 获取全部文件夹（按创建时间升序） */
    suspend fun getFolders(): List<ArticleFolder>

    /** 新建文件夹；重名或空白返回 null */
    suspend fun createFolder(name: String): ArticleFolder?

    /** 重命名文件夹；空白返回 false */
    suspend fun renameFolder(id: Long, newName: String): Boolean

    /** 删除文件夹（含其中的归档条目，不删除磁盘上的文章） */
    suspend fun deleteFolder(id: Long)

    /** 按勾选结果同步某篇文章所在的文件夹集合（一次写盘） */
    suspend fun setArticleFolders(source: String, title: String, folderIds: Set<Long>)

    /** 将文章从指定文件夹移出 */
    suspend fun removeArticle(folderId: Long, source: String)

    /** 文章显示名称变化时同步各文件夹里缓存的标题 */
    suspend fun renameArticle(source: String, newTitle: String)
}

/**
 * 不依赖 Android 框架的实现，便于 JVM 单测用内存 [StringStore] 直接验证。
 * 所有读-改-写都在 [JsonListStore] 的互斥锁内完成，JSON 损坏时拒绝写入。
 */
class ArticleFolderStoreRepository(
    store: StringStore,
) : ArticleFolderRepository {

    private val store = JsonListStore(
        store = store,
        key = KEY_FOLDERS,
        serializer = ListSerializer(ArticleFolder.serializer()),
    )

    override suspend fun getFolders(): List<ArticleFolder> = withContext(Dispatchers.IO) {
        store.read().sortedBy { it.createdAt }
    }

    override suspend fun createFolder(name: String): ArticleFolder? = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return@withContext null

        val now = System.currentTimeMillis()
        var created: ArticleFolder? = null
        store.mutate { current ->
            if (current.any { it.name == trimmed }) {
                current
            } else {
                var id = now
                while (current.any { it.id == id }) id++
                created = ArticleFolder(id = id, name = trimmed, createdAt = now)
                current + created!!
            }
        }
        created
    }

    override suspend fun renameFolder(id: Long, newName: String): Boolean = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return@withContext false
        var changed = false
        store.mutate { current ->
            current.map { folder ->
                if (folder.id == id && folder.name != trimmed) {
                    changed = true
                    folder.copy(name = trimmed)
                } else {
                    folder
                }
            }
        }
        changed
    }

    override suspend fun deleteFolder(id: Long) {
        withContext(Dispatchers.IO) {
            store.mutate { current -> current.filterNot { it.id == id } }
        }
    }

    override suspend fun setArticleFolders(source: String, title: String, folderIds: Set<Long>) {
        if (source.isBlank()) return
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            store.mutate { current ->
                current.map { folder ->
                    val shouldContain = folder.id in folderIds
                    val alreadyIn = folder.contains(source)
                    when {
                        shouldContain && !alreadyIn -> folder.copy(
                            items = folder.items + FolderItem(source, title, now),
                        )
                        !shouldContain && alreadyIn -> folder.copy(
                            items = folder.items.filterNot { it.source == source },
                        )
                        else -> folder
                    }
                }
            }
        }
    }

    override suspend fun removeArticle(folderId: Long, source: String) {
        withContext(Dispatchers.IO) {
            store.mutate { current ->
                current.map { folder ->
                    if (folder.id == folderId) {
                        folder.copy(items = folder.items.filterNot { it.source == source })
                    } else {
                        folder
                    }
                }
            }
        }
    }

    override suspend fun renameArticle(source: String, newTitle: String) {
        val trimmed = newTitle.trim()
        if (source.isBlank() || trimmed.isBlank()) return
        withContext(Dispatchers.IO) {
            store.mutate { current ->
                current.map { folder ->
                    folder.copy(
                        items = folder.items.map { item ->
                            if (item.source == source) item.copy(title = trimmed) else item
                        },
                    )
                }
            }
        }
    }

    private companion object {
        const val KEY_FOLDERS = "folders"
    }
}

/**
 * 基于 SharedPreferences 的 DI 实现。
 */
@Singleton
class SharedPreferencesArticleFolderRepository @Inject constructor(
    @ApplicationContext context: Context,
) : ArticleFolderRepository by ArticleFolderStoreRepository(
    SharedPrefsStringStore(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)),
) {
    private companion object {
        const val PREFS_NAME = "article_folders"
    }
}
