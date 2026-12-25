package com.seven.sins

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.focusable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.seven.sins.engine.EngineMode
import com.seven.sins.engine.ThemeMode
import com.seven.sins.ui.components.RefreshVeilOverlay
import com.seven.sins.ui.screens.ClaudeChatScreen
import com.seven.sins.ui.screens.InAppLoginScreen
import com.seven.sins.ui.theme.ClaudeTheme
import com.seven.sins.ui.theme.resolveStrings
import java.io.File

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()
    private val resumeTick = mutableStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick.value++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHighestRefreshRate()

        setContent {
            val installState by vm.installer.state.collectAsState()
            val engineState by vm.uiState.collectAsState()
            val prefs by vm.engine.prefs.collectAsState()
            val quota by vm.quotaState.collectAsState()
            val memoryState by vm.memoryManager.state.collectAsState()
            val knowledgeState by vm.knowledgeManager.state.collectAsState()
            val oauthState by vm.oauthState.collectAsState()
            val pendingAtts by vm.pendingAttachments.collectAsState()
            val voiceState by vm.voiceRecorder.state.collectAsState()
            val uploadsBytes by vm.uploadsBytes.collectAsState()
            val loginProfile by vm.inAppLoginProfile.collectAsState()
            val refreshVeilVisible by vm.refreshVeilVisible.collectAsState()
            val sessionLoading by vm.sessionLoading.collectAsState()

            val isDark = when (prefs.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
            }

            val strings = remember(prefs.language) { resolveStrings(prefs.language) }
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(Unit) {
                vm.toast.collect { msg ->
                    snackbarHostState.showSnackbar(msg)
                }
            }

            // Native Android Activity Result Launchers (Photo Picker, Camera, Audio, Files, Mic Perm)
            var pendingCameraFile by remember { mutableStateOf<File?>(null) }

            val photoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
            ) { uris -> vm.importUris(uris) }

            val filePicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenMultipleDocuments()
            ) { uris -> vm.importUris(uris) }

            val cameraLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.TakePicture()
            ) { ok ->
                val f = pendingCameraFile
                pendingCameraFile = null
                if (ok && f != null) vm.importCameraFile(f)
            }

            val cameraPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    val (uri, file) = vm.attachmentManager.createCameraCaptureUri()
                    pendingCameraFile = file
                    cameraLauncher.launch(uri)
                }
            }

            val micPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) vm.toggleVoiceRecording()
            }

            val importVaultLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) vm.importVaultFromUri(uri)
            }

            val exportVaultLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri ->
                if (uri != null) vm.exportVaultToUri(uri)
            }

            val importKnowledgeLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) vm.importKnowledgeFromUri(uri)
            }

            val exportKnowledgeLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri ->
                if (uri != null) vm.exportKnowledgeToUri(uri)
            }

            ClaudeTheme(
                themeMode = prefs.themeMode,
                dynamicColor = prefs.dynamicColor,
                colorPalette = prefs.colorPalette,
                fontChoice = prefs.fontChoice
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusable()
                ) {
                    when {
                        (engineState.engineMode == EngineMode.STANDALONE && installState.coreReady && engineState.needsLogin) || loginProfile != null -> {
                            val isBridge = engineState.engineMode == EngineMode.LOCAL_BRIDGE
                            val targetPid = loginProfile ?: engineState.activeProfile
                            val canCancel = !(engineState.engineMode == EngineMode.STANDALONE && installState.coreReady && engineState.needsLogin)
                            InAppLoginScreen(
                                oauthState = oauthState,
                                isBridgeMode = isBridge,
                                targetProfileId = targetPid,
                                canCancelToChat = canCancel,
                                strings = strings,
                                onStartLogin = { vm.startOAuthLogin(targetPid) },
                                onImportBackup = {
                                    importVaultLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                },
                                onOpenUrl = { vm.openExternalUrl(it) },
                                onSubmitManualCode = { vm.submitOAuthCode(it) },
                                onCancelLogin = { vm.cancelOAuthLogin() }
                            )
                        }
                        else -> {
                            ClaudeChatScreen(
                                state = engineState,
                                prefs = prefs,
                                quota = quota,
                                memoryState = memoryState,
                                knowledgeState = knowledgeState,
                                installState = installState,
                                sessionLoading = sessionLoading,
                                uploadsBytes = uploadsBytes,
                                hasAllFilesAccess = remember(resumeTick.value) { hasAllFilesPermission() },
                                pendingAttachments = pendingAtts,
                                voiceState = voiceState,
                                strings = strings,
                                snackbarHostState = snackbarHostState,
                                loadDir = { vm.loadDirectory(it) },
                                formatPath = { vm.attachmentManager.formatDisplayPath(it) },
                                formatBytes = { vm.installer.formatBytes(it) },
                                loadFilePreview = { vm.loadFilePreview(it) },
                                onRefreshRuntimeStatus = { vm.refreshRuntimeStatus() },
                                onInstallCore = { vm.installAntigravityCore() },
                                onRemoveCore = { vm.removeAntigravityCore() },
                                onInstallBase = { vm.installLinuxBase(it) },
                                onRemoveBase = { vm.removeLinuxBase() },
                                onInstallPackages = { vm.installToolPackages(it) },
                                onUpgradePackages = { vm.upgradeAllPackages() },
                                onCancelRuntimeTask = { vm.cancelRuntimeTask() },
                                onSend = { vm.sendPrompt(it) },
                                onStop = { vm.stopTurn() },
                                onNewChat = { vm.newChat() },
                                onSelectSession = { vm.loadSession(it) },
                                onDeleteSession = { vm.deleteSession(it) },
                                onRefreshSessions = { manual -> vm.refreshSessions(manual) },
                                onSelectConfig = { id, v -> vm.setConfig(id, v) },
                                onResolvePermission = { rpcId, optId, auto ->
                                    vm.resolvePermission(rpcId, optId, auto)
                                },
                                onSelectWorkspace = { cwd -> vm.newChat(cwd) },
                                onRefreshQuota = { vm.refreshQuota(it) },
                                onSwitchAccount = { vm.switchAccount(it) },
                                onLoginAccount = { pid -> vm.startOAuthLogin(pid) },
                                onLogoutAccount = { vm.logoutAccount(it) },
                                onImportBackup = {
                                    importVaultLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                },
                                onExportBackup = {
                                    exportVaultLauncher.launch("sevensins-accounts-backup.zip")
                                },
                                onToggleMemory = { vm.setMemoryEnabled(it) },
                                onAddMemory = { vm.addMemory(it) },
                                onDeleteMemory = { vm.deleteMemory(it) },
                                onClearMemories = { vm.clearAllMemories() },
                                onUpdateDisplayPrefs = { t, l, s, dyn, pal -> vm.updateDisplayPrefs(t, l, s, dyn, pal) },
                                onSwitchEngineMode = { mode, url -> vm.switchEngineMode(mode, url) },
                                onRetryBridge = { vm.retryBridgeConnection() },
                                onToggleAutoApprove = { vm.toggleAutoApprove(it) },
                                onSyncKnowledgeFromTermux = { vm.syncKnowledgeFromTermux() },
                                onImportKnowledgeZip = {
                                    importKnowledgeLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                },
                                onExportKnowledgeZip = {
                                    exportKnowledgeLauncher.launch("sevensins-knowledge.zip")
                                },
                                onRequestStorageAccess = { requestAllFilesPermission() },
                                onClearUploads = { vm.clearUploadsCache() },
                                onRestartEngine = { vm.restartEngine() },
                                onRemovePendingAttachment = { vm.removePendingAttachment(it) },
                                onPickCamera = {
                                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) ==
                                        PackageManager.PERMISSION_GRANTED
                                    ) {
                                        val (uri, file) = vm.attachmentManager.createCameraCaptureUri()
                                        pendingCameraFile = file
                                        cameraLauncher.launch(uri)
                                    } else {
                                        cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                onPickPhotoVideo = {
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                    )
                                },
                                onPickFiles = { filePicker.launch(arrayOf("*/*")) },
                                onVoiceToggle = {
                                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) ==
                                        PackageManager.PERMISSION_GRANTED
                                    ) {
                                        vm.toggleVoiceRecording()
                                    } else {
                                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                onVoiceCancel = { vm.cancelVoiceRecording() },
                                onOpenExternalUrl = { vm.openExternalUrl(it) }
                            )
                        }
                    }

                    // Pure AGY Local solid silky refresh veil on theme, language, font, account switch, or restart
                    RefreshVeilOverlay(visible = refreshVeilVisible)
                }
            }
        }
    }

    private fun requestHighestRefreshRate() {
        try {
            val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
            val best = disp?.supportedModes?.maxByOrNull { it.refreshRate }
            if (best != null && best.refreshRate > 60f) {
                val lp = window.attributes
                lp.preferredDisplayModeId = best.modeId
                window.attributes = lp
            }
        } catch (_: Throwable) {
        }
    }

    private fun hasAllFilesPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }
}
