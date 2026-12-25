package com.seven.sins.runtime

import android.content.Context
import android.util.Log
import com.seven.sins.nativecore.CoreException
import com.seven.sins.nativecore.ProgressCallback
import com.seven.sins.nativecore.RuntimeStatus
import com.seven.sins.nativecore.SevensinsCore
import com.seven.sins.nativecore.ToolPackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

data class RuntimeInstallState(
    val coreReady: Boolean = false,
    val bootstrapReady: Boolean = false,
    val envReady: Boolean = false,
    val busy: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val notice: String? = null,
    val error: String? = null,
    val agyVersion: String = "",
    val installedPackages: Set<String> = emptySet(),
    val toolsCount: Int = 0,
    val glibcBytes: Long = 0L,
    val usrBytes: Long = 0L,
    val toolPacks: List<ToolPackInfo> = emptyList()
)

class RuntimeInstaller(
    private val context: Context,
    private val paths: RuntimePaths
) {
    companion object {
        private const val TAG = "RuntimeInstaller"
    }

    val core: SevensinsCore = SevensinsCore(
        appDataDir = paths.appDataDir.absolutePath,
        filesDir = paths.filesDir.absolutePath,
        cacheDir = paths.cacheDir.absolutePath,
        glibcDir = paths.glibcDir.absolutePath,
        usrDir = paths.usrDir.absolutePath,
        homeDir = paths.homeDir.absolutePath
    )

    private val taskMutex = Mutex()

    private val _state = MutableStateFlow(
        RuntimeInstallState(toolPacks = runCatching { core.toolPacks() }.getOrDefault(emptyList()))
    )
    val state: StateFlow<RuntimeInstallState> = _state.asStateFlow()

    private fun readAssetBytes(path: String): ByteArray =
        runCatching { context.assets.open(path).use { it.readBytes() } }.getOrDefault(ByteArray(0))

    private fun vpkgScripts(): Pair<ByteArray, ByteArray> =
        readAssetBytes("vpkg/debs.py") to readAssetBytes("vpkg/pkg.py")

    private fun applyStatus(status: RuntimeStatus, keepNotice: Boolean = true) {
        _state.value = _state.value.copy(
            coreReady = status.coreReady,
            bootstrapReady = status.bootstrapReady,
            envReady = status.envReady,
            agyVersion = status.agyVersion,
            installedPackages = status.installedPackages.toSet(),
            toolsCount = status.toolsCount,
            glibcBytes = status.glibcBytes,
            usrBytes = status.usrBytes,
            notice = if (keepNotice) _state.value.notice else null
        )
    }

    suspend fun refreshOnBoot(): RuntimeInstallState = withContext(Dispatchers.IO) {
        paths.ensureBaseDirs()
        DnsCollector.writeNetworkConfigs(context, paths)
        DnsCollector.registerNetworkWatcher(context, paths)
        val status = core.status()
        if (status.envReady || status.bootstrapReady) {
            val (debsPy, pkgPy) = vpkgScripts()
            runCatching { core.syncVpkg(debsPy, pkgPy) }
        }
        if (status.coreReady || status.envReady) {
            runCatching { core.syncShims(false) }
        }
        applyStatus(status, keepNotice = false)
        _state.value
    }

    suspend fun refreshStatus(): RuntimeInstallState = withContext(Dispatchers.IO) {
        applyStatus(core.status())
        _state.value
    }

    fun installedToolsCount(): Int = _state.value.toolsCount

    fun formatBytes(bytes: Long): String = core.formatBytes(bytes)

    fun cancelActiveTask() {
        core.cancel()
    }

    suspend fun installAntigravityCore(): Result<String> = runTask("Downloading Antigravity Core…") { cb ->
        paths.ensureBaseDirs()
        val version = core.installAntigravityCore(cb)
        DnsCollector.writeNetworkConfigs(context, paths)
        DnsCollector.registerNetworkWatcher(context, paths)
        version to "Antigravity Core ($version) installed."
    }

    suspend fun installLinuxBase(reinstall: Boolean): Result<Int> = runTask(
        if (reinstall) "Reinstalling Linux base…" else "Downloading Linux base…"
    ) { cb ->
        paths.ensureBaseDirs()
        val (debsPy, pkgPy) = vpkgScripts()
        val count = core.installLinuxBase(reinstall, debsPy, pkgPy, cb)
        DnsCollector.writeNetworkConfigs(context, paths)
        count to if (reinstall) "Linux base reinstalled." else "Linux base installed."
    }

    suspend fun installPackages(names: List<String>, reinstall: Boolean = false): Result<Int> =
        runTask("Preparing package install…") { cb ->
            val (debsPy, pkgPy) = vpkgScripts()
            core.syncVpkg(debsPy, pkgPy)
            val count = core.installPackages(names, reinstall, cb)
            val msg = if (count == 0) {
                "Requested packages are already installed."
            } else {
                "Installed $count package(s)."
            }
            count to msg
        }

    suspend fun upgradePackages(): Result<Int> = runTask("Checking package updates…") { cb ->
        val (debsPy, pkgPy) = vpkgScripts()
        core.syncVpkg(debsPy, pkgPy)
        val count = core.upgradePackages(cb)
        val msg = if (count == 0) {
            "All packages are up to date."
        } else {
            "Upgraded $count package(s)."
        }
        count to msg
    }

    suspend fun removeAntigravityCore(): Result<Unit> = runTask("Removing Antigravity Core…") { _ ->
        core.removeAntigravityCore()
        Unit to "Antigravity Core removed."
    }

    suspend fun removeLinuxBase(): Result<Unit> = runTask("Removing Linux base…") { _ ->
        core.removeLinuxBase()
        Unit to "Linux base removed."
    }

    private suspend fun <T> runTask(
        initialLabel: String,
        block: (ProgressCallback) -> Pair<T, String>
    ): Result<T> = withContext(Dispatchers.IO) {
        if (!taskMutex.tryLock()) {
            return@withContext Result.failure(IllegalStateException("Another runtime task is running"))
        }
        try {
            _state.value = _state.value.copy(
                busy = true,
                progress = 0.02f,
                statusText = initialLabel,
                notice = null,
                error = null
            )
            CoreForegroundService.startOrUpdate(
                context = context,
                title = "sevensins",
                body = initialLabel,
                busy = true
            )
            val callback = object : ProgressCallback {
                override fun onProgress(progress: Float, message: String) {
                    _state.value = _state.value.copy(
                        progress = progress.coerceIn(0f, 1f),
                        statusText = message
                    )
                }
            }
            val (value, notice) = block(callback)
            applyStatus(core.status(), keepNotice = false)
            _state.value = _state.value.copy(
                busy = false,
                progress = 1f,
                statusText = "",
                notice = notice,
                error = null
            )
            Result.success(value)
        } catch (_: CoreException.Cancelled) {
            applyStatus(core.status(), keepNotice = false)
            _state.value = _state.value.copy(
                busy = false,
                progress = 0f,
                statusText = "",
                notice = "Cancelled.",
                error = null
            )
            Result.failure(InterruptedException("Cancelled"))
        } catch (t: Throwable) {
            Log.e(TAG, "Runtime task failed", t)
            val msg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            applyStatus(core.status(), keepNotice = false)
            _state.value = _state.value.copy(
                busy = false,
                progress = 0f,
                statusText = "",
                notice = null,
                error = msg
            )
            Result.failure(t)
        } finally {
            taskMutex.unlock()
            CoreForegroundService.stop(context)
        }
    }
}
