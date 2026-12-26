package com.seven.sins

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.seven.sins.engine.AgentKind
import com.seven.sins.engine.AndroidStorageMode
import com.seven.sins.engine.AppLang
import com.seven.sins.engine.AttachmentMeta
import com.seven.sins.engine.CachedDaemonSession
import com.seven.sins.engine.ColorPalette
import com.seven.sins.engine.ContainerRuntimeState
import com.seven.sins.engine.CustomProvider
import com.seven.sins.engine.DaemonClient
import com.seven.sins.engine.DirEntry
import com.seven.sins.engine.DroidspacesController
import com.seven.sins.engine.DroidspacesStatus
import com.seven.sins.engine.EngineUiState
import com.seven.sins.engine.FilePreviewData
import com.seven.sins.engine.FontChoice
import com.seven.sins.engine.MemoryState
import com.seven.sins.engine.OAuthState
import com.seven.sins.engine.PrefsStore
import com.seven.sins.engine.ProviderApiMode
import com.seven.sins.engine.ProviderTestResult
import com.seven.sins.engine.QuotaState
import com.seven.sins.engine.SessionSummary
import com.seven.sins.engine.ThemeMode
import com.seven.sins.engine.UserPrefs
import com.seven.sins.media.AttachmentManager
import com.seven.sins.media.VoiceRecordState
import com.seven.sins.media.VoiceRecorder
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.resolveStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val prefsStore = PrefsStore(appContext)
    val droidspaces = DroidspacesController(appContext)
    val daemon = DaemonClient(appContext)
    val attachmentManager = AttachmentManager(appContext)
    val voiceRecorder = VoiceRecorder(appContext)

    private val _prefs = MutableStateFlow(UserPrefs())
    val prefs: StateFlow<UserPrefs> = _prefs.asStateFlow()

    val uiState: StateFlow<EngineUiState> = daemon.uiState
    val droidspacesStatus: StateFlow<DroidspacesStatus> = droidspaces.status
    val runtimeState: StateFlow<ContainerRuntimeState> = daemon.runtimeState
    val providers: StateFlow<List<CustomProvider>> = daemon.providers
    val memoryState: StateFlow<MemoryState> = daemon.memories
    val quotaState: StateFlow<QuotaState> = daemon.quota
    val oauthState: StateFlow<OAuthState> = daemon.oauth
    val uploadsBytes: StateFlow<Long> = daemon.uploadsBytes
    val voiceState: StateFlow<VoiceRecordState> = voiceRecorder.state

    private val _pendingAttachments = MutableStateFlow<List<AttachmentMeta>>(emptyList())
    val pendingAttachments: StateFlow<List<AttachmentMeta>> = _pendingAttachments.asStateFlow()

    private val _sessionLoading = MutableStateFlow(false)
    val sessionLoading: StateFlow<Boolean> = _sessionLoading.asStateFlow()

    private val _refreshVeilVisible = MutableStateFlow(false)
    val refreshVeilVisible: StateFlow<Boolean> = _refreshVeilVisible.asStateFlow()

    private val _inAppLoginProfile = MutableStateFlow<String?>(null)
    val inAppLoginProfile: StateFlow<String?> = _inAppLoginProfile.asStateFlow()

    private val _toast = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toast: SharedFlow<String> = _toast.asSharedFlow()

    private val veilMutex = Mutex()

    private fun s(): UiStrings = resolveStrings(_prefs.value.language)
    private fun showToast(msg: String) {
        if (msg.isNotBlank()) _toast.tryEmit(msg)
    }

    private suspend fun withRefreshVeil(block: suspend () -> Unit) {
        veilMutex.withLock {
            _refreshVeilVisible.value = true
            try {
                delay(70L)
                block()
                delay(120L)
            } finally {
                _refreshVeilVisible.value = false
            }
        }
    }

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { prefsStore.loadPrefs() }
            _prefs.value = loaded
            val cached = withContext(Dispatchers.IO) { prefsStore.loadDaemonCache() }
            val targetContainer = loaded.selectedContainer.ifBlank { cached.containerName }
            val targetUrl = loaded.daemonUrlOverride.trim().trimEnd('/').ifBlank {
                cached.baseUrl.ifBlank { "http://127.0.0.1:8787" }
            }

            // First launch (no container chosen yet): scan Droidspaces read-only and let user pick explicitly
            if (targetContainer.isBlank()) {
                daemon.setConnecting(false)
                droidspaces.refreshStatus("")
                return@launch
            }

            // Fast path: directly connect to already-running sevensinsd without running su -c
            if (cached.token.isNotBlank() && cached.containerName == targetContainer) {
                val fastOk = daemon.fastConnect(targetUrl, cached.token)
                if (fastOk) {
                    droidspaces.markFastConnected(targetContainer, targetUrl)
                    val bundledSha = withContext(Dispatchers.IO) { droidspaces.bundledDaemonSha() }
                    if (bundledSha.isNotBlank() && bundledSha != cached.deployedSha) {
                        connectContainer(targetContainer, autoConfigure = false, silentToast = true)
                    }
                    return@launch
                }
            }

            // Fallback (reboot, stopped container, or no token cache yet): recover ONLY the user's selected container
            val st = droidspaces.refreshStatus(targetContainer)
            val exists = st.containers.any { it.name == targetContainer }
            if (st.rootAvailable && st.binaryInstalled && exists) {
                connectContainer(targetContainer, autoConfigure = true, silentToast = true)
            } else {
                daemon.setConnecting(false)
            }
        }

        viewModelScope.launch {
            var wasActive = false
            daemon.oauth.collect { st ->
                if (st.active) {
                    wasActive = true
                } else if (wasActive) {
                    wasActive = false
                    if (st.error.isNullOrBlank() && _inAppLoginProfile.value != null) {
                        _inAppLoginProfile.value = null
                        showToast(
                            if (s().isId) "Login Antigravity berhasil"
                            else "Antigravity signed in"
                        )
                    }
                }
            }
        }
    }

    fun onAppResumed() {
        if (daemon.hasCredentials()) {
            daemon.reconnectNow()
        }
    }

    fun refreshDroidspaces() {
        viewModelScope.launch {
            droidspaces.refreshStatus(_prefs.value.selectedContainer)
        }
    }

    fun setupAndConnectContainer(name: String, storageMode: AndroidStorageMode) {
        if (name.isBlank()) return
        val updatedMode = _prefs.value.copy(androidStorageMode = storageMode)
        _prefs.value = updatedMode
        viewModelScope.launch {
            withContext(Dispatchers.IO) { prefsStore.savePrefs(updatedMode) }
            connectContainer(name, autoConfigure = true, storageMode = storageMode)
        }
    }

    fun updateAndroidStorageMode(mode: AndroidStorageMode) {
        val current = _prefs.value
        val updated = current.copy(androidStorageMode = mode)
        _prefs.value = updated
        viewModelScope.launch {
            withContext(Dispatchers.IO) { prefsStore.savePrefs(updated) }
            val target = updated.selectedContainer
            if (target.isBlank()) return@launch
            val res = droidspaces.ensureDaemonReady(
                containerName = target,
                urlOverride = updated.daemonUrlOverride,
                autoConfigureContainer = true,
                storageMode = mode
            )
            res.onSuccess { conn ->
                withContext(Dispatchers.IO) {
                    prefsStore.saveDaemonCache(
                        CachedDaemonSession(
                            containerName = conn.containerName,
                            baseUrl = conn.baseUrl,
                            token = conn.token,
                            deployedSha = conn.deployedSha
                        )
                    )
                }
                daemon.connect(conn.baseUrl, conn.token)
                val modeLabel = when (mode) {
                    AndroidStorageMode.OFF -> if (s().isId) "Mati (Terisolasi)" else "Off (Isolated)"
                    AndroidStorageMode.READ_ONLY -> "Read-Only (/mnt/android)"
                    AndroidStorageMode.READ_WRITE -> "Read-Write (/mnt/android)"
                }
                showToast(
                    if (s().isId) "Akses storage Android: $modeLabel"
                    else "Android storage access: $modeLabel"
                )
            }.onFailure { e ->
                showToast(e.message ?: "Failed to update storage mode")
            }
        }
    }

    fun unlinkContainer() {
        val updated = _prefs.value.copy(selectedContainer = "")
        _prefs.value = updated
        viewModelScope.launch {
            daemon.disconnect()
            withContext(Dispatchers.IO) {
                prefsStore.clearDaemonCache()
                prefsStore.savePrefs(updated)
            }
            droidspaces.refreshStatus("")
        }
    }

    fun connectContainer(
        name: String = _prefs.value.selectedContainer,
        autoConfigure: Boolean = true,
        silentToast: Boolean = false,
        storageMode: AndroidStorageMode = _prefs.value.androidStorageMode
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val res = droidspaces.ensureDaemonReady(
                containerName = name,
                urlOverride = _prefs.value.daemonUrlOverride,
                autoConfigureContainer = autoConfigure,
                storageMode = storageMode
            )
            res.onSuccess { conn ->
                val updated = _prefs.value.copy(
                    selectedContainer = conn.containerName,
                    androidStorageMode = storageMode
                )
                _prefs.value = updated
                withContext(Dispatchers.IO) {
                    prefsStore.savePrefs(updated)
                    prefsStore.saveDaemonCache(
                        CachedDaemonSession(
                            containerName = conn.containerName,
                            baseUrl = conn.baseUrl,
                            token = conn.token,
                            deployedSha = conn.deployedSha
                        )
                    )
                }
                daemon.connect(conn.baseUrl, conn.token)
                if (!silentToast) {
                    showToast(
                        if (s().isId) "Terhubung ke container $name"
                        else "Connected to container $name"
                    )
                }
            }.onFailure { e ->
                daemon.setConnecting(false)
                if (!silentToast) {
                    showToast(e.message ?: "Failed to connect container")
                }
            }
        }
    }

    fun startContainer(name: String = _prefs.value.selectedContainer) {
        viewModelScope.launch {
            droidspaces.startContainer(name).onSuccess {
                connectContainer(name, autoConfigure = true)
            }.onFailure { e ->
                showToast(e.message ?: "Failed to start container")
            }
        }
    }

    fun stopContainer(name: String = _prefs.value.selectedContainer) {
        viewModelScope.launch {
            daemon.disconnect()
            droidspaces.stopContainer(name).onSuccess {
                showToast(if (s().isId) "Container $name dihentikan" else "Container $name stopped")
            }.onFailure { e ->
                showToast(e.message ?: "Failed to stop container")
            }
        }
    }

    fun selectAgent(agent: AgentKind) {
        viewModelScope.launch {
            withRefreshVeil {
                daemon.selectAgent(agent).onFailure { e ->
                    showToast(e.message ?: "Failed to switch agent")
                }
            }
        }
    }

    fun restartAgent() {
        viewModelScope.launch {
            withRefreshVeil {
                daemon.restartAgent().onSuccess {
                    showToast(if (s().isId) "Agent di-restart" else "Agent restarted")
                }.onFailure { e ->
                    showToast(e.message ?: "Restart failed")
                }
            }
        }
    }

    fun sendPrompt(text: String) {
        val atts = _pendingAttachments.value
        if (text.isBlank() && atts.isEmpty()) return
        if (!uiState.value.connected) {
            showToast(if (s().isId) "Container belum terhubung" else "Container not connected")
            return
        }
        _pendingAttachments.value = emptyList()
        viewModelScope.launch {
            daemon.sendPrompt(text, atts).onFailure { e ->
                if (atts.isNotEmpty()) {
                    _pendingAttachments.update { current -> atts + current }
                }
                showToast(e.message ?: "Send failed")
            }
        }
    }

    fun stopTurn() {
        viewModelScope.launch { daemon.cancelTurn() }
    }

    fun newChat(cwd: String? = null) {
        viewModelScope.launch {
            _sessionLoading.value = true
            try {
                daemon.newSession(cwd).onFailure { e ->
                    showToast(e.message ?: "New chat failed")
                }
            } finally {
                _sessionLoading.value = false
            }
        }
    }

    fun loadSession(session: SessionSummary) {
        viewModelScope.launch {
            _sessionLoading.value = true
            try {
                daemon.loadSession(session.sessionId, session.cwd.ifBlank { null }).onFailure { e ->
                    showToast(e.message ?: "Failed to load session")
                }
            } finally {
                _sessionLoading.value = false
            }
        }
    }

    fun deleteSession(session: SessionSummary) {
        viewModelScope.launch {
            daemon.deleteSession(session.sessionId).onSuccess {
                showToast(if (s().isId) "Chat dihapus" else "Chat deleted")
            }.onFailure { e ->
                showToast(e.message ?: "Delete failed")
            }
        }
    }

    fun refreshSessions(manual: Boolean = false) {
        viewModelScope.launch {
            daemon.refreshSessions().onSuccess {
                if (manual) showToast(if (s().isId) "Daftar chat diperbarui" else "Chats refreshed")
            }.onFailure { e ->
                if (manual) showToast(e.message ?: "Refresh failed")
            }
        }
    }

    fun setConfig(configId: String, value: String) {
        viewModelScope.launch {
            daemon.setConfigOption(configId, value).onFailure { e ->
                showToast(e.message ?: "Failed to update option")
            }
        }
    }

    fun resolvePermission(rpcId: String, optionId: String, autoApprove: Boolean) {
        viewModelScope.launch {
            daemon.resolvePermission(rpcId, optionId, autoApprove)
        }
    }

    fun toggleAutoApprove(enabled: Boolean) {
        viewModelScope.launch { daemon.setAutoApprove(enabled) }
    }

    fun refreshRuntimeStatus() {
        viewModelScope.launch {
            droidspaces.refreshStatus(_prefs.value.selectedContainer)
            if (uiState.value.connected) {
                daemon.refreshRuntimeStatus()
            }
        }
    }

    fun checkRuntimeUpdates() {
        viewModelScope.launch {
            daemon.checkRuntimeUpdates().onSuccess { snap ->
                val count = snap.components.count { it.installed && it.updateAvailable }
                showToast(
                    if (count > 0) {
                        if (s().isId) "$count update tersedia dari upstream" else "$count upstream update(s) available"
                    } else {
                        if (s().isId) "Semua komponen sudah versi terbaru" else "All components are up to date"
                    }
                )
            }.onFailure { e ->
                showToast(e.message ?: "Update check failed")
            }
        }
    }

    fun installRuntimeComponent(id: String) {
        viewModelScope.launch {
            daemon.installRuntimeComponent(id).onFailure { e ->
                showToast(e.message ?: "Install failed")
            }
        }
    }

    fun updateAllRuntime() {
        viewModelScope.launch {
            daemon.updateAllRuntime().onFailure { e ->
                showToast(e.message ?: "Update all failed")
            }
        }
    }

    fun installCustomApt(packages: List<String>) {
        if (packages.isEmpty()) return
        viewModelScope.launch {
            daemon.installAptPackages(packages).onFailure { e ->
                showToast(e.message ?: "Package install failed")
            }
        }
    }

    fun saveProvider(
        id: String?,
        name: String,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        models: List<String>,
        defaultModel: String,
        enabled: Boolean,
        setActive: Boolean
    ) {
        viewModelScope.launch {
            daemon.upsertProvider(
                id = id,
                name = name,
                apiMode = apiMode,
                baseUrl = baseUrl,
                apiKey = apiKey,
                models = models,
                defaultModel = defaultModel,
                enabled = enabled,
                setActive = setActive
            ).onSuccess {
                showToast(
                    if (s().isId) "Provider disimpan & disinkron ke Hermes + OpenCode"
                    else "Provider saved & synced to Hermes + OpenCode"
                )
            }.onFailure { e ->
                showToast(e.message ?: "Failed to save provider")
            }
        }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch {
            daemon.deleteProvider(id).onSuccess {
                showToast(if (s().isId) "Provider dihapus" else "Provider removed")
            }
        }
    }

    fun activateProvider(id: String) {
        viewModelScope.launch {
            daemon.activateProvider(id).onSuccess {
                showToast(
                    if (s().isId) "Provider aktif disinkron ke Hermes + OpenCode"
                    else "Active provider synced to Hermes + OpenCode"
                )
            }
        }
    }

    suspend fun testProvider(id: String): ProviderTestResult {
        return daemon.testProvider(id).getOrElse {
            ProviderTestResult(ok = false, statusCode = 0, latencyMs = 0, message = it.message ?: "Test failed")
        }
    }

    suspend fun discoverProviderModels(
        id: String?,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String
    ): ProviderTestResult {
        return daemon.discoverProviderModels(id, apiMode, baseUrl, apiKey).getOrElse {
            ProviderTestResult(ok = false, statusCode = 0, latencyMs = 0, message = it.message ?: "Fetch failed")
        }
    }

    fun refreshQuota() {
        viewModelScope.launch { daemon.refreshAgyQuota() }
    }

    fun switchAccount(profileId: String) {
        viewModelScope.launch {
            withRefreshVeil {
                daemon.switchAgyProfile(profileId).onFailure { e ->
                    showToast(e.message ?: "Switch account failed")
                }
            }
        }
    }

    fun logoutAccount(profileId: String) {
        viewModelScope.launch {
            daemon.logoutAgyProfile(profileId).onSuccess {
                showToast(if (s().isId) "Akun #$profileId keluar" else "Account #$profileId signed out")
            }
        }
    }

    fun startOAuthLogin(profileId: String) {
        _inAppLoginProfile.value = profileId
        viewModelScope.launch {
            daemon.startAgyOAuth(profileId).onFailure { e ->
                showToast(e.message ?: "Failed to start OAuth")
            }
        }
    }

    fun submitOAuthCode(code: String) {
        viewModelScope.launch {
            daemon.submitAgyOAuthCode(code).onFailure { e ->
                showToast(e.message ?: "Code submit failed")
            }
        }
    }

    fun cancelOAuthLogin() {
        _inAppLoginProfile.value = null
        viewModelScope.launch { daemon.cancelAgyOAuth() }
    }

    fun exportAgyVault(uri: Uri) {
        viewModelScope.launch {
            daemon.exportAgyVaultZip().onSuccess { (bytes, count) ->
                val writeRes = withContext(Dispatchers.IO) {
                    runCatching {
                        appContext.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(bytes)
                            out.flush()
                        } ?: throw RuntimeException("Cannot open destination file")
                    }
                }
                writeRes.onSuccess {
                    showToast(
                        if (s().isId) "Backup berhasil ($count akun Antigravity)"
                        else "Backup saved ($count Antigravity account(s))"
                    )
                }.onFailure { e ->
                    showToast(e.message ?: "Failed writing backup")
                }
            }.onFailure { e ->
                showToast(e.message ?: "Backup failed")
            }
        }
    }

    fun importAgyVault(uri: Uri) {
        viewModelScope.launch {
            val readRes = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw RuntimeException("Cannot open backup file")
                }
            }
            readRes.onFailure { e ->
                showToast(e.message ?: "Failed reading backup")
                return@launch
            }
            val bytes = readRes.getOrNull() ?: return@launch
            withRefreshVeil {
                daemon.importAgyVaultZip(bytes).onSuccess { count ->
                    showToast(
                        if (s().isId) "Restore berhasil ($count akun Antigravity)"
                        else "Restored $count Antigravity account(s)"
                    )
                }.onFailure { e ->
                    showToast(e.message ?: "Restore failed")
                }
            }
        }
    }

    fun setMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch { daemon.toggleMemoryEnabled(enabled) }
    }

    fun addMemory(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch { daemon.addMemory(text) }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch { daemon.deleteMemory(id) }
    }

    fun clearAllMemories() {
        viewModelScope.launch { daemon.clearMemories() }
    }

    fun updateDisplayPrefs(
        themeMode: ThemeMode,
        language: AppLang,
        fontChoice: FontChoice,
        dynamicColor: Boolean,
        colorPalette: ColorPalette
    ) {
        viewModelScope.launch {
            withRefreshVeil {
                val updated = _prefs.value.copy(
                    themeMode = themeMode,
                    language = language,
                    fontChoice = fontChoice,
                    dynamicColor = dynamicColor,
                    colorPalette = colorPalette
                )
                _prefs.value = updated
                withContext(Dispatchers.IO) { prefsStore.savePrefs(updated) }
            }
        }
    }

    fun updateDaemonUrlOverride(url: String) {
        val clean = url.trim().trimEnd('/')
        val updated = _prefs.value.copy(daemonUrlOverride = clean)
        _prefs.value = updated
        viewModelScope.launch {
            withContext(Dispatchers.IO) { prefsStore.savePrefs(updated) }
            connectContainer(_prefs.value.selectedContainer, autoConfigure = false)
        }
    }

    suspend fun loadDirectory(path: String): Triple<List<DirEntry>, String?, List<DirEntry>> {
        return daemon.listDirectory(path.ifBlank { null })
    }

    suspend fun loadFilePreview(path: String): FilePreviewData {
        return daemon.readFilePreview(path)
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var uploaded = 0
            for (uri in uris) {
                val staged = withContext(Dispatchers.IO) { attachmentManager.stageUri(uri) } ?: continue
                try {
                    val res = daemon.uploadFile(staged.file, staged.displayName, staged.mimeType)
                    res.onSuccess { meta ->
                        _pendingAttachments.update { it + meta }
                        uploaded++
                    }
                } finally {
                    staged.file.delete()
                }
            }
            if (uploaded == 0) {
                showToast(if (s().isId) "Gagal mengunggah lampiran" else "Failed to upload attachment")
            }
        }
    }

    fun importCameraFile(file: File) {
        viewModelScope.launch {
            try {
                if (!file.isFile || file.length() <= 0L) return@launch
                daemon.uploadFile(file, "Camera Photo.jpg", "image/jpeg").onSuccess { meta ->
                    _pendingAttachments.update { it + meta }
                }.onFailure { e ->
                    showToast(e.message ?: "Upload failed")
                }
            } finally {
                file.delete()
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _pendingAttachments.update { list -> list.filterNot { it.id == id } }
    }

    fun toggleVoiceRecording() {
        if (voiceRecorder.state.value.recording) {
            viewModelScope.launch {
                val staged = withContext(Dispatchers.IO) { voiceRecorder.stopAndSave() } ?: return@launch
                try {
                    daemon.uploadFile(staged.file, staged.displayName, staged.mimeType).onSuccess { meta ->
                        _pendingAttachments.update { it + meta }
                    }.onFailure { e ->
                        showToast(e.message ?: "Voice upload failed")
                    }
                } finally {
                    staged.file.delete()
                }
            }
        } else {
            val ok = voiceRecorder.start()
            if (!ok) {
                showToast(if (s().isId) "Mikrofon tidak tersedia" else "Microphone unavailable")
            }
        }
    }

    fun cancelVoiceRecording() {
        voiceRecorder.cancel()
    }

    fun clearUploadsCache() {
        viewModelScope.launch {
            daemon.clearUploads().onSuccess {
                showToast(if (s().isId) "Cache unggahan dibersihkan" else "Uploads cache cleared")
            }
        }
    }

    fun openExternalUrl(rawUrl: String) {
        val url = rawUrl.trim()
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            showToast(if (s().isId) "Tautan tidak didukung" else "Unsupported URL scheme")
            return
        }
        try {
            val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
            customTabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            customTabs.launchUrl(appContext, parsed)
        } catch (_: Throwable) {
            runCatching {
                appContext.startActivity(
                    Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    override fun onCleared() {
        daemon.close()
        voiceRecorder.close()
        super.onCleared()
    }
}
