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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.seven.sins.engine.ThemeMode
import com.seven.sins.ui.components.RefreshVeilOverlay
import com.seven.sins.ui.screens.ClaudeChatScreen
import com.seven.sins.ui.screens.ContainerSetupScreen
import com.seven.sins.ui.screens.InAppLoginScreen
import com.seven.sins.ui.theme.ClaudeTheme
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.resolveStrings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()
    private val resumeTick = mutableStateOf(0)
    private var hasResumedOnce = false

    override fun onResume() {
        super.onResume()
        resumeTick.value++
        if (hasResumedOnce) {
            vm.onAppResumed()
        } else {
            hasResumedOnce = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHighestRefreshRate()

        setContent {
            val engineState by vm.uiState.collectAsStateWithLifecycle()
            val prefs by vm.prefs.collectAsStateWithLifecycle()
            val dsStatus by vm.droidspacesStatus.collectAsStateWithLifecycle()
            val runtimeState by vm.runtimeState.collectAsStateWithLifecycle()
            val providers by vm.providers.collectAsStateWithLifecycle()
            val quota by vm.quotaState.collectAsStateWithLifecycle()
            val memoryState by vm.memoryState.collectAsStateWithLifecycle()
            val oauthState by vm.oauthState.collectAsStateWithLifecycle()
            val pendingAtts by vm.pendingAttachments.collectAsStateWithLifecycle()
            val voiceState by vm.voiceState.collectAsStateWithLifecycle()
            val uploadsBytes by vm.uploadsBytes.collectAsStateWithLifecycle()
            val loginProfile by vm.inAppLoginProfile.collectAsStateWithLifecycle()
            val refreshVeilVisible by vm.refreshVeilVisible.collectAsStateWithLifecycle()
            val sessionLoading by vm.sessionLoading.collectAsStateWithLifecycle()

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
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(msg)
                }
            }

            var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }

            val photoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
            ) { uris -> vm.importUris(uris) }

            val filePicker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenMultipleDocuments()
            ) { uris -> vm.importUris(uris) }

            val cameraLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.TakePicture()
            ) { ok ->
                val p = pendingCameraPath
                pendingCameraPath = null
                if (p != null) {
                    val f = File(p)
                    if (ok) vm.importCameraFile(f) else f.delete()
                }
            }

            val cameraPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    runCatching {
                        val (uri, file) = vm.attachmentManager.createCameraCaptureUri()
                        pendingCameraPath = file.absolutePath
                        cameraLauncher.launch(uri)
                    }
                }
            }

            val micPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) vm.toggleVoiceRecording()
            }

            val storagePermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { resumeTick.value++ }

            val vaultExportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/zip")
            ) { uri -> if (uri != null) vm.exportAgyVault(uri) }

            val vaultImportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri -> if (uri != null) vm.importAgyVault(uri) }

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
                    if (loginProfile != null) {
                        val targetPid = loginProfile ?: engineState.activeProfile
                        InAppLoginScreen(
                            oauthState = oauthState,
                            targetProfileId = targetPid,
                            strings = strings,
                            onStartLogin = { vm.startOAuthLogin(targetPid) },
                            onOpenUrl = { vm.openExternalUrl(it) },
                            onSubmitManualCode = { vm.submitOAuthCode(it) },
                            onCancelLogin = { vm.cancelOAuthLogin() }
                        )
                    } else if (prefs.selectedContainer.isBlank() && !engineState.connected && !engineState.connecting) {
                        ContainerSetupScreen(
                            dsStatus = dsStatus,
                            initialStorageMode = prefs.androidStorageMode,
                            strings = strings,
                            onRefresh = { vm.refreshDroidspaces() },
                            onSetupConnect = { name, mode -> vm.setupAndConnectContainer(name, mode) }
                        )
                    } else {
                        ClaudeChatScreen(
                            state = engineState,
                            prefs = prefs,
                            dsStatus = dsStatus,
                            runtimeState = runtimeState,
                            providers = providers,
                            quota = quota,
                            memoryState = memoryState,
                            sessionLoading = sessionLoading,
                            uploadsBytes = uploadsBytes,
                            hasAllFilesAccess = remember(resumeTick.value) { hasAllFilesPermission() },
                            pendingAttachments = pendingAtts,
                            voiceState = voiceState,
                            strings = strings,
                            loadDir = { vm.loadDirectory(it) },
                            formatPath = { vm.attachmentManager.formatDisplayPath(it) },
                            loadFilePreview = { vm.loadFilePreview(it) },
                            onSelectAgent = { vm.selectAgent(it) },
                            onRefreshDroidspaces = { vm.refreshDroidspaces() },
                            onConnectContainer = { vm.connectContainer(it) },
                            onStartContainer = { vm.startContainer(it) },
                            onStopContainer = { vm.stopContainer(it) },
                            onUpdateStorageMode = { vm.updateAndroidStorageMode(it) },
                            onUnlinkContainer = { vm.unlinkContainer() },
                            onRefreshRuntimeStatus = { vm.refreshRuntimeStatus() },
                            onCheckRuntimeUpdates = { vm.checkRuntimeUpdates() },
                            onInstallRuntimeComponent = { vm.installRuntimeComponent(it) },
                            onUpdateAllRuntime = { vm.updateAllRuntime() },
                            onInstallCustomApt = { vm.installCustomApt(it) },
                            onSaveProvider = { id, name, mode, url, key, models, defModel, en, act ->
                                vm.saveProvider(id, name, mode, url, key, models, defModel, en, act)
                            },
                            onDeleteProvider = { vm.deleteProvider(it) },
                            onActivateProvider = { vm.activateProvider(it) },
                            onTestProvider = { vm.testProvider(it) },
                            onDiscoverProviderModels = { id, mode, url, key ->
                                vm.discoverProviderModels(id, mode, url, key)
                            },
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
                            onRefreshQuota = { vm.refreshQuota() },
                            onSwitchAccount = { vm.switchAccount(it) },
                            onLoginAccount = { pid -> vm.startOAuthLogin(pid) },
                            onLogoutAccount = { vm.logoutAccount(it) },
                            onBackupAgyVault = {
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                                runCatching { vaultExportLauncher.launch("sevensins-agy-accounts-$stamp.zip") }
                            },
                            onRestoreAgyVault = {
                                runCatching {
                                    vaultImportLauncher.launch(
                                        arrayOf("application/zip", "application/octet-stream", "*/*")
                                    )
                                }
                            },
                            onToggleMemory = { vm.setMemoryEnabled(it) },
                            onAddMemory = { vm.addMemory(it) },
                            onDeleteMemory = { vm.deleteMemory(it) },
                            onClearMemories = { vm.clearAllMemories() },
                            onUpdateDisplayPrefs = { t, l, f, dyn, pal ->
                                vm.updateDisplayPrefs(t, l, f, dyn, pal)
                            },
                            onUpdateDaemonUrlOverride = { vm.updateDaemonUrlOverride(it) },
                            onToggleAutoApprove = { vm.toggleAutoApprove(it) },
                            onRequestStorageAccess = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    requestAllFilesPermission()
                                } else {
                                    storagePermLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_EXTERNAL_STORAGE,
                                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                                        )
                                    )
                                }
                            },
                            onClearUploads = { vm.clearUploadsCache() },
                            onRestartEngine = { vm.restartAgent() },
                            onRemovePendingAttachment = { vm.removePendingAttachment(it) },
                            onPickCamera = {
                                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) ==
                                    PackageManager.PERMISSION_GRANTED
                                ) {
                                    runCatching {
                                        val (uri, file) = vm.attachmentManager.createCameraCaptureUri()
                                        pendingCameraPath = file.absolutePath
                                        cameraLauncher.launch(uri)
                                    }
                                } else {
                                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            onPickPhotoVideo = {
                                runCatching {
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                    )
                                }
                            },
                            onPickFiles = {
                                runCatching { filePicker.launch(arrayOf("*/*")) }
                            },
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

                    val colors = LocalClaudeColors.current
                    val appFont = LocalAppFontFamily.current
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 56.dp, start = 20.dp, end = 20.dp)
                    ) { data ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.bgElevated,
                            shadowElevation = 4.dp
                        ) {
                            Text(
                                text = data.visuals.message,
                                fontFamily = appFont,
                                fontSize = 13.5.sp,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                    }

                    RefreshVeilOverlay(visible = refreshVeilVisible)
                }
            }
        }
    }

    private fun requestHighestRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val modes = display?.supportedModes ?: return
                val best = modes.maxByOrNull { it.refreshRate } ?: return
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = best.modeId
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun hasAllFilesPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (_: Throwable) {
                }
            }
        }
    }
}
