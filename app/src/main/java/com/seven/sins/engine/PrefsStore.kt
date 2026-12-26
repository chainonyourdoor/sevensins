package com.seven.sins.engine

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

class PrefsStore(context: Context) {
    companion object {
        private const val TAG = "PrefsStore"
    }

    private val stateDir = File(context.filesDir, "state")
    private val prefsFile = File(stateDir, "prefs.json")
    private val daemonCacheFile = File(stateDir, "daemon_cache.json")
    private val lock = Any()

    fun loadPrefs(): UserPrefs = synchronized(lock) {
        try {
            if (!prefsFile.isFile) return UserPrefs()
            val j = JSONObject(prefsFile.readText())
            val fontRaw = j.optString("fontChoice", "SYSTEM")
            val font = when (fontRaw) {
                "SANS", "ANTHROPIC_SANS" -> FontChoice.SANS
                "SERIF", "ANTHROPIC_SERIF" -> FontChoice.SERIF
                else -> FontChoice.SYSTEM
            }
            UserPrefs(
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
                fontChoice = font,
                selectedContainer = j.optString("selectedContainer", "").trim(),
                androidStorageMode = runCatching {
                    AndroidStorageMode.valueOf(j.optString("androidStorageMode", "READ_ONLY"))
                }.getOrDefault(AndroidStorageMode.READ_ONLY),
                daemonUrlOverride = j.optString("daemonUrlOverride", "").trim()
            )
        } catch (t: Throwable) {
            Log.w(TAG, "loadPrefs error", t)
            UserPrefs()
        }
    }

    fun savePrefs(prefs: UserPrefs) = synchronized(lock) {
        try {
            stateDir.mkdirs()
            val j = JSONObject().apply {
                put("themeMode", prefs.themeMode.name)
                put("dynamicColor", prefs.dynamicColor)
                put("colorPalette", prefs.colorPalette.name)
                put("language", prefs.language.name)
                put("fontChoice", prefs.fontChoice.name)
                put("selectedContainer", prefs.selectedContainer)
                put("androidStorageMode", prefs.androidStorageMode.name)
                put("daemonUrlOverride", prefs.daemonUrlOverride)
            }
            val tmp = File(stateDir, ".prefs.tmp.${System.nanoTime()}")
            tmp.writeText(j.toString(2))
            if (!tmp.renameTo(prefsFile)) {
                prefsFile.writeText(j.toString(2))
                tmp.delete()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "savePrefs error", t)
        }
    }

    fun loadDaemonCache(): CachedDaemonSession = synchronized(lock) {
        try {
            if (!daemonCacheFile.isFile) return CachedDaemonSession()
            val j = JSONObject(daemonCacheFile.readText())
            CachedDaemonSession(
                containerName = j.optString("containerName", "").trim(),
                baseUrl = j.optString("baseUrl", "").trim().trimEnd('/'),
                token = j.optString("token", "").trim(),
                deployedSha = j.optString("deployedSha", "").trim()
            )
        } catch (t: Throwable) {
            Log.w(TAG, "loadDaemonCache error", t)
            CachedDaemonSession()
        }
    }

    fun saveDaemonCache(cache: CachedDaemonSession) = synchronized(lock) {
        try {
            stateDir.mkdirs()
            val j = JSONObject().apply {
                put("containerName", cache.containerName)
                put("baseUrl", cache.baseUrl)
                put("token", cache.token)
                put("deployedSha", cache.deployedSha)
            }
            val tmp = File(stateDir, ".daemon_cache.tmp.${System.nanoTime()}")
            tmp.writeText(j.toString(2))
            if (!tmp.renameTo(daemonCacheFile)) {
                daemonCacheFile.writeText(j.toString(2))
                tmp.delete()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "saveDaemonCache error", t)
        }
    }

    fun clearDaemonCache() = synchronized(lock) {
        runCatching { daemonCacheFile.delete() }
    }
}
