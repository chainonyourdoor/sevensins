package com.seven.sins.runtime

import android.content.Context
import java.io.File

class RuntimePaths(context: Context) {
    private val appCtx = context.applicationContext

    val appDataDir: File = File("/data/data/${appCtx.packageName}")
    val filesDir: File = File(appDataDir, "files").apply { mkdirs() }
    val cacheDir: File = appCtx.cacheDir

    val glibcDir: File = run {
        appCtx.getDir("glibc00", Context.MODE_PRIVATE)
        File(appDataDir, "app_glibc00")
    }
    val glibcLibDir: File = File(glibcDir, "lib")
    val glibcBinDir: File = File(glibcDir, "bin")
    val glibcEtcDir: File = File(glibcDir, "etc")
    val glibcTlsDir: File = File(glibcEtcDir, "tls")

    val loaderBin: File = File(glibcLibDir, "ld-linux-aarch64.so.1")
    val agyBin: File = File(glibcBinDir, "agy.va39")
    val lseCompatLib: File = File(glibcLibDir, "liblse_compat.so")
    val certFile: File = File(glibcTlsDir, "cert.pem")
    val shellWrapper: File = File(glibcBinDir, "agy-shell.sh")
    val agyWrapper: File = File(glibcBinDir, "agy")

    val fallbackEtcDir: File = File(filesDir, "etc")

    val runtimeDir: File = File(filesDir, "runtime")
    val runtimeBinDir: File = File(runtimeDir, "bin")

    val usrDir: File = run {
        appCtx.getDir("u", Context.MODE_PRIVATE)
        File(appDataDir, "app_u")
    }
    val usrBinDir: File = File(usrDir, "bin")
    val usrLibDir: File = File(usrDir, "lib")
    val usrTmpDir: File = File(usrDir, "tmp")
    val usrCertFile: File = File(usrDir, "etc/tls/cert.pem")
    val bashBin: File = File(usrBinDir, "bash")
    val usrAgyWrapper: File = File(usrBinDir, "agy")
    val termuxExecLib: File = File(usrLibDir, "libtermux-exec.so")

    val homeDir: File = run {
        appCtx.getDir("hm", Context.MODE_PRIVATE)
        File(appDataDir, "app_hm")
    }
    val geminiDir: File = File(homeDir, ".gemini")
    val geminiConfigDir: File = File(geminiDir, "config")
    val skillsDir: File = File(geminiConfigDir, "skills")
    val projectsDir: File = File(geminiConfigDir, "projects")
    val configJsonFile: File = File(geminiConfigDir, "config.json")
    val mcpConfigFile: File = File(geminiConfigDir, "mcp_config.json")
    val mainAppDataDir: File = File(geminiDir, "antigravity-cli")
    val settingsJsonFile: File = File(mainAppDataDir, "settings.json")
    val gitConfigFile: File = File(homeDir, ".gitconfig")
    val profilesDir: File = File(homeDir, ".agy-profiles")
    val uploadsDir: File = File(filesDir, "uploads")
    val stateDir: File = File(filesDir, "state")

    val coreMarkerFile: File = File(glibcDir, ".core_version")
    val envMarkerFile: File = File(usrDir, ".env_version")
    val knowledgeMarkerFile: File = File(stateDir, ".knowledge_version")
    val prefsFile: File = File(stateDir, "prefs.json")
    val attachmentsFile: File = File(stateDir, "attachments.json")
    val memoriesFile: File = File(stateDir, "memories.json")
    val globalRulesFile: File = File(geminiConfigDir, "GEMINI.md")
    val legacyRulesFile: File = File(geminiDir, "GEMINI.md")
    val homeRulesFile: File = File(homeDir, "GEMINI.md")

    fun ensureBaseDirs() {
        listOf(
            filesDir, glibcDir, glibcLibDir, glibcBinDir, glibcEtcDir, glibcTlsDir,
            fallbackEtcDir, runtimeDir, runtimeBinDir, usrTmpDir,
            homeDir, geminiDir, geminiConfigDir, skillsDir, projectsDir,
            mainAppDataDir, profilesDir, uploadsDir, stateDir
        ).forEach { if (!it.exists()) it.mkdirs() }
    }

    fun profileVaultHome(profileId: String): File = File(profilesDir, profileId)

    fun profileVaultAppDir(profileId: String): File =
        File(profileVaultHome(profileId), ".gemini/antigravity-cli")
}
