package com.example.mviapp.core.history

import android.content.Context
import com.example.mviapp.core.storage.JsonListStore
import com.example.mviapp.core.storage.SharedPrefsStringStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 阅读记录数据访问契约
 */
interface ReadingHistoryRepository {

    /** 新增/更新一条记录（同来源去重并置顶） */
    suspend fun add(title: String, source: String)

    /** 重命名记录（保留原阅读时间，来源同步更新） */
    suspend fun rename(source: String, newSource: String, newTitle: String)

    /** 设置/取消置顶 */
    suspend fun setPinned(source: String, pinned: Boolean)

    /** 查询某来源是否已置顶 */
    suspend fun isPinned(source: String): Boolean

    /** 删除指定来源的记录 */
    suspend fun remove(source: String)

    /** 清空全部记录 */
    suspend fun clear()

    /** 获取最近 [limit] 条记录（按阅读时间倒序） */
    suspend fun getRecent(limit: Int): List<ReadingRecord>
}

/**
 * 基于 SharedPreferences + [JsonListStore] 的实现。
 *
 * 所有读-改-写串行化，且置顶记录不受 [MAX_RECORDS] 淘汰。
 */
@Singleton
class SharedPreferencesHistoryRepository @Inject constructor(
    @ApplicationContext context: Context,
) : ReadingHistoryRepository {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val store = JsonListStore(
        store = SharedPrefsStringStore(prefs),
        key = KEY_RECORDS,
        serializer = ListSerializer(ReadingRecord.serializer()),
    )

    override suspend fun add(title: String, source: String) {
        withContext(Dispatchers.IO) {
            store.mutate { current ->
                val existing = current.firstOrNull { it.source == source }
                trim(
                    buildList {
                        add(
                            ReadingRecord(
                                title = title,
                                source = source,
                                readAt = System.currentTimeMillis(),
                                pinned = existing?.pinned ?: false,
                            ),
                        )
                        // 只读一次全表，避免旧实现的两次 readAll 造成不一致
                        addAll(current.filter { it.source != source })
                    },
                )
            }
        }
    }

    override suspend fun rename(source: String, newSource: String, newTitle: String) {
        withContext(Dispatchers.IO) {
            store.mutate { current ->
                val existing = current.firstOrNull { it.source == source }
                trim(
                    buildList {
                        add(
                            ReadingRecord(
                                title = newTitle,
                                source = newSource,
                                readAt = existing?.readAt ?: System.currentTimeMillis(),
                                pinned = existing?.pinned ?: false,
                            ),
                        )
                        addAll(current.filter { it.source != source && it.source != newSource })
                    },
                )
            }
        }
    }

    override suspend fun setPinned(source: String, pinned: Boolean) {
        withContext(Dispatchers.IO) {
            store.mutate { current ->
                trim(
                    current.map { record ->
                        if (record.source == source) record.copy(pinned = pinned) else record
                    },
                )
            }
        }
    }

    override suspend fun isPinned(source: String): Boolean = withContext(Dispatchers.IO) {
        store.read().firstOrNull { it.source == source }?.pinned ?: false
    }

    override suspend fun getRecent(limit: Int): List<ReadingRecord> = withContext(Dispatchers.IO) {
        // 置顶优先，其余按阅读时间倒序
        store.read()
            .sortedWith(
                compareByDescending<ReadingRecord> { it.pinned }
                    .thenByDescending { it.readAt },
            )
            .take(limit)
    }

    override suspend fun remove(source: String) {
        withContext(Dispatchers.IO) {
            store.mutate { current -> current.filterNot { it.source == source } }
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) {
            store.clear()
        }
    }

    /** 置顶记录全部保留，仅对普通记录应用条数上限 */
    private fun trim(records: List<ReadingRecord>): List<ReadingRecord> {
        val (pinned, rest) = records.partition { it.pinned }
        return pinned.sortedByDescending { it.readAt } +
            rest.sortedByDescending { it.readAt }.take(MAX_RECORDS)
    }

    private companion object {
        const val PREFS_NAME = "reading_history"
        const val KEY_RECORDS = "records"
        const val MAX_RECORDS = 20
    }
}
