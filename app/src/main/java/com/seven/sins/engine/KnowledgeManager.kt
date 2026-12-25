package com.seven.sins.engine

import android.content.Context
import android.util.Log
import com.seven.sins.runtime.DnsCollector
import com.seven.sins.runtime.RuntimePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class KnowledgeState(
    val skills: List<String> = emptyList(),
    val hasGlobalRules: Boolean = false,
    val swarmEnabled: Boolean = false,
    val toolsCount: Int = 0,
    val syncing: Boolean = false,
    val lastSyncedAt: Long = 0L,
    val lastSyncSource: String? = null
)

/**
 * Manages Standalone knowledge parity with Termux server:
 * - Auto-seeds bundled skills, GEMINI.md global rules, plugins (swarm), MCP config,
 *   settings.json (allowNonWorkspaceAccess + trustedWorkspaces), and .gitconfig from APK assets.
 * - Supports 1-tap live sync from Termux `agy-web` (/api/sync/knowledge).
 * - Supports portable Knowledge .zip import/export (compatible with sevensins-knowledge.zip).
 * Always preserves MemoryManager's AGY_MOBILE_MEMORY block inside GEMINI.md!
 */
class KnowledgeManager(
    private val context: Context,
    private val paths: RuntimePaths,
    private val memoryManager: MemoryManager
) {
    companion object {
        private const val TAG = "KnowledgeManager"
        private val MEMORY_BLOCK_REGEX = Regex(
            """\n*<!-- AGY_MOBILE_MEMORY_START -->[\s\S]*?<!-- AGY_MOBILE_MEMORY_END -->\n*"""
        )
        private val ALLOWED_IMPORT_PREFIXES = listOf(
            ".gemini/config/",
            ".gemini/antigravity-cli/settings.json",
            "GEMINI.md",
            ".gitconfig"
        )
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(scanDiskState())
    val state: StateFlow<KnowledgeState> = _state.asStateFlow()

    fun refreshState() {
        _state.value = scanDiskState(
            syncing = _state.value.syncing,
            lastSyncedAt = _state.value.lastSyncedAt,
            lastSyncSource = _state.value.lastSyncSource
        )
    }

    private fun scanDiskState(
        syncing: Boolean = false,
        lastSyncedAt: Long = 0L,
        lastSyncSource: String? = null
    ): KnowledgeState {
        val skills = runCatching {
            paths.skillsDir.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.map { it.name }
                ?.sorted()
                ?: emptyList()
        }.getOrDefault(emptyList())

        val hasRules = (paths.globalRulesFile.isFile && paths.globalRulesFile.length() > 0L) ||
            (paths.homeRulesFile.isFile && paths.homeRulesFile.length() > 0L)

        val swarmEnabled = runCatching {
            if (!paths.configJsonFile.isFile) false
            else JSONObject(paths.configJsonFile.readText())
                .optJSONObject("plugins")
                ?.optJSONObject("swarm")
                ?.optBoolean("enabled", false) == true
        }.getOrDefault(false)

        val toolsCount = runCatching {
            paths.usrBinDir.listFiles()?.size ?: 0
        }.getOrDefault(0)

        return KnowledgeState(
            skills = skills,
            hasGlobalRules = hasRules,
            swarmEnabled = swarmEnabled,
            toolsCount = toolsCount,
            syncing = syncing,
            lastSyncedAt = lastSyncedAt,
            lastSyncSource = lastSyncSource
        )
    }

    suspend fun ensureBundledSeeded(force: Boolean = false) = withContext(Dispatchers.IO) {
        try {
            paths.ensureBaseDirs()
            val manifestRaw = runCatching {
                context.assets.open("knowledge/manifest.json").bufferedReader().use { it.readText() }
            }.getOrNull()

            if (manifestRaw.isNullOrBlank()) {
                ensureDefaultSettings()
                refreshState()
                return@withContext
            }

            val manifest = JSONObject(manifestRaw)
            val version = manifest.optString("version", "")
            val installedVer = if (paths.knowledgeMarkerFile.isFile) {
                paths.knowledgeMarkerFile.readText().trim()
            } else ""
            val hasSkills = (paths.skillsDir.listFiles()?.count { it.isDirectory } ?: 0) > 0

            if (!force && version.isNotBlank() && installedVer == version && hasSkills && paths.settingsJsonFile.isFile) {
                refreshState()
                return@withContext
            }

            val filesArr = manifest.optJSONArray("files") ?: JSONArray()
            for (i in 0 until filesArr.length()) {
                val entryObj = filesArr.optJSONObject(i)
                val targetRel = (entryObj?.optString("target", "") ?: filesArr.optString(i, ""))
                    .trimStart('/').removePrefix("./")
                val assetRel = (entryObj?.optString("asset", "") ?: targetRel)
                    .trimStart('/').removePrefix("./")
                if (targetRel.isBlank() || targetRel.contains("..") || assetRel.isBlank() || assetRel.contains("..")) continue
                val content = runCatching {
                    context.assets.open("knowledge/$assetRel").bufferedReader().use { it.readText() }
                }.getOrNull() ?: continue
                applyKnowledgeFile(targetRel, content)
            }

            ensureDefaultSettings()
            memoryManager.resyncToRules()
            if (version.isNotBlank()) {
                DnsCollector.atomicWrite(paths.knowledgeMarkerFile, version)
            }
            _state.value = scanDiskState(
                lastSyncedAt = System.currentTimeMillis(),
                lastSyncSource = "bundled"
            )
            Log.i(TAG, "Seeded bundled knowledge ($version): ${_state.value.skills.size} skills")
        } catch (t: Throwable) {
            Log.w(TAG, "ensureBundledSeeded warning", t)
            refreshState()
        }
    }

    suspend fun syncFromTermuxBridge(bridgeUrl: String): Result<Int> = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(syncing = true)
        try {
            val base = bridgeUrl.trim().trimEnd('/').ifBlank { "http://127.0.0.1:8787" }
            val norm = if (base.startsWith("http://") || base.startsWith("https://")) base else "http://$base"
            val req = Request.Builder().url("$norm/api/sync/knowledge").get().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 404) {
                    throw IllegalStateException("Termux agy-web perlu di-restart (`agy-web restart`) untuk aktifkan endpoint sync.")
                }
                if (!resp.isSuccessful) {
                    throw RuntimeException("Sync gagal (HTTP ${resp.code}): ${raw.take(160)}")
                }
                val j = JSONObject(raw)
                val filesArr = j.optJSONArray("files") ?: JSONArray()
                if (filesArr.length() == 0) {
                    throw IllegalStateException("Tidak ada file knowledge/skills ditemukan di Termux server.")
                }
                paths.ensureBaseDirs()
                for (i in 0 until filesArr.length()) {
                    val item = filesArr.optJSONObject(i) ?: continue
                    val rel = item.optString("path", "").trimStart('/').removePrefix("./")
                    val content = item.optString("content", "")
                    if (isAllowedKnowledgeRel(rel)) {
                        applyKnowledgeFile(rel, content)
                    }
                }
                ensureDefaultSettings()
                memoryManager.resyncToRules()
                val updated = scanDiskState(
                    syncing = false,
                    lastSyncedAt = System.currentTimeMillis(),
                    lastSyncSource = "termux"
                )
                _state.value = updated
                Result.success(updated.skills.size)
            }
        } catch (t: Throwable) {
            _state.value = _state.value.copy(syncing = false)
            Result.failure(t)
        }
    }

    suspend fun importKnowledgeZip(inputStream: InputStream): Result<Int> = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(syncing = true)
        try {
            paths.ensureBaseDirs()
            var importedCount = 0
            ZipInputStream(inputStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val rel = entry.name.trimStart('/').removePrefix("./")
                    if (!entry.isDirectory && isAllowedKnowledgeRel(rel)) {
                        val bytes = zis.readBytes()
                        if (bytes.size <= 512 * 1024 && bytes.take(4096).none { it == 0.toByte() }) {
                            applyKnowledgeFile(rel, bytes.toString(Charsets.UTF_8))
                            importedCount++
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            if (importedCount == 0) {
                throw IllegalArgumentException("ZIP tidak berisi file skills/GEMINI.md/config yang valid.")
            }
            ensureDefaultSettings()
            memoryManager.resyncToRules()
            val updated = scanDiskState(
                syncing = false,
                lastSyncedAt = System.currentTimeMillis(),
                lastSyncSource = "zip"
            )
            _state.value = updated
            Result.success(updated.skills.size)
        } catch (t: Throwable) {
            _state.value = _state.value.copy(syncing = false)
            Result.failure(t)
        }
    }

    suspend fun exportKnowledgeZip(outputStream: OutputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            var count = 0
            ZipOutputStream(outputStream).use { zos ->
                fun addFile(file: File, rel: String) {
                    if (!file.isFile) return
                    zos.putNextEntry(ZipEntry(rel))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                    count++
                }
                fun addTree(dir: File, prefix: String) {
                    if (!dir.isDirectory) return
                    dir.walkTopDown().forEach { f ->
                        if (f.isFile && !f.name.startsWith(".")) {
                            val sub = f.relativeTo(dir).path.replace('\\', '/')
                            addFile(f, "$prefix/$sub")
                        }
                    }
                }
                addTree(paths.skillsDir, ".gemini/config/skills")
                addTree(paths.projectsDir, ".gemini/config/projects")
                addFile(paths.globalRulesFile, ".gemini/config/GEMINI.md")
                addFile(paths.homeRulesFile, "GEMINI.md")
                addFile(paths.configJsonFile, ".gemini/config/config.json")
                addFile(paths.mcpConfigFile, ".gemini/config/mcp_config.json")
                addFile(paths.settingsJsonFile, ".gemini/antigravity-cli/settings.json")
                addFile(paths.gitConfigFile, ".gitconfig")
            }
            count
        }
    }

    private fun isAllowedKnowledgeRel(rel: String): Boolean {
        if (rel.isBlank() || rel.contains("..")) return false
        return ALLOWED_IMPORT_PREFIXES.any { pref ->
            if (pref.endsWith("/")) rel.startsWith(pref) else rel == pref
        }
    }

    private fun applyKnowledgeFile(rel: String, rawContent: String) {
        when (rel) {
            ".gemini/config/GEMINI.md", "GEMINI.md" -> {
                val baseRules = MEMORY_BLOCK_REGEX.replace(rawContent, "\n").trim()
                val text = if (baseRules.isNotEmpty()) "$baseRules\n" else ""
                DnsCollector.atomicWrite(paths.globalRulesFile, text)
                DnsCollector.atomicWrite(paths.legacyRulesFile, text)
                DnsCollector.atomicWrite(paths.homeRulesFile, text)
            }
            ".gemini/antigravity-cli/settings.json" -> {
                val normalized = normalizeSettingsJson(rawContent)
                DnsCollector.atomicWrite(paths.settingsJsonFile, normalized)
            }
            ".gitconfig" -> {
                val sanitized = sanitizeGitConfig(rawContent)
                if (sanitized.isNotBlank()) {
                    DnsCollector.atomicWrite(paths.gitConfigFile, sanitized)
                }
            }
            else -> {
                val dst = File(paths.homeDir, rel)
                DnsCollector.atomicWrite(dst, rawContent)
            }
        }
    }

    private fun ensureDefaultSettings() {
        if (!paths.settingsJsonFile.isFile) {
            val defaultSettings = normalizeSettingsJson(
                """{"allowNonWorkspaceAccess": true, "model": "Gemini 4 Neon (XHigh)"}"""
            )
            DnsCollector.atomicWrite(paths.settingsJsonFile, defaultSettings)
        }
        if (!paths.configJsonFile.isFile) {
            DnsCollector.atomicWrite(
                paths.configJsonFile,
                """{"plugins":{"swarm":{"enabled":true}}}""" + "\n"
            )
        }
    }

    private fun normalizeSettingsJson(raw: String): String {
        val obj = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        obj.put("allowNonWorkspaceAccess", true)
        val homePath = paths.homeDir.absolutePath
        val existing = obj.optJSONArray("trustedWorkspaces") ?: JSONArray()
        val dedup = linkedSetOf<String>()
        for (i in 0 until existing.length()) {
            val item = existing.optString(i, "").trim()
            if (item.isNotBlank()) {
                dedup.add(item.replace("/data/data/com.termux/files/home", homePath))
            }
        }
        dedup.add(homePath)
        dedup.add("/storage/emulated/0")
        val outArr = JSONArray()
        dedup.forEach { outArr.put(it) }
        obj.put("trustedWorkspaces", outArr)
        return obj.toString(2) + "\n"
    }

    private fun sanitizeGitConfig(raw: String): String {
        val out = StringBuilder()
        var allow = true
        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[")) {
                val sec = trimmed.removePrefix("[").substringBefore("]").substringBefore(" ").lowercase()
                allow = sec !in setOf("credential", "http", "url")
            }
            if (allow) out.appendLine(line)
        }
        return out.toString().trim().let { if (it.isNotEmpty()) "$it\n" else "" }
    }
}
