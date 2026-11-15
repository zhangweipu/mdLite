package com.example.mviapp.core.storage

import android.content.SharedPreferences
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** 可替换的键值存储，便于 JVM 单测用内存实现 */
interface StringStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

class SharedPrefsStringStore(private val prefs: SharedPreferences) : StringStore {
    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
}

/** 本地数据损坏时拒绝继续写入，避免用空列表覆盖用户原始数据 */
class StoreCorruptedException : IllegalStateException("本地数据损坏，已停止写入以避免覆盖")

/**
 * 基于 JSON 列表的串行化存储。
 *
 * - 所有读-改-写都在 [Mutex] 内完成，避免并发的 last-write-wins；
 * - 解析失败只返回空值并标记损坏，后续写入被拒绝，原始串得以保留；
 * - 内存缓存让高频更新（如下载进度）不必每次都序列化整表或写盘。
 */
class JsonListStore<T : Any>(
    private val store: StringStore,
    private val key: String,
    private val serializer: KSerializer<List<T>>,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val mutex = Mutex()
    private var cache: List<T>? = null
    private var corrupted = false

    suspend fun read(): List<T> = mutex.withLock { readUnsafe() }

    /**
     * 在锁内基于当前值计算新值并更新内存缓存。
     * @param persist 是否写盘。高频进度更新可传 false，仅在关键节点写盘。
     */
    suspend fun mutate(
        persist: Boolean = true,
        transform: (List<T>) -> List<T>,
    ): List<T> = mutex.withLock {
        if (corrupted) throw StoreCorruptedException()
        val next = transform(readUnsafe())
        cache = next
        if (persist) writeUnsafe(next)
        next
    }

    /** 显式清空：同时解除损坏标记，让用户有办法从损坏状态恢复 */
    suspend fun clear() = mutex.withLock {
        corrupted = false
        cache = emptyList()
        store.put(key, json.encodeToString(serializer, emptyList()))
    }

    private fun readUnsafe(): List<T> {
        cache?.let { return it }
        val raw = store.get(key)
        val value = if (raw == null) {
            emptyList()
        } else {
            try {
                json.decodeFromString(serializer, raw)
            } catch (e: Exception) {
                corrupted = true
                emptyList()
            }
        }
        cache = value
        return value
    }

    private fun writeUnsafe(next: List<T>) {
        if (corrupted) return
        store.put(key, json.encodeToString(serializer, next))
    }
}
