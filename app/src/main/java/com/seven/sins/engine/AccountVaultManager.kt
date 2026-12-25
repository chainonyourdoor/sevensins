package com.seven.sins.engine

import android.system.Os
import com.seven.sins.nativecore.SevensinsCore
import com.seven.sins.runtime.RuntimePaths
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class AccountVaultManager(
    private val paths: RuntimePaths,
    private val prefsStore: PrefsStore,
    private val nativeCore: SevensinsCore
) {
    companion object {
        val PROFILE_IDS = listOf("1", "2", "3")

        val AUTH_BUNDLE_FILES = listOf(
            "antigravity-oauth-token-unified",
            "antigravity-oauth-token-unified-session",
            "installation_id",
            "jetski_state.pbtxt",
            "cache/default_project_id.txt",
            "cache/onboarding.json"
        )
    }

    fun normalizeProfileId(raw: String?): String =
        if (raw in PROFILE_IDS) raw!! else "1"

    fun hasAuthToken(dir: File): Boolean {
        val f = File(dir, "antigravity-oauth-token-unified")
        return f.isFile && f.length() > 0L
    }

    fun hasAnyAccountSignedIn(): Boolean {
        if (hasAuthToken(paths.mainAppDataDir)) return true
        return PROFILE_IDS.any { hasAuthToken(paths.profileVaultAppDir(it)) }
    }

    fun tokenMtimeMs(dir: File): Long {
        val f = File(dir, "antigravity-oauth-token-unified")
        return if (f.isFile && f.length() > 0L) f.lastModified() else 0L
    }

    fun copyAuthBundle(srcDir: File, dstDir: File, removeMissing: Boolean) {
        dstDir.mkdirs()
        for (rel in AUTH_BUNDLE_FILES) {
            val src = File(srcDir, rel)
            val dst = File(dstDir, rel)
            if (src.isFile) {
                dst.parentFile?.mkdirs()
                val tmp = File(dst.parentFile, ".${dst.name}.swap.${System.nanoTime()}")
                src.copyTo(tmp, overwrite = true)
                try {
                    Os.chmod(tmp.absolutePath, 0x180)
                } catch (_: Throwable) {
                }
                if (!tmp.renameTo(dst)) {
                    src.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
            } else if (removeMissing && dst.exists()) {
                dst.delete()
            }
        }
    }

    fun ensureProfileReady(profileId: String, prefs: UserPrefs) {
        val id = normalizeProfileId(profileId)
        val vDir = paths.profileVaultAppDir(id)
        vDir.mkdirs()
        if (!hasAuthToken(vDir)) {
            val liveOwner = normalizeProfileId(prefs.tokenOwner)
            if (liveOwner == id && hasAuthToken(paths.mainAppDataDir)) {
                copyAuthBundle(paths.mainAppDataDir, vDir, removeMissing = false)
            }
        }
    }

    fun syncLiveAuthToVault(ownerId: String, prefs: UserPrefs) {
        val id = normalizeProfileId(ownerId)
        ensureProfileReady(id, prefs)
        if (hasAuthToken(paths.mainAppDataDir)) {
            copyAuthBundle(paths.mainAppDataDir, paths.profileVaultAppDir(id), removeMissing = false)
        }
    }

    fun activateProfileAuth(targetId: String, prefs: UserPrefs): Pair<Boolean, UserPrefs> {
        val target = normalizeProfileId(targetId)
        PROFILE_IDS.forEach { ensureProfileReady(it, prefs) }

        val prevOwner = normalizeProfileId(prefs.tokenOwner)
        val targetVault = paths.profileVaultAppDir(target)

        if (prevOwner != target && hasAuthToken(paths.mainAppDataDir)) {
            copyAuthBundle(paths.mainAppDataDir, paths.profileVaultAppDir(prevOwner), removeMissing = false)
        }

        val vaultMtime = tokenMtimeMs(targetVault)
        val liveMtime = tokenMtimeMs(paths.mainAppDataDir)

        if (vaultMtime <= 0L) {
            if (prevOwner == target && liveMtime > 0L) {
                copyAuthBundle(paths.mainAppDataDir, targetVault, removeMissing = false)
                val updated = prefs.copy(tokenOwner = target, activeProfile = target)
                prefsStore.savePrefs(updated)
                return true to updated
            }
            return false to prefs
        }

        if (prevOwner != target || liveMtime <= 0L || vaultMtime > liveMtime) {
            copyAuthBundle(targetVault, paths.mainAppDataDir, removeMissing = true)
        } else if (liveMtime > vaultMtime) {
            copyAuthBundle(paths.mainAppDataDir, targetVault, removeMissing = false)
        }

        val updated = prefs.copy(tokenOwner = target, activeProfile = target)
        prefsStore.savePrefs(updated)
        return true to updated
    }

    fun commitFreshLoginToProfile(profileId: String, email: String?, prefs: UserPrefs): UserPrefs {
        val id = normalizeProfileId(profileId)
        val vaultDir = paths.profileVaultAppDir(id)
        if (hasAuthToken(vaultDir)) {
            copyAuthBundle(vaultDir, paths.mainAppDataDir, removeMissing = true)
        }
        val emails = prefs.profileEmails.toMutableMap()
        if (!email.isNullOrBlank()) {
            emails[id] = email
        }
        val updated = prefs.copy(
            activeProfile = id,
            tokenOwner = id,
            profileEmails = emails
        )
        prefsStore.savePrefs(updated)
        return updated
    }

    fun clearProfile(profileId: String, prefs: UserPrefs): UserPrefs {
        val id = normalizeProfileId(profileId)
        val vaultDir = paths.profileVaultAppDir(id)
        for (rel in AUTH_BUNDLE_FILES) {
            File(vaultDir, rel).delete()
        }
        if (prefs.tokenOwner == id) {
            for (rel in AUTH_BUNDLE_FILES) {
                File(paths.mainAppDataDir, rel).delete()
            }
        }
        val emails = prefs.profileEmails.toMutableMap().apply { remove(id) }
        val updated = prefs.copy(profileEmails = emails)
        prefsStore.savePrefs(updated)
        return updated
    }

    fun exportVaultZip(outputStream: OutputStream, prefs: UserPrefs): Int {
        syncLiveAuthToVault(prefs.activeProfile, prefs)
        val tmpZip = File.createTempFile("vault-exp-", ".zip", paths.cacheDir)
        try {
            val count = nativeCore.exportVaultZip(
                tmpZip.absolutePath,
                prefs.activeProfile,
                prefs.profileEmails
            )
            tmpZip.inputStream().use { it.copyTo(outputStream) }
            return count
        } finally {
            tmpZip.delete()
        }
    }

    fun importVaultZip(inputStream: InputStream, currentPrefs: UserPrefs): Pair<Int, UserPrefs> {
        val tmpZip = File.createTempFile("vault-imp-", ".zip", paths.cacheDir)
        try {
            tmpZip.outputStream().use { inputStream.copyTo(it) }
            val res = nativeCore.importVaultZip(tmpZip.absolutePath)
            val emails = currentPrefs.profileEmails.toMutableMap()
            res.profileEmails.forEach { (k, v) ->
                if (k in PROFILE_IDS && v.isNotBlank()) emails[k] = v
            }
            val updated = currentPrefs.copy(
                activeProfile = res.activeProfile,
                tokenOwner = res.activeProfile,
                profileEmails = emails
            )
            prefsStore.savePrefs(updated)
            return res.importedCount to updated
        } finally {
            tmpZip.delete()
        }
    }
}
