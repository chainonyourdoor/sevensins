package com.seven.sins.ui.screens

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.engine.AppLang
import com.seven.sins.engine.AttachmentKind
import com.seven.sins.engine.AttachmentMeta
import com.seven.sins.engine.ColorPalette
import com.seven.sins.engine.DirEntry
import com.seven.sins.engine.EngineMode
import com.seven.sins.engine.EngineUiState
import com.seven.sins.engine.FilePreviewData
import com.seven.sins.engine.FontChoice
import com.seven.sins.engine.KnowledgeState
import com.seven.sins.engine.MemoryState
import com.seven.sins.engine.MessageRole
import com.seven.sins.engine.QuotaState
import com.seven.sins.engine.SessionSummary
import com.seven.sins.engine.ThemeMode
import com.seven.sins.engine.UserPrefs
import com.seven.sins.media.VoiceRecordState
import com.seven.sins.ui.components.AssistantMessageBlock
import com.seven.sins.ui.components.ClaudeComposer
import com.seven.sins.ui.components.ClaudeSparkMark
import com.seven.sins.ui.components.LiveActivityIndicator
import com.seven.sins.ui.components.PermissionApprovalCard
import com.seven.sins.ui.components.UserMessageBubble
import com.seven.sins.ui.sheets.AccountsBottomSheet
import com.seven.sins.ui.sheets.AttachBottomSheet
import com.seven.sins.ui.sheets.FilePreviewDialog
import com.seven.sins.ui.sheets.ImageLightboxDialog
import com.seven.sins.ui.sheets.MemoryBottomSheet
import com.seven.sins.ui.sheets.ModelConfigBottomSheet
import com.seven.sins.ui.sheets.QuotaBottomSheet
import com.seven.sins.runtime.RuntimeInstallState
import com.seven.sins.ui.sheets.RuntimeManagerBottomSheet
import com.seven.sins.ui.sheets.SettingsBottomSheet
import com.seven.sins.ui.sheets.WorkspaceBottomSheet
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClaudeChatScreen(
    state: EngineUiState,
    prefs: UserPrefs,
    quota: QuotaState,
    memoryState: MemoryState,
    knowledgeState: KnowledgeState,
    installState: RuntimeInstallState,
    sessionLoading: Boolean,
    uploadsBytes: Long,
    hasAllFilesAccess: Boolean,
    pendingAttachments: List<AttachmentMeta>,
    voiceState: VoiceRecordState,
    strings: UiStrings,
    snackbarHostState: SnackbarHostState,
    loadDir: suspend (String) -> Triple<List<DirEntry>, String?, List<DirEntry>>,
    formatPath: (String) -> String,
    formatBytes: (Long) -> String,
    loadFilePreview: suspend (String) -> FilePreviewData,
    onRefreshRuntimeStatus: () -> Unit,
    onInstallCore: () -> Unit,
    onRemoveCore: () -> Unit,
    onInstallBase: (Boolean) -> Unit,
    onRemoveBase: () -> Unit,
    onInstallPackages: (List<String>) -> Unit,
    onUpgradePackages: () -> Unit,
    onCancelRuntimeTask: () -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (SessionSummary) -> Unit,
    onDeleteSession: (SessionSummary) -> Unit,
    onRefreshSessions: (Boolean) -> Unit,
    onSelectConfig: (String, String) -> Unit,
    onResolvePermission: (String, String, Boolean) -> Unit,
    onSelectWorkspace: (String) -> Unit,
    onRefreshQuota: (Boolean) -> Unit,
    onSwitchAccount: (String) -> Unit,
    onLoginAccount: (String) -> Unit,
    onLogoutAccount: (String) -> Unit,
    onImportBackup: () -> Unit,
    onExportBackup: () -> Unit,
    onToggleMemory: (Boolean) -> Unit,
    onAddMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearMemories: () -> Unit,
    onUpdateDisplayPrefs: (ThemeMode, AppLang, FontChoice, Boolean, ColorPalette) -> Unit,
    onSwitchEngineMode: (EngineMode, String) -> Unit,
    onRetryBridge: () -> Unit,
    onToggleAutoApprove: (Boolean) -> Unit,
    onSyncKnowledgeFromTermux: () -> Unit,
    onImportKnowledgeZip: () -> Unit,
    onExportKnowledgeZip: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onClearUploads: () -> Unit,
    onRestartEngine: () -> Unit,
    onRemovePendingAttachment: (String) -> Unit,
    onPickCamera: () -> Unit,
    onPickPhotoVideo: () -> Unit,
    onPickFiles: () -> Unit,
    onVoiceToggle: () -> Unit,
    onVoiceCancel: () -> Unit,
    onOpenExternalUrl: (String) -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val listState = rememberLazyListState()

    var composerText by remember { mutableStateOf("") }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showQuotaSheet by remember { mutableStateOf(false) }
    var showWorkspaceSheet by remember { mutableStateOf(false) }
    var showAccountsSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showRuntimeSheet by remember { mutableStateOf(false) }
    var showMemorySheet by remember { mutableStateOf(false) }
    var activeFilePreview by remember { mutableStateOf<FilePreviewData?>(null) }
    var activeLightbox by remember { mutableStateOf<Pair<String, String>?>(null) }

    val anyOverlayOpen = showAttachSheet || showModelSheet || showQuotaSheet ||
        showWorkspaceSheet || showAccountsSheet || showSettingsSheet ||
        showRuntimeSheet || showMemorySheet || activeFilePreview != null || activeLightbox != null

    LaunchedEffect(anyOverlayOpen) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    LaunchedEffect(drawerState.currentValue, drawerState.targetValue) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    // True pixel-accurate bottom detection (works even inside 3,000px+ multi-tool assistant messages!)
    val canScrollDown by remember {
        derivedStateOf {
            if (!listState.canScrollForward) return@derivedStateOf false
            val layout = listState.layoutInfo
            val total = layout.totalItemsCount
            if (total == 0) return@derivedStateOf false
            val lastVisible = layout.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            if (lastVisible.index < total - 1) return@derivedStateOf true
            val remainingPx = (lastVisible.offset + lastVisible.size) - layout.viewportEndOffset
            remainingPx > 36
        }
    }

    var autoFollowBottom by remember { mutableStateOf(true) }

    // Respect manual scroll-up: pause auto-follow when user drags away from bottom, resume at bottom
    LaunchedEffect(listState.isScrollInProgress, canScrollDown) {
        if (listState.isScrollInProgress && canScrollDown) {
            autoFollowBottom = false
        } else if (!canScrollDown) {
            autoFollowBottom = true
        }
    }

    suspend fun scrollToTrueBottom(animated: Boolean = false) {
        val target = state.messages.size + if (state.busy) 1 else 0
        if (animated) {
            listState.animateScrollToItem(target)
        } else {
            listState.scrollToItem(target, 10_000)
        }
        // Two-frame settle pass after Compose measures tall multi-tool/markdown items
        repeat(2) {
            withFrameNanos { }
            val finalIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
            if (listState.canScrollForward) {
                listState.scrollToItem(finalIdx, 10_000)
            }
        }
    }

    val lastMsgTailKey = state.messages.lastOrNull()?.let {
        "${it.id}:${it.text.length}:${it.thought.length}:${it.tools.size}:${it.tools.lastOrNull()?.status}:${it.plan.size}:${state.busy}"
    }

    // Whenever a conversation loads or switches, snap cleanly to the true very bottom
    LaunchedEffect(state.sessionId, state.messages.firstOrNull()?.id, state.messages.size) {
        if (state.messages.isNotEmpty()) {
            autoFollowBottom = true
            scrollToTrueBottom(animated = false)
        }
    }

    // Smoothly follow live streaming tokens, thoughts, tools, and busy indicator while anchored at bottom
    LaunchedEffect(lastMsgTailKey, state.busy) {
        if (state.messages.isNotEmpty() && autoFollowBottom) {
            scrollToTrueBottom(animated = false)
        }
    }

    // Bottom sheets & modals
    if (showAttachSheet) {
        AttachBottomSheet(
            strings = strings,
            onDismiss = { showAttachSheet = false },
            onCamera = onPickCamera,
            onPhotoVideo = onPickPhotoVideo,
            onFiles = onPickFiles
        )
    }
    if (showModelSheet) {
        ModelConfigBottomSheet(
            configOptions = state.configOptions,
            strings = strings,
            onDismiss = { showModelSheet = false },
            onSelect = onSelectConfig
        )
    }
    if (showQuotaSheet) {
        LaunchedEffect(Unit) { onRefreshQuota(false) }
        QuotaBottomSheet(
            quota = quota,
            contextUsage = state.contextUsage,
            strings = strings,
            onDismiss = { showQuotaSheet = false },
            onRefresh = { onRefreshQuota(true) }
        )
    }
    if (showWorkspaceSheet) {
        WorkspaceBottomSheet(
            initialPath = state.cwd,
            hasAllFilesAccess = hasAllFilesAccess,
            isBridgeMode = state.engineMode == EngineMode.LOCAL_BRIDGE,
            loadDir = loadDir,
            formatPath = formatPath,
            strings = strings,
            onDismiss = { showWorkspaceSheet = false },
            onRequestStorageAccess = onRequestStorageAccess,
            onSelectPath = onSelectWorkspace
        )
    }
    if (showAccountsSheet) {
        AccountsBottomSheet(
            profiles = state.profiles,
            isBridgeMode = state.engineMode == EngineMode.LOCAL_BRIDGE,
            strings = strings,
            onDismiss = { showAccountsSheet = false },
            onSwitch = onSwitchAccount,
            onLogin = onLoginAccount,
            onLogout = onLogoutAccount,
            onImportBackup = onImportBackup,
            onExportBackup = onExportBackup
        )
    }
    if (showSettingsSheet) {
        SettingsBottomSheet(
            prefs = prefs,
            autoApprove = state.autoApprove,
            coreReady = installState.coreReady,
            envReady = installState.envReady,
            installBusy = installState.busy,
            installStatus = installState.statusText,
            agyVersion = installState.agyVersion,
            knowledgeState = knowledgeState,
            bridgeConnected = state.bridgeConnected,
            uploadsBytes = uploadsBytes,
            hasAllFilesAccess = hasAllFilesAccess,
            strings = strings,
            onDismiss = { showSettingsSheet = false },
            onOpenRuntimeManager = {
                onRefreshRuntimeStatus()
                showRuntimeSheet = true
            },
            onUpdatePrefs = onUpdateDisplayPrefs,
            onSwitchEngineMode = onSwitchEngineMode,
            onToggleAutoApprove = onToggleAutoApprove,
            onSyncKnowledgeFromTermux = onSyncKnowledgeFromTermux,
            onImportKnowledgeZip = onImportKnowledgeZip,
            onExportKnowledgeZip = onExportKnowledgeZip,
            onRequestStorageAccess = onRequestStorageAccess,
            onClearUploads = onClearUploads,
            onRestartEngine = onRestartEngine
        )
    }
    if (showRuntimeSheet) {
        RuntimeManagerBottomSheet(
            installState = installState,
            strings = strings,
            formatBytes = formatBytes,
            onDismiss = { showRuntimeSheet = false },
            onInstallCore = onInstallCore,
            onRemoveCore = onRemoveCore,
            onInstallBase = onInstallBase,
            onRemoveBase = onRemoveBase,
            onInstallPackages = onInstallPackages,
            onUpgradePackages = onUpgradePackages,
            onCancelTask = onCancelRuntimeTask
        )
    }
    if (showMemorySheet) {
        MemoryBottomSheet(
            memoryState = memoryState,
            strings = strings,
            onDismiss = { showMemorySheet = false },
            onToggleEnabled = onToggleMemory,
            onAddMemory = onAddMemory,
            onDeleteMemory = onDeleteMemory,
            onClearAll = onClearMemories
        )
    }
    activeFilePreview?.let { preview ->
        FilePreviewDialog(preview = preview, onDismiss = { activeFilePreview = null })
    }
    activeLightbox?.let { (path, title) ->
        ImageLightboxDialog(path = path, title = title, onDismiss = { activeLightbox = null })
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        scrimColor = colors.scrim,
        drawerContent = {
            ClaudeDrawerContent(
                state = state,
                memoryCount = memoryState.items.size,
                strings = strings,
                formatPath = formatPath,
                onNewChat = {
                    scope.launch { drawerState.close() }
                    onNewChat()
                },
                onSelectSession = { s ->
                    scope.launch { drawerState.close() }
                    onSelectSession(s)
                },
                onDeleteSession = onDeleteSession,
                onRefreshSessions = { onRefreshSessions(true) },
                onOpenWorkspace = {
                    scope.launch { drawerState.close() }
                    showWorkspaceSheet = true
                },
                onOpenMemory = {
                    scope.launch { drawerState.close() }
                    showMemorySheet = true
                },
                onOpenQuota = {
                    scope.launch { drawerState.close() }
                    showQuotaSheet = true
                },
                onOpenAccounts = {
                    scope.launch { drawerState.close() }
                    showAccountsSheet = true
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    showSettingsSheet = true
                }
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.bgPrimary)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Ultra-clean minimal Top Bar (ZERO green dot, ZERO oversized centered title)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        focusManager.clearFocus()
                        scope.launch {
                            onRefreshSessions(false)
                            drawerState.open()
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = "Menu",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(23.dp)
                        )
                    }

                    // Compact left-aligned title ONLY inside an active conversation
                    if (state.messages.isNotEmpty() && state.title.isNotBlank()) {
                        Text(
                            text = state.title,
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp)
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }

                    if (state.messages.isEmpty()) {
                        IconButton(onClick = {
                            focusManager.clearFocus()
                            showMemorySheet = true
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.Psychology,
                                contentDescription = "Memory",
                                tint = if (memoryState.enabled && memoryState.items.isNotEmpty()) {
                                    colors.accent
                                } else {
                                    colors.textSecondary
                                },
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    } else {
                        IconButton(onClick = {
                            focusManager.clearFocus()
                            onNewChat()
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.EditNote,
                                contentDescription = strings.newChat,
                                tint = colors.textPrimary,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    }
                }

                // Sleek top loading hairline when switching/loading a chat or starting engine
                if (sessionLoading || state.starting) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = colors.accent,
                        trackColor = Color.Transparent
                    )
                }

                if (state.engineMode == EngineMode.STANDALONE && (!installState.coreReady || installState.busy)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.heroContainer)
                            .clickable {
                                onRefreshRuntimeStatus()
                                showRuntimeSheet = true
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (installState.busy) {
                                    installState.statusText.ifBlank {
                                        if (strings.isId) "Mengunduh runtime…" else "Downloading runtime…"
                                    }
                                } else {
                                    if (strings.isId) "Runtime belum terinstall" else "Runtime not installed"
                                },
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                color = colors.onHeroContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (installState.busy) {
                                    if (strings.isId) "Ketuk untuk melihat progres" else "Tap to view progress"
                                } else {
                                    if (strings.isId) "Download Antigravity Core & Linux Base di Runtime & Paket"
                                    else "Download Antigravity Core & Linux Base in Runtime & Packages"
                                },
                                fontFamily = appFont,
                                fontSize = 11.sp,
                                color = colors.onHeroContainer.copy(alpha = 0.80f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = if (installState.busy) {
                                if (strings.isId) "Progres" else "Progress"
                            } else {
                                if (strings.isId) "Setup" else "Setup"
                            },
                            fontFamily = appFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            color = colors.onAccent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.accent)
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }

                // Offline Termux Bridge banner (borderless M3 Expressive tonal card)
                if (state.engineMode == EngineMode.LOCAL_BRIDGE && !state.bridgeConnected) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.bgSurface)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudOff,
                            contentDescription = null,
                            tint = colors.warning,
                            modifier = Modifier.size(19.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.bridgeOfflineBannerTitle,
                                fontFamily = appFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.5.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = strings.bridgeOfflineBannerHint,
                                fontFamily = appFont,
                                fontSize = 11.sp,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = strings.retryConnect,
                            fontFamily = appFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            color = colors.onAccent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.accent)
                                .clickable { onRetryBridge() }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                        Text(
                            text = strings.switchToStandalone,
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.5.sp,
                            color = colors.textPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.bgElevated)
                                .clickable { onSwitchEngineMode(EngineMode.STANDALONE, prefs.localServerUrl) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                // Main Content: Floating Animated Welcome Screen OR Chat Stream
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (state.messages.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTapGestures(onTap = {
                                        focusManager.clearFocus(force = true)
                                        keyboardController?.hide()
                                    })
                                }
                                .padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            // Full-color floating zero-gravity animated Antigravity logo!
                            ClaudeSparkMark(
                                size = 56.dp,
                                floating = true
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = strings.greeting(),
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 22.sp,
                                lineHeight = 29.sp,
                                color = colors.textPrimary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(12.dp))

                            // Borderless M3 tonal workspace + tier pill
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.bgSurface)
                                    .clickable { showWorkspaceSheet = true }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (state.engineMode == EngineMode.LOCAL_BRIDGE) {
                                    Text(
                                        text = if (state.bridgeConnected) "Termux Live" else "Termux Offline",
                                        fontFamily = appFont,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.sp,
                                        color = if (state.bridgeConnected) colors.accent else colors.warning
                                    )
                                    Text("·", color = colors.textTertiary, fontSize = 12.sp)
                                }
                                if (state.tierName.isNotBlank()) {
                                    Text(
                                        text = state.tierName,
                                        fontFamily = appFont,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.sp,
                                        color = colors.accent
                                    )
                                    Text("·", color = colors.textTertiary, fontSize = 12.sp)
                                }
                                Text(
                                    text = formatPath(state.cwd),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(Modifier.height(22.dp))

                            // Unified calm M3 Expressive monochrome chips (zero rainbow icons)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                WelcomeQuickChip(Icons.Outlined.Image, colors.accent, strings.mediaChip) {
                                    onPickPhotoVideo()
                                }
                                WelcomeQuickChip(Icons.Outlined.History, colors.accent, strings.historyChip) {
                                    scope.launch {
                                        onRefreshSessions(false)
                                        drawerState.open()
                                    }
                                }
                                WelcomeQuickChip(Icons.Outlined.DonutLarge, colors.accent, strings.quotaChip) {
                                    showQuotaSheet = true
                                }
                                WelcomeQuickChip(Icons.Outlined.FolderOpen, colors.accent, strings.folderChip) {
                                    showWorkspaceSheet = true
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            items(state.messages, key = { it.id }) { msg ->
                                when (msg.role) {
                                    MessageRole.USER -> UserMessageBubble(
                                        message = msg,
                                        onAttachmentClick = { att ->
                                            if (att.kind == AttachmentKind.IMAGE) {
                                                activeLightbox = (att.previewUrl ?: att.path) to att.name
                                            } else {
                                                scope.launch { activeFilePreview = loadFilePreview(att.path) }
                                            }
                                        }
                                    )
                                    MessageRole.ASSISTANT -> AssistantMessageBlock(
                                        message = msg,
                                        strings = strings,
                                        onLinkClick = { url ->
                                            if (url.startsWith("file://") || url.startsWith("/")) {
                                                scope.launch { activeFilePreview = loadFilePreview(url) }
                                            } else {
                                                onOpenExternalUrl(url)
                                            }
                                        }
                                    )
                                    MessageRole.SYSTEM -> {
                                        Text(
                                            text = msg.text,
                                            fontFamily = appFont,
                                            fontSize = 13.sp,
                                            color = colors.danger,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(colors.danger.copy(alpha = 0.1f))
                                                .padding(12.dp)
                                        )
                                    }
                                }
                            }

                            // Unmistakable live thinking/activity status card while busy
                            if (state.busy) {
                                item(key = "__live_activity__") {
                                    LiveActivityIndicator(
                                        lastMessage = state.messages.lastOrNull(),
                                        strings = strings
                                    )
                                }
                            }

                            // Bottom sentinel item so scrollToItem always reaches the true bottom pixel
                            item(key = "__bottom_anchor__") {
                                Spacer(Modifier.height(6.dp))
                            }
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = canScrollDown && state.messages.isNotEmpty(),
                            enter = fadeIn() + scaleIn(initialScale = 0.85f),
                            exit = fadeOut() + scaleOut(targetScale = 0.85f),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 4.dp)
                        ) {
                            Box(modifier = Modifier.padding(8.dp)) {
                                Surface(
                                    onClick = {
                                        autoFollowBottom = true
                                        scope.launch {
                                            scrollToTrueBottom(animated = true)
                                        }
                                    },
                                    shape = CircleShape,
                                    color = colors.bgElevated,
                                    shadowElevation = 3.dp,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = strings.scrollToBottom,
                                            tint = colors.accent,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Pending Permission Approval Dock
                state.pendingPermissions.firstOrNull()?.let { perm ->
                    PermissionApprovalCard(
                        request = perm,
                        strings = strings,
                        onResolve = { optId, auto -> onResolvePermission(perm.rpcId, optId, auto) }
                    )
                }

                // Native 120Hz Floating Rounded Composer
                ClaudeComposer(
                    text = composerText,
                    onTextChange = { composerText = it },
                    pendingAttachments = pendingAttachments,
                    onRemoveAttachment = onRemovePendingAttachment,
                    onPreviewAttachment = { att ->
                        if (att.kind == AttachmentKind.IMAGE) {
                            activeLightbox = (att.previewUrl ?: att.path) to att.name
                        } else {
                            scope.launch { activeFilePreview = loadFilePreview(att.path) }
                        }
                    },
                    configOptions = state.configOptions,
                    availableCommands = state.availableCommands,
                    busy = state.busy,
                    hasMessages = state.messages.isNotEmpty(),
                    voiceState = voiceState,
                    strings = strings,
                    onAttachClick = { showAttachSheet = true },
                    onModelClick = { showModelSheet = true },
                    onVoiceToggle = onVoiceToggle,
                    onVoiceCancel = onVoiceCancel,
                    onSend = {
                        val toSend = composerText
                        composerText = ""
                        autoFollowBottom = true
                        onSend(toSend)
                    },
                    onStop = onStop
                )
            }

            // Sleek floating pill toast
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
        }
    }
}

@Composable
private fun WelcomeQuickChip(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    onClick: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.bgSurface)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(icon, label, tint = iconTint, modifier = Modifier.size(16.dp))
        Text(
            text = label,
            fontFamily = appFont,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            color = colors.textPrimary
        )
    }
}
