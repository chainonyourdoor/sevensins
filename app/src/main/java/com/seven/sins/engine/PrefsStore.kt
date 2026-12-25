package com.seven.sins.engine

import android.util.Log
import com.seven.sins.runtime.DnsCollector
import com.seven.sins.runtime.RuntimePaths
import org.json.JSONArray
import org.json.JSONObject

data class SavedTurnAttachments(
    val ts: Long,
    val promptPreview: String,
    val attachments: List<AttachmentMeta>
)

class PrefsStore(private val paths: RuntimePaths) {
    companion object {
        private const val TAG = "PrefsStore"
    }

    private val lock = Any()

    fun loadPrefs(): UserPrefs = synchronized(lock) {
        try {
            if (!paths.prefsFile.isFile) return UserPrefs()
            val j = JSONObject(paths.prefsFile.readText())
            val emails = mutableMapOf<String, String>()
            j.optJSONObject("profileEmails")?.let { pe ->
                pe.keys().forEach { k ->
                    val v = pe.optString(k, "")
                    if (v.isNotBlank()) emails[k] = v
                }
            }
            UserPrefs(
                model = j.optString("model", "").ifBlank { null },
                thoughtLevel = j.optString("thought_level", "").ifBlank { null },
                mode = j.optString("mode", "").ifBlank { null },
                autoApprove = j.optBoolean("autoApprove", false),
                activeProfile = j.optString("activeProfile", "1").ifBlank { "1" },
                tokenOwner = j.optString("tokenOwner", "1").ifBlank { "1" },
                profileEmails = emails,
                themeMode = runCatching {
                    ThemeMode.valueOf(j.optString("themeMode", "DARK"))
                }.getOrDefault(ThemeMode.DARK),
                dynamicColor = j.optBoolean("dynamicColor", false),
                colorPalette = runCatching {
                    ColorPalette.valueOf(j.optString("colorPalette", "PERIWINKLE"))
                }.getOrDefault(ColorPalette.PERIWINKLE),
                language = runCatching {
                    AppLang.valueOf(j.optString("language", "AUTO"))
                }.getOrDefault(AppLang.AUTO),
                fontChoice = runCatching {
                    FontChoice.valueOf(j.optString("fontChoice", "SYSTEM"))
                }.getOrDefault(FontChoice.SYSTEM),
                lastCwd = j.optString("lastCwd", "").ifBlank { null },
                engineMode = runCatching {
                    EngineMode.valueOf(j.optString("engineMode", "STANDALONE"))
                }.getOrDefault(EngineMode.STANDALONE),
                localServerUrl = j.optString("localServerUrl", "http://127.0.0.1:8787")
                    .ifBlank { "http://127.0.0.1:8787" }
            )
        } catch (t: Throwable) {
            Log.w(TAG, "loadPrefs error", t)
            UserPrefs()
        }
    }

    fun savePrefs(prefs: UserPrefs) = synchronized(lock) {
        try {
            val j = JSONObject().apply {
                prefs.model?.let { put("model", it) }
                prefs.thoughtLevel?.let { put("thought_level", it) }
                prefs.mode?.let { put("mode", it) }
                put("autoApprove", prefs.autoApprove)
                put("activeProfile", prefs.activeProfile)
                put("tokenOwner", prefs.tokenOwner)
                put("profileEmails", JSONObject(prefs.profileEmails))
                put("themeMode", prefs.themeMode.name)
                put("dynamicColor", prefs.dynamicColor)
                put("colorPalette", prefs.colorPalette.name)
                put("language", prefs.language.name)
                put("fontChoice", prefs.fontChoice.name)
                prefs.lastCwd?.let { put("lastCwd", it) }
                put("engineMode", prefs.engineMode.name)
                put("localServerUrl", prefs.localServerUrl)
            }
            DnsCollector.atomicWrite(paths.prefsFile, j.toString(2))
        } catch (t: Throwable) {
            Log.w(TAG, "savePrefs error", t)
        }
    }

    fun loadSessionAttachments(): MutableMap<String, MutableList<SavedTurnAttachments>> = synchronized(lock) {
        val out = mutableMapOf<String, MutableList<SavedTurnAttachments>>()
        try {
            if (!paths.attachmentsFile.isFile) return out
            val root = JSONObject(paths.attachmentsFile.readText())
            val bySession = root.optJSONObject("bySession") ?: return out
            bySession.keys().forEach { sid ->
                val arr = bySession.optJSONArray(sid) ?: return@forEach
                val list = mutableListOf<SavedTurnAttachments>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val attsArr = item.optJSONArray("attachments") ?: JSONArray()
                    val atts = mutableListOf<AttachmentMeta>()
                    for (k in 0 until attsArr.length()) {
                        val a = attsArr.optJSONObject(k) ?: continue
                        atts.add(
                            AttachmentMeta(
                                id = a.optString("id"),
                                name = a.optString("name"),
                                savedName = a.optString("savedName"),
                                path = a.optString("path"),
                                mimeType = a.optString("mimeType"),
                                size = a.optLong("size"),
                                kind = runCatching {
                                    AttachmentKind.valueOf(a.optString("kind", "FILE"))
                                }.getOrDefault(AttachmentKind.FILE),
                                sentNative = a.optBoolean("sentNative", false)
                            )
                        )
                    }
                    list.add(
                        SavedTurnAttachments(
                            ts = item.optLong("ts"),
                            promptPreview = item.optString("promptPreview"),
                            attachments = atts
                        )
                    )
                }
                out[sid] = list
            }
        } catch (t: Throwable) {
            Log.w(TAG, "loadSessionAttachments error", t)
        }
        out
    }

    fun saveSessionAttachments(map: Map<String, List<SavedTurnAttachments>>) = synchronized(lock) {
        try {
            val bySession = JSONObject()
            for ((sid, turns) in map) {
                val arr = JSONArray()
                for (t in turns) {
                    val attsArr = JSONArray()
                    for (a in t.attachments) {
                        attsArr.put(JSONObject().apply {
                            put("id", a.id)
                            put("name", a.name)
                            put("savedName", a.savedName)
                            put("path", a.path)
                            put("mimeType", a.mimeType)
                            put("size", a.size)
                            put("kind", a.kind.name)
                            put("sentNative", a.sentNative)
                        })
                    }
                    arr.put(JSONObject().apply {
                        put("ts", t.ts)
                        put("promptPreview", t.promptPreview)
                        put("attachments", attsArr)
                    })
                }
                bySession.put(sid, arr)
            }
            val root = JSONObject().put("bySession", bySession)
            DnsCollector.atomicWrite(paths.attachmentsFile, root.toString(2))
        } catch (t: Throwable) {
            Log.w(TAG, "saveSessionAttachments error", t)
        }
    }
}
