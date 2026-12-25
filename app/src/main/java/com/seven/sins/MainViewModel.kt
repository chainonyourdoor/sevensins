package com.seven.sins

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.seven.sins.engine.AcpEngine
import com.seven.sins.engine.AccountVaultManager
import com.seven.sins.engine.AppLang
import com.seven.sins.engine.AttachmentMeta
import com.seven.sins.engine.ColorPalette
import com.seven.sins.engine.DirEntry
import com.seven.sins.engine.EngineMode
import com.seven.sins.engine.EngineUiState
import com.seven.sins.engine.FilePreviewData
import com.seven.sins.engine.FontChoice
import com.seven.sins.engine.KnowledgeManager
import com.seven.sins.engine.LocalBridgeClient
import com.seven.sins.engine.MemoryManager
import com.seven.sins.engine.OAuthLoginRunner
import com.seven.sins.engine.OAuthState
import com.seven.sins.engine.PrefsStore
import com.seven.sins.engine.QuotaState
import com.seven.sins.engine.SessionSummary
import com.seven.sins.engine.ThemeMode
import com.seven.sins.media.AttachmentManager
import com.seven.sins.media.VoiceRecorder
import com.seven.sins.runtime.RuntimeInstaller
import com.seven.sins.runtime.RuntimePaths
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.resolveStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val paths = RuntimePaths(application)
    val installer = RuntimeInstaller(application, paths)
    val prefsStore = PrefsStore(paths)
    val vaultManager = AccountVaultManager(paths, prefsStore, installer.core)
    val memoryManager = MemoryManager(paths)
    val knowledgeManager = KnowledgeManager(application, paths, memoryManager)
    val engine = AcpEngine(application, paths, prefsStore, vaultManager)
    val bridge = LocalBridgeClient(application)
    val oauthRunner = OAuthLoginRunner(application, paths)
    val attachmentManager = AttachmentManager(application, paths)
    val voiceRecorder = VoiceRecorder(paths)

    val uiState: StateFlow<EngineUiState> = combine(
        engine.prefs,
        engine.uiState,
        bridge.uiState
    ) { prefs, standalone, remote ->
        if (prefs.engineMode == EngineMode.LOCAL_BRIDGE) remote else standalone
    }.stateIn(viewModelScope, SharingStarted.Eagerly, engine.uiState.value)

    val quotaState: StateFlow<QuotaState> = combine(
        engine.prefs,
        engine.quotaState,
        bridge.quotaState
    ) { prefs, standalone, remote ->
        if (prefs.engineMode == EngineMode.LOCAL_BRIDGE) remote else standalone
    }.stateIn(viewModelScope, SharingStarted.Eagerly, engine.quotaState.value)

    val oauthState: StateFlow<OAuthState> = combine(
        engine.prefs,
        oauthRunner.state,
        bridge.oauthState
    ) { prefs, standalone, remote ->
        if (prefs.engineMode == EngineMode.LOCAL_BRIDGE) remote else standalone
    }.stateIn(viewModelScope, SharingStarted.Eagerly, oauthRunner.state.value)

    private val _pendingAttachments = MutableStateFlow<List<AttachmentMeta>>(emptyList())
    val pendingAttachments: StateFlow<List<AttachmentMeta>> = _pendingAttachments.asStateFlow()

    private val _uploadsBytes = MutableStateFlow(attachmentManager.uploadsSizeBytes())
    val uploadsBytes: StateFlow<Long> = _uploadsBytes.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    private val _inAppLoginProfile = MutableStateFlow<String?>(null)
    val inAppLoginProfile: StateFlow<String?> = _inAppLoginProfile.asStateFlow()

    // Pure AGY Local style solid canvas refresh veil
    private val _refreshVeilVisible = MutableStateFlow(false)
    val refreshVeilVisible: StateFlow<Boolean> = _refreshVeilVisible.asStateFlow()

    private val _sessionLoading = MutableStateFlow(false)
    val sessionLoading: StateFlow<Boolean> = _sessionLoading.asStateFlow()

    private fun s(): UiStrings = resolveStrings(engine.prefs.value.language)
    private fun isBridgeMode(): Boolean = engine.prefs.value.engineMode == EngineMode.LOCAL_BRIDGE

    init {
        viewModelScope.launch {
            bridge.errors.collect { msg ->
                if (isBridgeMode()) emitToast(msg)
            }
        }
        startBootSequence()
    }

    fun startBootSequence() {
        viewModelScope.launch {
            val st = installer.refreshOnBoot()
            knowledgeManager.ensureBundledSeeded()
            knowledgeManager.refreshState()
            if (isBridgeMode()) {
                bridge.connect(engine.prefs.value.localServerUrl) { engine.prefs.value.language }
            } else if (st.coreReady) {
                engine.bootAfterCoreInstalled()
            }
        }
    }

    fun refreshRuntimeStatus() {
        viewModelScope.launch {
            installer.refreshStatus()
            knowledgeManager.refreshState()
        }
    }

    fun installAntigravityCore() {
        viewModelScope.launch {
            engine.stopIdleProcess()
            val res = installer.installAntigravityCore()
            knowledgeManager.refreshState()
            res.onSuccess { ver ->
                emitToast(if (s().isId) "Antigravity Core ($ver) siap" else "Antigravity Core ($ver) ready")
                if (!isBridgeMode()) engine.bootAfterCoreInstalled()
            }.onFailure { err ->
                if (err !is InterruptedException) emitToast(err.message ?: "Download failed")
            }
        }
    }

    fun installLinuxBase(reinstall: Boolean) {
        viewModelScope.launch {
            val res = installer.installLinuxBase(reinstall)
            knowledgeManager.refreshState()
            res.onSuccess {
                emitToast(if (s().isId) "Linux Base siap" else "Linux Base ready")
            }.onFailure { err ->
                if (err !is InterruptedException) emitToast(err.message ?: "Download failed")
            }
        }
    }

    fun installToolPackages(names: List<String>, reinstall: Boolean = false) {
        viewModelScope.launch {
            val res = installer.installPackages(names, reinstall)
            knowledgeManager.refreshState()
            res.onSuccess { count ->
                emitToast(
                    if (count == 0) (if (s().isId) "Paket sudah terinstall" else "Already installed")
                    else (if (s().isId) "$count paket terinstall" else "Installed $count package(s)")
                )
            }.onFailure { err ->
                if (err !is InterruptedException) emitToast(err.message ?: "Package install failed")
            }
        }
    }

    fun upgradeAllPackages() {
        viewModelScope.launch {
            val res = installer.upgradePackages()
            knowledgeManager.refreshState()
            res.onSuccess { count ->
                emitToast(
                    if (count == 0) (if (s().isId) "Semua paket sudah terbaru" else "All packages up to date")
                    else (if (s().isId) "$count paket di-upgrade" else "Upgraded $count package(s)")
                )
            }.onFailure { err ->
                if (err !is InterruptedException) emitToast(err.message ?: "Upgrade failed")
            }
        }
    }

    fun removeAntigravityCore() {
        viewModelScope.launch {
            engine.stopIdleProcess()
            installer.removeAntigravityCore()
            knowledgeManager.refreshState()
            emitToast(if (s().isId) "Antigravity Core dihapus" else "Antigravity Core removed")
        }
    }

    fun removeLinuxBase() {
        viewModelScope.launch {
            installer.removeLinuxBase()
            knowledgeManager.refreshState()
            emitToast(if (s().isId) "Linux Base dihapus" else "Linux Base removed")
        }
    }

    fun cancelRuntimeTask() {
        installer.cancelActiveTask()
    }

    private fun runSoftRefreshVeil(action: () -> Unit) {
        viewModelScope.launch {
            _refreshVeilVisible.value = true
            delay(180L)
            action()
            delay(210L)
            _refreshVeilVisible.value = false
        }
    }

    fun switchEngineMode(mode: EngineMode, serverUrl: String = engine.prefs.value.localServerUrl) {
        val normUrl = bridge.normalizeUrl(serverUrl)
        val alreadySame = engine.prefs.value.engineMode == mode && engine.prefs.value.localServerUrl == normUrl
        if (alreadySame && (mode == EngineMode.STANDALONE || bridge.uiState.value.bridgeConnected)) return

        viewModelScope.launch {
            _refreshVeilVisible.value = true
            delay(160L)
            engine.updateEngineMode(mode, normUrl)
            val st = s()
            if (mode == EngineMode.LOCAL_BRIDGE) {
                engine.stopIdleProcess()
                val healthy = bridge.checkHealth(normUrl)
                bridge.connect(normUrl) { engine.prefs.value.language }
                delay(220L)
                _refreshVeilVisible.value = false
                emitToast(if (healthy) st.toastSwitchedBridge else st.toastBridgeUnavailable)
            } else {
                bridge.disconnect()
                if (installer.state.value.coreReady) {
                    engine.bootAfterCoreInstalled()
                }
                delay(200L)
                _refreshVeilVisible.value = false
                emitToast(st.toastSwitchedStandalone)
            }
        }
    }

    fun retryBridgeConnection() {
        viewModelScope.launch {
            val res = bridge.reconnectNow()
            val st = s()
            res.onSuccess { emitToast(st.toastSwitchedBridge) }
                .onFailure { emitToast(it.message ?: st.toastBridgeUnavailable) }
        }
    }

    fun startOAuthLogin(profileId: String = uiState.value.activeProfile) {
        if (!isBridgeMode() && !installer.state.value.coreReady) {
            emitToast(
                if (s().isId) "Download Antigravity Core di Settings → Runtime & Paket dulu"
                else "Download Antigravity Core in Settings → Runtime & Packages first"
            )
            return
        }
        _inAppLoginProfile.value = profileId
        if (isBridgeMode()) {
            viewModelScope.launch {
                val res = bridge.startOAuthLogin(profileId) { url ->
                    oauthRunner.openUrlInBrowser(url)
                }
                res.onFailure { err ->
                    emitToast(err.message ?: "Failed to start Termux login")
                }
            }
            return
        }
        viewModelScope.launch {
            val res = oauthRunner.runLogin(profileId)
            res.onSuccess { email ->
                _inAppLoginProfile.value = null
                _refreshVeilVisible.value = true
                engine.onLoginCompleted(profileId, email)
                delay(200L)
                _refreshVeilVisible.value = false
                val st = s()
                emitToast(if (email.isNotBlank()) "${st.toastSignedInAs} $email" else st.toastSignedIn)
            }.onFailure { err ->
                emitToast(err.message ?: "Sign-in cancelled")
            }
        }
    }

    fun submitOAuthCode(code: String) {
        if (isBridgeMode()) {
            viewModelScope.launch {
                val res = bridge.submitOAuthCode(code)
                res.onSuccess { email ->
                    _inAppLoginProfile.value = null
                    _refreshVeilVisible.value = true
                    delay(200L)
                    _refreshVeilVisible.value = false
                    val st = s()
                    emitToast(if (email.isNotBlank()) "${st.toastSignedInAs} $email" else st.toastSignedIn)
                }.onFailure { err ->
                    emitToast(err.message ?: "Verification failed")
                }
            }
        } else {
            oauthRunner.submitManualCode(code)
        }
    }

    fun cancelOAuthLogin() {
        oauthRunner.cancel()
        bridge.cancelOAuthLogin()
        _inAppLoginProfile.value = null
    }

    fun openExternalUrl(url: String) {
        oauthRunner.openUrlInBrowser(url)
    }

    fun sendPrompt(text: String) {
        val atts = _pendingAttachments.value
        if (text.isBlank() && atts.isEmpty()) return
        if (!isBridgeMode() && !installer.state.value.coreReady) {
            emitToast(
                if (s().isId) "Download Antigravity Core di Settings → Runtime & Paket dulu"
                else "Download Antigravity Core in Settings → Runtime & Packages first"
            )
            return
        }
        _pendingAttachments.value = emptyList()
        viewModelScope.launch {
            runCatching {
                if (isBridgeMode()) {
                    bridge.sendPrompt(text, atts)
                } else {
                    engine.sendPrompt(text, atts)
                }
            }.onFailure { emitToast(it.message ?: "Failed to send") }
            _uploadsBytes.value = attachmentManager.uploadsSizeBytes()
        }
    }

    fun stopTurn() {
        if (isBridgeMode()) bridge.cancelTurn() else engine.cancelTurn()
    }

    fun newChat(cwd: String? = null) {
        viewModelScope.launch {
            _sessionLoading.value = true
            try {
                runCatching {
                    if (isBridgeMode()) bridge.newSession(cwd) else engine.newSession(cwd)
                }.onFailure { emitToast(it.message ?: "Failed to create chat") }
            } finally {
                _sessionLoading.value = false
            }
        }
    }

    fun loadSession(session: SessionSummary) {
        viewModelScope.launch {
            _sessionLoading.value = true
            try {
                runCatching {
                    if (isBridgeMode()) {
                        bridge.loadSession(
                            sessionId = session.sessionId,
                            cwd = session.cwd.ifBlank { null },
                            title = session.title
                        )
                    } else {
                        engine.loadSession(
                            sessionId = session.sessionId,
                            cwd = session.cwd.ifBlank { null },
                            title = session.title
                        )
                    }
                }.onFailure { emitToast(it.message ?: "Failed to open conversation") }
            } finally {
                _sessionLoading.value = false
            }
        }
    }

    fun deleteSession(session: SessionSummary) {
        viewModelScope.launch {
            val res = if (isBridgeMode()) {
                bridge.deleteSession(session.sessionId)
            } else {
                engine.deleteSession(session.sessionId)
            }
            res.onSuccess { emitToast(s().toastChatDeleted) }
                .onFailure { emitToast(it.message ?: s().errDeleteFailed) }
        }
    }

    fun refreshSessions(manual: Boolean = false) {
        viewModelScope.launch {
            if (isBridgeMode()) bridge.refreshSessions(manual = manual)
            else engine.refreshSessions(manual = manual)
        }
    }

    fun setConfig(configId: String, value: String) {
        viewModelScope.launch {
            runCatching {
                if (isBridgeMode()) bridge.setConfigOption(configId, value)
                else engine.setConfigOption(configId, value)
            }.onFailure { emitToast(it.message ?: "Failed to update config") }
        }
    }

    fun resolvePermission(rpcId: String, optionId: String, enableAuto: Boolean) {
        if (isBridgeMode()) {
            bridge.resolvePermission(rpcId, optionId, enableAuto)
        } else {
            engine.resolvePermission(rpcId, optionId, enableAuto)
        }
    }

    fun refreshQuota(force: Boolean) {
        viewModelScope.launch {
            if (isBridgeMode()) bridge.refreshQuota(force) else engine.refreshQuota(force)
        }
    }

    fun switchAccount(profileId: String) {
        viewModelScope.launch {
            _refreshVeilVisible.value = true
            delay(160L)
            val res = if (isBridgeMode()) {
                bridge.switchProfile(profileId)
            } else {
                engine.switchProfile(profileId)
            }
            delay(180L)
            _refreshVeilVisible.value = false
            res.onSuccess {
                emitToast("${s().toastSwitchedProfile} $profileId")
            }.onFailure { err ->
                val msg = err.message ?: ""
                if (msg.startsWith("NEED_LOGIN:")) {
                    startOAuthLogin(msg.removePrefix("NEED_LOGIN:"))
                } else {
                    emitToast(msg.ifBlank { "Account switch failed" })
                }
            }
        }
    }

    fun logoutAccount(profileId: String) {
        if (isBridgeMode()) return
        viewModelScope.launch {
            _refreshVeilVisible.value = true
            delay(160L)
            engine.logoutProfile(profileId)
            delay(180L)
            _refreshVeilVisible.value = false
            emitToast("${s().toastSignedOut} $profileId")
        }
    }

    fun importVaultFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _refreshVeilVisible.value = true
            delay(160L)
            val cr = getApplication<Application>().contentResolver
            val res = runCatching {
                cr.openInputStream(uri)?.use { ins ->
                    engine.importVaultBackup(ins).getOrThrow()
                } ?: throw IllegalStateException("Cannot read backup file.")
            }
            delay(200L)
            _refreshVeilVisible.value = false
            res.onSuccess { count ->
                oauthRunner.cancel()
                _inAppLoginProfile.value = null
                emitToast("${s().toastImportedAccounts} ($count)")
            }.onFailure { err ->
                emitToast(err.message ?: "Import failed")
            }
        }
    }

    fun exportVaultToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val res = runCatching {
                cr.openOutputStream(uri)?.use { out ->
                    engine.exportVaultBackup(out).getOrThrow()
                } ?: throw IllegalStateException("Cannot write backup file.")
            }
            res.onSuccess { count ->
                emitToast("${s().toastExportedAccounts} ($count)")
            }.onFailure { err ->
                emitToast(err.message ?: "Export failed")
            }
        }
    }

    fun syncKnowledgeFromTermux() {
        viewModelScope.launch {
            val url = engine.prefs.value.localServerUrl
            val res = knowledgeManager.syncFromTermuxBridge(url)
            res.onSuccess { skillCount ->
                if (!isBridgeMode() && engine.uiState.value.ready && !engine.uiState.value.busy) {
                    _refreshVeilVisible.value = true
                    delay(140L)
                    engine.forceRestart()
                    delay(160L)
                    _refreshVeilVisible.value = false
                }
                val st = s()
                emitToast(
                    if (st.isId) "Skills & rules tersinkron dari Termux ($skillCount skills)"
                    else "Synced skills & rules from Termux ($skillCount skills)"
                )
            }.onFailure { err ->
                emitToast(err.message ?: "Termux sync failed")
            }
        }
    }

    fun importKnowledgeFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val res = runCatching {
                cr.openInputStream(uri)?.use { ins ->
                    knowledgeManager.importKnowledgeZip(ins).getOrThrow()
                } ?: throw IllegalStateException("Cannot read knowledge ZIP.")
            }
            res.onSuccess { skillCount ->
                if (!isBridgeMode() && engine.uiState.value.ready && !engine.uiState.value.busy) {
                    _refreshVeilVisible.value = true
                    delay(140L)
                    engine.forceRestart()
                    delay(160L)
                    _refreshVeilVisible.value = false
                }
                val st = s()
                emitToast(
                    if (st.isId) "Berhasil impor knowledge & skills ($skillCount skills)"
                    else "Imported knowledge & skills ($skillCount skills)"
                )
            }.onFailure { err ->
                emitToast(err.message ?: "Knowledge import failed")
            }
        }
    }

    fun exportKnowledgeToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val cr = getApplication<Application>().contentResolver
            val res = runCatching {
                cr.openOutputStream(uri)?.use { out ->
                    knowledgeManager.exportKnowledgeZip(out).getOrThrow()
                } ?: throw IllegalStateException("Cannot write knowledge ZIP.")
            }
            res.onSuccess { count ->
                val st = s()
                emitToast(
                    if (st.isId) "Backup knowledge disimpan ($count file)"
                    else "Knowledge backup saved ($count files)"
                )
            }.onFailure { err ->
                emitToast(err.message ?: "Knowledge export failed")
            }
        }
    }

    fun updateDisplayPrefs(
        themeMode: ThemeMode,
        lang: AppLang,
        fontChoice: FontChoice,
        dynamicColor: Boolean = engine.prefs.value.dynamicColor,
        colorPalette: ColorPalette = engine.prefs.value.colorPalette
    ) {
        runSoftRefreshVeil {
            engine.updateDisplayPrefs(themeMode, lang, fontChoice, dynamicColor, colorPalette)
        }
    }

    fun toggleAutoApprove(enabled: Boolean) {
        engine.setAutoApprove(enabled)
        if (isBridgeMode()) {
            bridge.setAutoApprove(enabled)
        }
    }

    fun restartEngine() {
        viewModelScope.launch {
            _refreshVeilVisible.value = true
            delay(160L)
            val res = if (isBridgeMode()) {
                bridge.reconnectNow()
            } else if (!installer.state.value.coreReady) {
                Result.failure(IllegalStateException(
                    if (s().isId) "Download Antigravity Core di Settings → Runtime & Paket dulu"
                    else "Download Antigravity Core in Settings → Runtime & Packages first"
                ))
            } else {
                engine.forceRestart()
            }
            delay(180L)
            _refreshVeilVisible.value = false
            val st = s()
            res.onSuccess {
                emitToast(if (isBridgeMode()) st.toastSwitchedBridge else st.toastEngineRestarted)
            }.onFailure {
                emitToast(it.message ?: st.toastEngineRestartFailed)
            }
        }
    }

    // Memory actions (fully localized)
    fun setMemoryEnabled(enabled: Boolean) {
        memoryManager.setEnabled(enabled)
        val st = s()
        emitToast(if (enabled) st.toastMemoryEnabled else st.toastMemoryDisabled)
    }

    fun addMemory(content: String) {
        memoryManager.addMemory(content)
        emitToast(s().toastMemorySaved)
    }

    fun deleteMemory(id: String) {
        memoryManager.deleteMemory(id)
        emitToast(s().toastMemoryDeleted)
    }

    fun clearAllMemories() {
        memoryManager.clearAll()
        emitToast(s().toastMemoryCleared)
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val added = uris.mapNotNull { attachmentManager.importUri(it) }
            if (added.isNotEmpty()) {
                _pendingAttachments.value = _pendingAttachments.value + added
                _uploadsBytes.value = attachmentManager.uploadsSizeBytes()
            }
        }
    }

    fun importCameraFile(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            val att = attachmentManager.importCameraFile(file)
            if (att != null) {
                _pendingAttachments.value = _pendingAttachments.value + att
                _uploadsBytes.value = attachmentManager.uploadsSizeBytes()
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.id == id }
    }

    fun toggleVoiceRecording() {
        if (voiceRecorder.state.value.recording) {
            viewModelScope.launch(Dispatchers.IO) {
                val wav = voiceRecorder.stopAndSave()
                if (wav != null) {
                    _pendingAttachments.value = _pendingAttachments.value + wav
                    _uploadsBytes.value = attachmentManager.uploadsSizeBytes()
                }
            }
        } else {
            if (!voiceRecorder.start()) {
                emitToast("Microphone unavailable")
            }
        }
    }

    fun cancelVoiceRecording() {
        voiceRecorder.cancel()
    }

    fun clearUploadsCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val freed = attachmentManager.clearUploadsCache()
            _uploadsBytes.value = attachmentManager.uploadsSizeBytes()
            withContext(Dispatchers.Main) {
                emitToast("${s().toastCacheCleared} (${AttachmentManager.formatBytes(freed)})")
            }
        }
    }

    suspend fun loadDirectory(path: String): Triple<List<DirEntry>, String?, List<DirEntry>> {
        return if (isBridgeMode()) {
            bridge.listDirectory(path.ifBlank { null })
        } else {
            withContext(Dispatchers.IO) {
                val (dirs, parent) = attachmentManager.listDirectory(path)
                val presets = attachmentManager.getWorkspacePresets()
                Triple(dirs, parent, presets)
            }
        }
    }

    suspend fun loadFilePreview(path: String): FilePreviewData {
        return if (isBridgeMode()) {
            bridge.readFilePreview(path)
        } else {
            withContext(Dispatchers.IO) {
                attachmentManager.readFilePreview(path)
            }
        }
    }

    private fun emitToast(msg: String) {
        _toast.tryEmit(msg)
    }

    override fun onCleared() {
        voiceRecorder.cancel()
        oauthRunner.cancel()
        bridge.disconnect()
        super.onCleared()
    }
}
