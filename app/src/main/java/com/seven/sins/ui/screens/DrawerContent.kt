package com.seven.sins.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.engine.AgentKind
import com.seven.sins.engine.CustomProvider
import com.seven.sins.engine.EngineUiState
import com.seven.sins.engine.SessionSummary
import com.seven.sins.ui.components.ClaudeSparkMark
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.m3SegmentedShape
import java.util.Calendar
import java.util.Locale

@Composable
fun ClaudeDrawerContent(
    state: EngineUiState,
    containerName: String,
    providersCount: Int,
    providers: List<CustomProvider>,
    updatableCount: Int,
    isDrawerOpen: Boolean,
    memoryCount: Int,
    strings: UiStrings,
    formatPath: (String) -> String,
    onSelectAgent: (AgentKind) -> Unit,
    onClearSearchFocus: () -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (SessionSummary) -> Unit,
    onDeleteSession: (SessionSummary) -> Unit,
    onRefreshSessions: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenQuota: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenContainerTools: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val activeProvider = providers.firstOrNull { it.active && it.enabled }
        ?: providers.firstOrNull { it.enabled }
    val activeProviderModel = activeProvider?.let { p ->
        p.defaultModel.trim().ifBlank { p.models.firstOrNull()?.trim().orEmpty() }
    }.orEmpty()
    val footerSubtitle = when {
        state.activeAgent == AgentKind.AGY -> state.activeEmail
            ?: if (state.connected) "Droidspaces Linux" else "Disconnected"
        activeProvider != null -> buildString {
            append(activeProvider.name.ifBlank { activeProvider.id })
            if (activeProviderModel.isNotEmpty()) {
                append(" · ")
                append(activeProviderModel)
            }
        }
        state.connected -> if (strings.isId) "Belum ada provider" else "No provider"
        else -> "Disconnected"
    }
    var queryField by remember { mutableStateOf(TextFieldValue("")) }
    val query = queryField.text
    var isSearchEditing by remember { mutableStateOf(false) }
    var searchHadFocus by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    var pendingDelete by remember { mutableStateOf<SessionSummary?>(null) }

    LaunchedEffect(isDrawerOpen) {
        if (!isDrawerOpen) {
            isSearchEditing = false
            searchHadFocus = false
            keyboardController?.hide()
        }
    }

    LaunchedEffect(isSearchEditing) {
        if (isSearchEditing) {
            withFrameNanos { }
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    val spinDeg: Float = if (state.sessionsLoading) {
        val transition = rememberInfiniteTransition(label = "drawer_refresh_spin")
        val a by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "drawer_spin_deg"
        )
        a
    } else 0f

    val filtered = remember(state.sessions, query) {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) state.sessions
        else state.sessions.filter { it.title.lowercase(Locale.US).contains(q) }
    }
    val grouped = remember(filtered, strings) { groupSessionsByDate(filtered, strings) }

    if (pendingDelete != null) {
        val target = pendingDelete!!
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = colors.bgSurface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = strings.delete,
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp
                )
            },
            text = {
                Text(
                    text = "${strings.deleteChatConfirm}\n\n\"${target.title}\"",
                    fontFamily = appFont,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDeleteSession(target)
                }) {
                    Text(strings.delete, fontFamily = appFont, color = colors.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(strings.cancel, fontFamily = appFont, color = colors.textSecondary)
                }
            }
        )
    }

    ModalDrawerSheet(
        drawerContainerColor = colors.bgPrimary,
        drawerContentColor = colors.textPrimary,
        modifier = Modifier
            .fillMaxHeight()
            .width(308.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Header: Official Antigravity logo + animated Refresh button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ClaudeSparkMark(size = 22.dp, color = colors.textPrimary, animated = false)
                    Text(
                        text = "sevensins",
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 19.sp,
                        color = colors.textPrimary
                    )
                    Text(
                        text = if (state.connected) "LIVE" else "OFFLINE",
                        fontFamily = appFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = if (state.connected) colors.onAccent else colors.warning,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (state.connected) colors.accent else colors.warning.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(colors.bgSurface)
                        .clickable(enabled = !state.sessionsLoading) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRefreshSessions()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = strings.refresh,
                        tint = colors.textPrimary,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(spinDeg)
                    )
                }
            }

            // M3 Expressive tonal pill New Chat button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.accent)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNewChat()
                    }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.Rounded.Add,
                    null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = strings.newChat,
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = colors.onAccent
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AgentKind.entries.forEach { agent ->
                    val selected = state.activeAgent == agent
                    val installed = agent in state.installedAgents
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) colors.heroContainer else colors.bgSurface)
                            .clickable { onSelectAgent(agent) }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = agent.displayName,
                            fontFamily = appFont,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 11.5.sp,
                            color = if (selected) colors.onHeroContainer
                            else if (installed) colors.textPrimary else colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Borderless M3 tonal Search pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.bgSurface)
                    .clickable(enabled = isDrawerOpen && !isSearchEditing) {
                        queryField = TextFieldValue(
                            text = query,
                            selection = TextRange(query.length)
                        )
                        searchHadFocus = false
                        isSearchEditing = true
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Outlined.Search,
                    null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp)
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (isDrawerOpen && isSearchEditing) {
                        if (query.isEmpty()) {
                            Text(
                                text = strings.searchChats,
                                fontFamily = appFont,
                                fontSize = 13.5.sp,
                                color = colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = queryField,
                            onValueChange = { queryField = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontFamily = appFont,
                                fontSize = 13.5.sp,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.textPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    onClearSearchFocus()
                                    isSearchEditing = false
                                    searchHadFocus = false
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester)
                                .onFocusChanged { focusState ->
                                    if (focusState.isFocused) {
                                        searchHadFocus = true
                                    } else if (searchHadFocus) {
                                        isSearchEditing = false
                                        searchHadFocus = false
                                    }
                                }
                        )
                    } else {
                        Text(
                            text = query.ifEmpty { strings.searchChats },
                            fontFamily = appFont,
                            fontSize = 13.5.sp,
                            color = if (query.isEmpty()) colors.textTertiary else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Rounded.Close,
                        null,
                        tint = colors.textTertiary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable {
                                onClearSearchFocus()
                                queryField = TextFieldValue("")
                                isSearchEditing = false
                                searchHadFocus = false
                            }
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Grouped recents list
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
            ) {
                if (filtered.isEmpty() && !state.sessionsLoading) {
                    item {
                        Text(
                            text = strings.noChats,
                            fontFamily = appFont,
                            fontSize = 13.sp,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 20.dp)
                        )
                    }
                }
                grouped.forEach { (sectionLabel, itemsInGroup) ->
                    item(key = "hdr-$sectionLabel") {
                        Text(
                            text = sectionLabel,
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.5.sp,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 4.dp)
                        )
                    }
                    items(itemsInGroup, key = { it.sessionId }) { session ->
                        val active = session.sessionId == state.sessionId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) colors.bgElevated else Color.Transparent)
                                .clickable { onSelectSession(session) }
                                .padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = session.title,
                                fontFamily = appFont,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                fontSize = 14.sp,
                                color = if (active) colors.textPrimary else colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { pendingDelete = session },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    strings.delete,
                                    tint = colors.textTertiary.copy(alpha = 0.7f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    DrawerFooterRow(
                        icon = Icons.Outlined.FolderOpen,
                        label = strings.workspace,
                        trailing = formatPath(state.cwd),
                        monoTrailing = true,
                        shape = m3SegmentedShape(0, 5),
                        onClick = onOpenWorkspace
                    )
                    DrawerFooterRow(
                        icon = Icons.Outlined.Psychology,
                        label = "Memory",
                        trailing = if (memoryCount > 0) "$memoryCount" else null,
                        shape = m3SegmentedShape(1, 5),
                        onClick = onOpenMemory
                    )
                    DrawerFooterRow(
                        icon = Icons.Outlined.Key,
                        label = "Providers",
                        trailing = if (providersCount > 0) "$providersCount" else null,
                        shape = m3SegmentedShape(2, 5),
                        onClick = onOpenProviders
                    )
                    DrawerFooterRow(
                        icon = Icons.Outlined.Dns,
                        label = "Container & Tools",
                        trailing = if (updatableCount > 0) "$updatableCount upd" else containerName,
                        shape = m3SegmentedShape(3, 5),
                        onClick = onOpenContainerTools
                    )
                    DrawerFooterRow(
                        icon = Icons.Outlined.Settings,
                        label = strings.settings,
                        trailing = null,
                        shape = m3SegmentedShape(4, 5),
                        onClick = onOpenSettings
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.heroContainer)
                        .clickable { onOpenQuota() }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(colors.accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.DonutLarge,
                            null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${state.activeAgent.displayName} · $containerName",
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.5.sp,
                            color = colors.onHeroContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = footerSubtitle,
                            fontFamily = appFont,
                            fontSize = 11.5.sp,
                            color = colors.onHeroContainer.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        null,
                        tint = colors.onHeroContainer.copy(alpha = 0.78f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerFooterRow(
    icon: ImageVector,
    label: String,
    trailing: String?,
    monoTrailing: Boolean = false,
    shape: RoundedCornerShape = RoundedCornerShape(14.dp),
    onClick: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.bgSurface)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, label, tint = colors.textSecondary, modifier = Modifier.size(19.dp))
        Text(
            text = label,
            fontFamily = appFont,
            fontSize = 13.5.sp,
            color = colors.textPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = if (trailing.isNullOrBlank()) Modifier.weight(1f) else Modifier
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                fontFamily = if (monoTrailing) JetBrainsMonoFamily else appFont,
                fontSize = 11.5.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun groupSessionsByDate(
    sessions: List<SessionSummary>,
    strings: UiStrings
): List<Pair<String, List<SessionSummary>>> {
    if (sessions.isEmpty()) return emptyList()
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStart = cal.timeInMillis
    val yesterdayStart = todayStart - 86_400_000L
    val weekStart = todayStart - 7L * 86_400_000L

    val buckets = linkedMapOf(
        strings.today to mutableListOf<SessionSummary>(),
        strings.yesterday to mutableListOf<SessionSummary>(),
        strings.prev7Days to mutableListOf<SessionSummary>(),
        strings.older to mutableListOf<SessionSummary>()
    )
    for (s in sessions) {
        val key = when {
            s.updatedAt >= todayStart || s.updatedAt == 0L -> strings.today
            s.updatedAt >= yesterdayStart -> strings.yesterday
            s.updatedAt >= weekStart -> strings.prev7Days
            else -> strings.older
        }
        buckets[key]?.add(s)
    }
    return buckets.entries.filter { it.value.isNotEmpty() }.map { it.key to it.value }
}
