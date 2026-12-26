package com.seven.sins.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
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
import com.seven.sins.engine.AgentKind
import com.seven.sins.engine.AndroidStorageMode
import com.seven.sins.engine.AppLang
import com.seven.sins.engine.AttachmentKind
import com.seven.sins.engine.AttachmentMeta
import com.seven.sins.engine.ColorPalette
import com.seven.sins.engine.ContainerRuntimeState
import com.seven.sins.engine.CustomProvider
import com.seven.sins.engine.DirEntry
import com.seven.sins.engine.DroidspacesStatus
import com.seven.sins.engine.EngineUiState
import com.seven.sins.engine.FilePreviewData
import com.seven.sins.engine.FontChoice
import com.seven.sins.engine.MemoryState
import com.seven.sins.engine.MessageRole
import com.seven.sins.engine.ProviderApiMode
import com.seven.sins.engine.ProviderTestResult
import com.seven.sins.engine.QuotaState
import com.seven.sins.engine.SessionSummary
import com.seven.sins.engine.ThemeMode
import com.seven.sins.engine.UserPrefs
import com.seven.sins.media.VoiceRecordState
import com.seven.sins.ui.components.AppPage
import com.seven.sins.ui.components.AssistantMessageBlock
import com.seven.sins.ui.components.ClaudeComposer
import com.seven.sins.ui.components.ClaudeSparkMark
import com.seven.sins.ui.components.LiveActivityIndicator
import com.seven.sins.ui.components.PermissionApprovalCard
import com.seven.sins.ui.components.UserMessageBubble
import com.seven.sins.ui.sheets.AttachBottomSheet
import com.seven.sins.ui.sheets.ContainerToolsPage
import com.seven.sins.ui.sheets.FilePreviewDialog
import com.seven.sins.ui.sheets.ImageLightboxDialog
import com.seven.sins.ui.sheets.MemoryPage
import com.seven.sins.ui.sheets.ModelConfigBottomSheet
import com.seven.sins.ui.sheets.ProvidersPage
import com.seven.sins.ui.sheets.QuotaBottomSheet
import com.seven.sins.ui.sheets.SettingsPage
import com.seven.sins.ui.sheets.WorkspaceBottomSheet
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClaudeChatScreen(
    state: EngineUiState,
    prefs: UserPrefs,
    dsStatus: DroidspacesStatus,
    runtimeState: ContainerRuntimeState,
    providers: List<CustomProvider>,
    quota: QuotaState,
    memoryState: MemoryState,
    sessionLoading: Boolean,
    uploadsBytes: Long,
    hasAllFilesAccess: Boolean,
    pendingAttachments: List<AttachmentMeta>,
    voiceState: VoiceRecordState,
    strings: UiStrings,
    loadDir: suspend (String) -> Triple<List<DirEntry>, String?, List<DirEntry>>,
    formatPath: (String) -> String,
    loadFilePreview: suspend (String) -> FilePreviewData,
    onSelectAgent: (AgentKind) -> Unit,
    onRefreshDroidspaces: () -> Unit,
    onConnectContainer: (String) -> Unit,
    onStartContainer: (String) -> Unit,
    onStopContainer: (String) -> Unit,
    onUpdateStorageMode: (AndroidStorageMode) -> Unit,
    onUnlinkContainer: () -> Unit,
    onRefreshRuntimeStatus: () -> Unit,
    onCheckRuntimeUpdates: () -> Unit,
    onInstallRuntimeComponent: (String) -> Unit,
    onUpdateAllRuntime: () -> Unit,
    onInstallCustomApt: (List<String>) -> Unit,
    onSaveProvider: (String?, String, ProviderApiMode, String, String, List<String>, String, Boolean, Boolean) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onActivateProvider: (String) -> Unit,
    onTestProvider: suspend (String) -> ProviderTestResult,
    onDiscoverProviderModels: suspend (String?, ProviderApiMode, String, String) -> ProviderTestResult,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (SessionSummary) -> Unit,
    onDeleteSession: (SessionSummary) -> Unit,
    onRefreshSessions: (Boolean) -> Unit,
    onSelectConfig: (String, String) -> Unit,
    onResolvePermission: (String, String, Boolean) -> Unit,
    onSelectWorkspace: (String) -> Unit,
    onRefreshQuota: () -> Unit,
    onSwitchAccount: (String) -> Unit,
    onLoginAccount: (String) -> Unit,
    onLogoutAccount: (String) -> Unit,
    onBackupAgyVault: () -> Unit,
    onRestoreAgyVault: () -> Unit,
    onToggleMemory: (Boolean) -> Unit,
    onAddMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearMemories: () -> Unit,
    onUpdateDisplayPrefs: (ThemeMode, AppLang, FontChoice, Boolean, ColorPalette) -> Unit,
    onUpdateDaemonUrlOverride: (String) -> Unit,
    onToggleAutoApprove: (Boolean) -> Unit,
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
    val pageStack = remember { mutableStateListOf<AppPage>() }
    var activeFilePreview by remember { mutableStateOf<FilePreviewData?>(null) }
    var activeLightbox by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun openPage(page: AppPage) {
        if (page == AppPage.CONTAINER_TOOLS) onRefreshRuntimeStatus()
        if (pageStack.lastOrNull() != page) {
            pageStack.add(page)
        }
    }

    fun popPage() {
        if (pageStack.isNotEmpty()) {
            pageStack.removeAt(pageStack.lastIndex)
        }
    }

    val anyOverlayOpen = showAttachSheet || showModelSheet || showQuotaSheet ||
        showWorkspaceSheet || pageStack.isNotEmpty() || activeFilePreview != null || activeLightbox != null
    val focusSink = remember { FocusRequester() }
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    val isDrawerOpen = drawerState.targetValue == DrawerValue.Open

    fun dismissInputFocus() {
        val focusedSink = runCatching {
            focusSink.requestFocus()
            true
        }.getOrDefault(false)
        if (!focusedSink) {
            focusManager.clearFocus(force = true)
        }
        keyboardController?.hide()
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        dismissInputFocus()
    }

    LaunchedEffect(anyOverlayOpen) {
        if (anyOverlayOpen) {
            dismissInputFocus()
        }
    }

    LaunchedEffect(drawerState) {
        snapshotFlow { drawerState.targetValue }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                dismissInputFocus()
            }
    }

    LaunchedEffect(isUserDragging) {
        if (isUserDragging) {
            dismissInputFocus()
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
        LaunchedEffect(Unit) { onRefreshQuota() }
        QuotaBottomSheet(
            quota = quota,
            contextUsage = state.contextUsage,
            strings = strings,
            onDismiss = { showQuotaSheet = false },
            onRefresh = { onRefreshQuota() }
        )
    }
    if (showWorkspaceSheet) {
        WorkspaceBottomSheet(
            initialPath = state.cwd,
            hasAllFilesAccess = hasAllFilesAccess,
            loadDir = loadDir,
            formatPath = formatPath,
            strings = strings,
            onDismiss = { showWorkspaceSheet = false },
            onRequestStorageAccess = onRequestStorageAccess,
            onSelectPath = onSelectWorkspace
        )
    }
    activeFilePreview?.let { preview ->
        FilePreviewDialog(preview = preview, onDismiss = { activeFilePreview = null })
    }
    activeLightbox?.let { (path, title) ->
        ImageLightboxDialog(path = path, title = title, onDismiss = { activeLightbox = null })
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .size(0.dp)
                .focusRequester(focusSink)
                .focusProperties { canFocus = true }
                .focusTarget()
        )

        val updatableCount = runtimeState.components.count { it.installed && it.updateAvailable }

        ModalNavigationDrawer(
            drawerState = drawerState,
            scrimColor = colors.scrim,
            drawerContent = {
                ClaudeDrawerContent(
                    state = state,
                    containerName = dsStatus.selectedContainer.ifBlank { prefs.selectedContainer },
                    providersCount = providers.size,
                    providers = providers,
                    updatableCount = updatableCount,
                    isDrawerOpen = isDrawerOpen,
                    memoryCount = memoryState.items.size,
                    strings = strings,
                    formatPath = formatPath,
                    onSelectAgent = { agent ->
                        scope.launch { drawerState.close() }
                        onSelectAgent(agent)
                    },
                    onClearSearchFocus = { dismissInputFocus() },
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
                        openPage(AppPage.MEMORY)
                    },
                    onOpenQuota = {
                        scope.launch { drawerState.close() }
                        showQuotaSheet = true
                    },
                    onOpenProviders = {
                        scope.launch { drawerState.close() }
                        openPage(AppPage.PROVIDERS)
                    },
                    onOpenContainerTools = {
                        scope.launch { drawerState.close() }
                        openPage(AppPage.CONTAINER_TOOLS)
                    },
                    onOpenSettings = {
                        scope.launch { drawerState.close() }
                        openPage(AppPage.SETTINGS)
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
                        dismissInputFocus()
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
                            dismissInputFocus()
                            openPage(AppPage.MEMORY)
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
                            dismissInputFocus()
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

                // Sleek top loading hairline when switching/loading a chat, connecting, or starting engine
                if (sessionLoading || state.starting || state.connecting) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = colors.accent,
                        trackColor = Color.Transparent
                    )
                }

                val showStatusBanner = (!state.connected && !state.connecting) ||
                    (state.connected && !state.agentInstalled) ||
                    dsStatus.busy ||
                    runtimeState.busy
                if (showStatusBanner) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (dsStatus.busy || runtimeState.busy) colors.heroContainer else colors.bgSurface)
                            .clickable { openPage(AppPage.CONTAINER_TOOLS) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Icon(
                            imageVector = if (state.connected) Icons.Outlined.Dns else Icons.Outlined.CloudOff,
                            contentDescription = null,
                            tint = if (state.connected) colors.accent else colors.warning,
                            modifier = Modifier.size(19.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    dsStatus.busy -> dsStatus.statusMessage.ifBlank { "Connecting Droidspaces..." }
                                    runtimeState.busy -> runtimeState.statusMessage.ifBlank { "Installing..." }
                                    !state.connected -> if (strings.isId) "Container Droidspaces belum terhubung" else "Droidspaces container offline"
                                    else -> if (strings.isId) "${state.activeAgent.displayName} belum terpasang" else "${state.activeAgent.displayName} not installed"
                                },
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    !state.connected -> dsStatus.error ?: if (strings.isId) "Ketuk Setup untuk deploy & konek sevensinsd" else "Tap Setup to deploy & connect sevensinsd"
                                    else -> if (strings.isId) "Install dari menu Container, Agent & Tools" else "Install from Container, Agents & Tools"
                                },
                                fontFamily = appFont,
                                fontSize = 11.sp,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = if (!state.connected && !dsStatus.busy) {
                                if (strings.isId) "Konek" else "Connect"
                            } else {
                                "Setup"
                            },
                            fontFamily = appFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            color = colors.onAccent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.accent)
                                .clickable {
                                    if (!state.connected && !dsStatus.busy) {
                                        onConnectContainer(dsStatus.selectedContainer.ifBlank { prefs.selectedContainer })
                                    } else {
                                        openPage(AppPage.CONTAINER_TOOLS)
                                    }
                                }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }

                // Main Content: Floating Animated Welcome Screen OR Chat Stream
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (state.messages.isEmpty() && state.connecting && !state.connected) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            ClaudeSparkMark(
                                size = 56.dp,
                                floating = true
                            )
                        }
                    } else if (state.messages.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTapGestures(onTap = {
                                        dismissInputFocus()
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

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AgentKind.entries.forEach { agent ->
                                    val selected = state.activeAgent == agent
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (selected) colors.accent else colors.bgSurface)
                                            .clickable { onSelectAgent(agent) }
                                            .padding(horizontal = 14.dp, vertical = 7.dp)
                                    ) {
                                        Text(
                                            text = agent.displayName,
                                            fontFamily = appFont,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            fontSize = 12.5.sp,
                                            color = if (selected) colors.onAccent else colors.textPrimary
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.bgSurface)
                                    .clickable { showWorkspaceSheet = true }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (state.connected) dsStatus.selectedContainer.ifBlank { prefs.selectedContainer } else "Offline",
                                    fontFamily = appFont,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    color = if (state.connected) colors.accent else colors.warning
                                )
                                Text("·", color = colors.textTertiary, fontSize = 12.sp)
                                Text(
                                    text = formatPath(state.cwd.ifBlank { "/root/workspace" }),
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(Modifier.height(22.dp))

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                WelcomeQuickChip(Icons.Outlined.Key, colors.accent, "Providers") {
                                    openPage(AppPage.PROVIDERS)
                                }
                                WelcomeQuickChip(Icons.Outlined.Dns, colors.accent, "Container") {
                                    openPage(AppPage.CONTAINER_TOOLS)
                                }
                                WelcomeQuickChip(Icons.Outlined.History, colors.accent, strings.historyChip) {
                                    scope.launch {
                                        onRefreshSessions(false)
                                        drawerState.open()
                                    }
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
        }
        }

        AnimatedContent(
            targetState = pageStack.lastOrNull(),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "subpage_nav"
        ) { currentPage ->
            when (currentPage) {
                AppPage.SETTINGS -> SettingsPage(
                    prefs = prefs,
                    dsStatus = dsStatus,
                    runtimeState = runtimeState,
                    connected = state.connected,
                    providersCount = providers.size,
                    memoryCount = memoryState.items.size,
                    autoApprove = state.autoApprove,
                    uploadsBytes = uploadsBytes,
                    hasAllFilesAccess = hasAllFilesAccess,
                    strings = strings,
                    onBack = { popPage() },
                    onOpenContainerManager = { openPage(AppPage.CONTAINER_TOOLS) },
                    onOpenProviders = { openPage(AppPage.PROVIDERS) },
                    onOpenMemory = { openPage(AppPage.MEMORY) },
                    onUpdatePrefs = onUpdateDisplayPrefs,
                    onUpdateDaemonUrlOverride = onUpdateDaemonUrlOverride,
                    onToggleAutoApprove = onToggleAutoApprove,
                    onRequestStorageAccess = onRequestStorageAccess,
                    onClearUploads = onClearUploads,
                    onRestartEngine = onRestartEngine
                )
                AppPage.CONTAINER_TOOLS -> ContainerToolsPage(
                    dsStatus = dsStatus,
                    runtimeState = runtimeState,
                    androidStorageMode = prefs.androidStorageMode,
                    connected = state.connected,
                    strings = strings,
                    onBack = { popPage() },
                    onRefreshDroidspaces = onRefreshDroidspaces,
                    onConnectContainer = onConnectContainer,
                    onStartContainer = onStartContainer,
                    onStopContainer = onStopContainer,
                    onUpdateStorageMode = onUpdateStorageMode,
                    onUnlinkContainer = {
                        pageStack.clear()
                        onUnlinkContainer()
                    },
                    onCheckUpdates = onCheckRuntimeUpdates,
                    onInstallComponent = onInstallRuntimeComponent,
                    onUpdateAll = onUpdateAllRuntime,
                    onInstallCustomApt = onInstallCustomApt
                )
                AppPage.PROVIDERS -> ProvidersPage(
                    providers = providers,
                    agyProfiles = state.profiles,
                    strings = strings,
                    onBack = { popPage() },
                    onSaveProvider = onSaveProvider,
                    onDeleteProvider = onDeleteProvider,
                    onActivateProvider = onActivateProvider,
                    onTestProvider = onTestProvider,
                    onDiscoverModels = onDiscoverProviderModels,
                    onSwitchAgyAccount = onSwitchAccount,
                    onLoginAgyAccount = onLoginAccount,
                    onLogoutAgyAccount = onLogoutAccount,
                    onBackupAgyVault = onBackupAgyVault,
                    onRestoreAgyVault = onRestoreAgyVault
                )
                AppPage.MEMORY -> MemoryPage(
                    memoryState = memoryState,
                    strings = strings,
                    onBack = { popPage() },
                    onToggleEnabled = onToggleMemory,
                    onAddMemory = onAddMemory,
                    onDeleteMemory = onDeleteMemory,
                    onClearAll = onClearMemories
                )
                null -> Unit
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
