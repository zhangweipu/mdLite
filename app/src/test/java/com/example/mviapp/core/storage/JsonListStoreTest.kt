package com.example.mviapp.core.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Test

class JsonListStoreTest {

    private class InMemoryStringStore : StringStore {
        private val values = mutableMapOf<String, String>()
        override fun get(key: String): String? = values[key]
        override fun put(key: String, value: String) {
            values[key] = value
        }
    }

    private fun newStore(raw: InMemoryStringStore = InMemoryStringStore()): JsonListStore<String> =
        JsonListStore(raw, KEY, ListSerializer(String.serializer()))

    @Test
    fun `concurrent mutations do not lose items`() = runTest {
        val store = newStore()

        coroutineScope {
            repeat(50) { index ->
                launch(Dispatchers.Default) {
                    store.mutate { current -> current + "item-$index" }
                }
            }
        }

        assertEquals(50, store.read().size)
    }

    @Test
    fun `corrupted json is never overwritten`() = runTest {
        val raw = InMemoryStringStore()
        raw.put(KEY, "{\"broken\"")
        val store = JsonListStore(raw, KEY, ListSerializer(String.serializer()))

        assertEquals(emptyList<String>(), store.read())

        var rejected = false
        try {
            store.mutate { it + "new" }
        } catch (e: StoreCorruptedException) {
            rejected = true
        }
        assertEquals(true, rejected)
        // 原始损坏串仍在，没有被空列表覆盖
        assertEquals("{\"broken\"", raw.get(KEY))
    }

    @Test
    fun `clear recovers from corrupted state`() = runTest {
        val raw = InMemoryStringStore()
        raw.put(KEY, "{\"broken\"")
        val store = newStore(raw)

        store.read()
        store.clear()
        val next = store.mutate { it + "restored" }

        assertEquals(listOf("restored"), next)
        assertEquals(listOf("restored"), store.read())
    }

    @Test
    fun `mutate without persist keeps memory value for a later write`() = runTest {
        val store = newStore()

        store.mutate(persist = false) { it + "in-memory" }
        assertEquals(listOf("in-memory"), store.read())

        val next = store.mutate { it + "on-disk" }
        assertEquals(listOf("in-memory", "on-disk"), next)
    }

    private companion object {
        const val KEY = "items"
    }
}
