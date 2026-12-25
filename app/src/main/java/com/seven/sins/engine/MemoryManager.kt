package com.seven.sins.engine

import android.util.Log
import com.seven.sins.runtime.DnsCollector
import com.seven.sins.runtime.RuntimePaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class MemoryItem(
    val id: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class MemoryState(
    val enabled: Boolean = true,
    val items: List<MemoryItem> = emptyList()
)

/**
 * Persistent cross-chat Memory store synced directly to ~/.gemini/config/GEMINI.md
 * (and ~/.gemini/GEMINI.md) so agy.va39 automatically injects active memories
 * into every conversation's system prompt!
 */
class MemoryManager(private val paths: RuntimePaths) {
    companion object {
        private const val TAG = "MemoryManager"
        private const val START_MARKER = "<!-- AGY_MOBILE_MEMORY_START -->"
        private const val END_MARKER = "<!-- AGY_MOBILE_MEMORY_END -->"
    }

    private val lock = Any()
    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<MemoryState> = _state.asStateFlow()

    init {
        syncToGeminiRules(_state.value)
    }

    private fun loadFromDisk(): MemoryState = synchronized(lock) {
        try {
            if (!paths.memoriesFile.isFile) return MemoryState()
            val root = JSONObject(paths.memoriesFile.readText())
            val enabled = root.optBoolean("enabled", true)
            val arr = root.optJSONArray("items") ?: JSONArray()
            val list = mutableListOf<MemoryItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("content", "").trim()
                if (text.isNotEmpty()) {
                    list.add(
                        MemoryItem(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            content = text,
                            createdAt = o.optLong("createdAt", System.currentTimeMillis())
                        )
                    )
                }
            }
            MemoryState(enabled = enabled, items = list)
        } catch (t: Throwable) {
            Log.w(TAG, "loadFromDisk failed", t)
            MemoryState()
        }
    }

    private fun saveAndSync(newState: MemoryState) = synchronized(lock) {
        _state.value = newState
        try {
            val arr = JSONArray()
            newState.items.forEach { item ->
                arr.put(JSONObject().apply {
                    put("id", item.id)
                    put("content", item.content)
                    put("createdAt", item.createdAt)
                })
            }
            val root = JSONObject().apply {
                put("enabled", newState.enabled)
                put("items", arr)
            }
            DnsCollector.atomicWrite(paths.memoriesFile, root.toString(2))
        } catch (t: Throwable) {
            Log.w(TAG, "save memories.json failed", t)
        }
        syncToGeminiRules(newState)
    }

    private fun syncToGeminiRules(st: MemoryState) {
        val block = if (st.enabled && st.items.isNotEmpty()) {
            buildString {
                appendLine(START_MARKER)
                appendLine("# Saved User Memories")
                appendLine("Remember and respect these persistent user facts & preferences across all chats:")
                st.items.forEach { item ->
                    append("- ").appendLine(item.content.replace("\n", " "))
                }
                append(END_MARKER)
            }
        } else {
            ""
        }

        for (target in listOf(paths.globalRulesFile, paths.legacyRulesFile)) {
            try {
                val existing = if (target.isFile) target.readText() else ""
                val regex = Regex(
                    """\n*${Regex.escape(START_MARKER)}[\s\S]*?${Regex.escape(END_MARKER)}\n*"""
                )
                val cleaned = regex.replace(existing, "\n").trim()
                val finalContent = when {
                    cleaned.isEmpty() && block.isEmpty() -> ""
                    cleaned.isEmpty() -> "$block\n"
                    block.isEmpty() -> "$cleaned\n"
                    else -> "$cleaned\n\n$block\n"
                }
                if (finalContent.isEmpty() && !target.isFile) continue
                DnsCollector.atomicWrite(target, finalContent)
            } catch (t: Throwable) {
                Log.w(TAG, "sync GEMINI.md failed for ${target.absolutePath}", t)
            }
        }
    }

    fun resyncToRules() = synchronized(lock) {
        syncToGeminiRules(_state.value)
    }

    fun setEnabled(enabled: Boolean) {
        saveAndSync(_state.value.copy(enabled = enabled))
    }

    fun addMemory(content: String) {
        val clean = content.trim()
        if (clean.isEmpty()) return
        val item = MemoryItem(id = UUID.randomUUID().toString(), content = clean)
        saveAndSync(_state.value.copy(items = listOf(item) + _state.value.items))
    }

    fun deleteMemory(id: String) {
        saveAndSync(_state.value.copy(items = _state.value.items.filterNot { it.id == id }))
    }

    fun clearAll() {
        saveAndSync(_state.value.copy(items = emptyList()))
    }
}
