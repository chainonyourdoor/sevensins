package com.seven.sins.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.engine.AndroidStorageMode
import com.seven.sins.engine.ContainerRuntimeState
import com.seven.sins.engine.DroidspacesStatus
import com.seven.sins.engine.RuntimeComponentStatus
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.m3SegmentedShape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContainerToolsBottomSheet(
    dsStatus: DroidspacesStatus,
    runtimeState: ContainerRuntimeState,
    androidStorageMode: AndroidStorageMode,
    connected: Boolean,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onRefreshDroidspaces: () -> Unit,
    onConnectContainer: (String) -> Unit,
    onStartContainer: (String) -> Unit,
    onStopContainer: (String) -> Unit,
    onUpdateStorageMode: (AndroidStorageMode) -> Unit,
    onUnlinkContainer: () -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallComponent: (String) -> Unit,
    onUpdateAll: () -> Unit,
    onInstallCustomApt: (List<String>) -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customAptInput by remember { mutableStateOf("") }
    var viewedName by remember(dsStatus.selectedContainer, dsStatus.containers) {
        mutableStateOf(
            dsStatus.selectedContainer.ifBlank {
                dsStatus.containers.firstOrNull()?.name.orEmpty()
            }
        )
    }
    var confirmRwDialog by remember { mutableStateOf(false) }

    if (confirmRwDialog) {
        AlertDialog(
            onDismissRequest = { confirmRwDialog = false },
            containerColor = colors.bgSurface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = if (strings.isId) "Izinkan Akses Tulis Storage HP?" else "Allow Write Access to Android Storage?",
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = if (strings.isId)
                        "Mode Read-Write mengizinkan agent mengubah/menghapus file di /mnt/android (/storage/emulated/0). Container akan restart singkat untuk menerapkan mount baru."
                    else
                        "Read-Write mode allows agents to modify or delete files in /mnt/android (/storage/emulated/0). The container will restart briefly to apply the new mount.",
                    fontFamily = appFont,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRwDialog = false
                    onUpdateStorageMode(AndroidStorageMode.READ_WRITE)
                }) {
                    Text(
                        text = if (strings.isId) "Izinkan RW" else "Allow RW",
                        color = colors.warning,
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRwDialog = false }) {
                    Text(strings.cancel, color = colors.textSecondary, fontFamily = appFont)
                }
            }
        )
    }

    val agents = remember(runtimeState.components) {
        runtimeState.components.filter { it.kind == "agent" }
    }
    val tools = remember(runtimeState.components) {
        runtimeState.components.filter { it.kind != "agent" }
    }
    val updatableCount = remember(runtimeState.components) {
        runtimeState.components.count { it.installed && it.updateAvailable }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.bgSecondary,
        contentColor = colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = colors.borderDefault, width = 36.dp, height = 4.dp)
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (strings.isId) "Container, Agent & Tools" else "Container, Agents & Tools",
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Droidspaces Linux + upstream version tracker",
                        fontFamily = appFont,
                        fontSize = 12.5.sp,
                        color = colors.textSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.bgSurface)
                        .clickable { onRefreshDroidspaces() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = strings.refresh,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (dsStatus.busy || runtimeState.busy) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.heroContainer)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = colors.onHeroContainer,
                            strokeWidth = 2.2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (dsStatus.busy) dsStatus.statusMessage.ifBlank { "Working..." }
                            else runtimeState.statusMessage.ifBlank { "Installing..." },
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = colors.onHeroContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    LinearProgressIndicator(
                        progress = {
                            if (runtimeState.busy && runtimeState.progress > 0f) {
                                runtimeState.progress.coerceIn(0.05f, 1f)
                            } else 0.35f
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = colors.accent,
                        trackColor = colors.bgSurface
                    )
                }
            }

            if (!dsStatus.error.isNullOrBlank()) {
                Text(
                    text = dsStatus.error,
                    fontFamily = appFont,
                    fontSize = 12.5.sp,
                    color = colors.danger,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.danger.copy(alpha = 0.12f))
                        .padding(12.dp)
                )
            }

            M3SectionLabel("Droidspaces Container")

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.bgSurface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val isViewingActive = viewedName.isNotBlank() && viewedName == dsStatus.selectedContainer
                val viewedContainer = dsStatus.containers.find { it.name == viewedName }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (connected && isViewingActive) colors.accentSurface else colors.bgElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Dns,
                            null,
                            tint = if (connected && isViewingActive) colors.accent else colors.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = viewedContainer?.name ?: viewedName.ifBlank { "None" },
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.5.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = when {
                                    connected && isViewingActive -> "DAEMON LIVE"
                                    viewedContainer?.running == true -> "RUNNING"
                                    else -> "STOPPED"
                                },
                                fontFamily = appFont,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = if (connected && isViewingActive) colors.onAccent else colors.textSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (connected && isViewingActive) colors.accent else colors.bgElevated)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        val meta = buildString {
                            if (isViewingActive && runtimeState.osPretty.isNotBlank()) append(runtimeState.osPretty)
                            else if (viewedContainer != null) append(viewedContainer.os)
                            if (isViewingActive && runtimeState.daemonVersion.isNotBlank()) append(" · sevensinsd v${runtimeState.daemonVersion}")
                            val sm = viewedContainer?.storageMode ?: androidStorageMode
                            when (sm) {
                                AndroidStorageMode.READ_ONLY -> append(" · Android RO")
                                AndroidStorageMode.READ_WRITE -> append(" · Android RW")
                                AndroidStorageMode.OFF -> append(" · Isolated")
                            }
                        }
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                fontFamily = appFont,
                                fontSize = 12.sp,
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (dsStatus.containers.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        dsStatus.containers.forEach { c ->
                            val selected = c.name == viewedName
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) colors.accent else colors.bgElevated)
                                    .clickable(enabled = !dsStatus.busy) { viewedName = c.name }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = c.name,
                                    fontFamily = appFont,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.5.sp,
                                    color = if (selected) colors.onAccent else colors.textPrimary
                                )
                                val isLightAccent = selected && colors.accent.luminance() > 0.45f
                                if (c.running) {
                                    val dotColor = if (isLightAccent) Color(0xFF16A34A) else Color(0xFF22C55E)
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                } else {
                                    val ringColor = if (selected) colors.onAccent.copy(alpha = 0.5f) else colors.textTertiary
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .border(1.5.dp, ringColor, CircleShape)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val targetName = viewedName
                    val primaryLabel = when {
                        !isViewingActive && targetName.isNotBlank() ->
                            if (strings.isId) "Pakai $targetName" else "Switch to $targetName"
                        connected -> "Sync Daemon"
                        else -> "Deploy & Connect"
                    }
                    TonalPillButton(
                        icon = Icons.Outlined.CloudDownload,
                        label = primaryLabel,
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (!dsStatus.busy && targetName.isNotBlank()) onConnectContainer(targetName)
                    }
                    if (viewedContainer?.running == true) {
                        TonalPillButton(
                            icon = Icons.Outlined.Stop,
                            label = "Stop",
                            containerColor = colors.bgElevated,
                            contentColor = colors.textPrimary
                        ) {
                            if (!dsStatus.busy && targetName.isNotBlank()) onStopContainer(targetName)
                        }
                    } else if (targetName.isNotBlank()) {
                        TonalPillButton(
                            icon = Icons.Outlined.PlayArrow,
                            label = "Start",
                            containerColor = colors.bgElevated,
                            contentColor = colors.textPrimary
                        ) {
                            if (!dsStatus.busy) onStartContainer(targetName)
                        }
                    }
                }

                if (dsStatus.selectedContainer.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.bgElevated)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (strings.isId) "Akses Storage HP (/mnt/android)" else "Android Storage (/mnt/android)",
                                fontFamily = appFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.5.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (strings.isId) "Ganti / Lepas" else "Unlink",
                                fontFamily = appFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.5.sp,
                                color = colors.textSecondary,
                                modifier = Modifier
                                    .clickable(enabled = !dsStatus.busy) {
                                        onDismiss()
                                        onUnlinkContainer()
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                AndroidStorageMode.OFF to (if (strings.isId) "Mati" else "Off"),
                                AndroidStorageMode.READ_ONLY to "Read-Only",
                                AndroidStorageMode.READ_WRITE to "Read-Write"
                            ).forEach { (mode, label) ->
                                val active = androidStorageMode == mode
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (active) colors.accent else colors.bgSurface)
                                        .clickable(enabled = !dsStatus.busy && !active) {
                                            if (mode == AndroidStorageMode.READ_WRITE) {
                                                confirmRwDialog = true
                                            } else {
                                                onUpdateStorageMode(mode)
                                            }
                                        }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontFamily = appFont,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.5.sp,
                                        color = if (active) colors.onAccent else colors.textPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (connected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TonalPillButton(
                        icon = Icons.Outlined.Refresh,
                        label = if (runtimeState.checkingUpdates) {
                            if (strings.isId) "Mengecek..." else "Checking..."
                        } else {
                            if (strings.isId) "Cek Update Upstream" else "Check Upstream Updates"
                        },
                        containerColor = colors.bgSurface,
                        contentColor = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (!runtimeState.checkingUpdates && !runtimeState.busy) onCheckUpdates()
                    }
                    if (updatableCount > 0) {
                        TonalPillButton(
                            icon = Icons.Outlined.SystemUpdateAlt,
                            label = "Update ($updatableCount)",
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        ) {
                            if (!runtimeState.busy) onUpdateAll()
                        }
                    }
                }

                M3SectionLabel("AI Agents (ACP)")
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    agents.forEachIndexed { idx, comp ->
                        ComponentVersionRow(
                            comp = comp,
                            shape = m3SegmentedShape(idx, agents.size),
                            busy = runtimeState.busy,
                            isAgent = true,
                            strings = strings,
                            onAction = { onInstallComponent(comp.id) }
                        )
                    }
                }

                M3SectionLabel("Dev Tools & Packages")
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    tools.forEachIndexed { idx, comp ->
                        ComponentVersionRow(
                            comp = comp,
                            shape = m3SegmentedShape(idx, tools.size),
                            busy = runtimeState.busy,
                            isAgent = false,
                            strings = strings,
                            onAction = { onInstallComponent(comp.id) }
                        )
                    }
                }

                M3SectionLabel(if (strings.isId) "Paket Ubuntu Tambahan (apt)" else "Extra Ubuntu Packages (apt)")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.bgSurface)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.bgElevated)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.Terminal, null, tint = colors.textTertiary, modifier = Modifier.size(17.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (customAptInput.isEmpty()) {
                                Text(
                                    text = "clang cmake htop sqlite3",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.5.sp,
                                    color = colors.textTertiary
                                )
                            }
                            BasicTextField(
                                value = customAptInput,
                                onValueChange = { customAptInput = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 13.sp,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    TonalPillButton(
                        icon = Icons.Outlined.Download,
                        label = "Install via apt",
                        containerColor = if (customAptInput.isNotBlank() && !runtimeState.busy) colors.accent else colors.bgElevated,
                        contentColor = if (customAptInput.isNotBlank() && !runtimeState.busy) colors.onAccent else colors.textSecondary,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val pkgs = customAptInput.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                        if (pkgs.isNotEmpty() && !runtimeState.busy) {
                            customAptInput = ""
                            onInstallCustomApt(pkgs)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComponentVersionRow(
    comp: RuntimeComponentStatus,
    shape: RoundedCornerShape,
    busy: Boolean,
    isAgent: Boolean,
    strings: UiStrings,
    onAction: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.bgSurface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (comp.installed) colors.accentSurface else colors.bgElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isAgent) Icons.Outlined.SmartToy else Icons.Outlined.Build,
                contentDescription = null,
                tint = if (comp.installed) colors.accent else colors.textTertiary,
                modifier = Modifier.size(18.dp)
            )
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = comp.name,
                    fontFamily = appFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.5.sp,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (comp.installed && !comp.updateAvailable && !comp.latestVersion.isNullOrBlank()) {
                    Icon(
                        Icons.Outlined.CheckCircle,
                        contentDescription = "Latest",
                        tint = colors.success,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Text(
                text = comp.description,
                fontFamily = appFont,
                fontSize = 11.5.sp,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val versionLine = when {
                !comp.installed && !comp.latestVersion.isNullOrBlank() ->
                    "Not installed · latest ${comp.latestVersion}"
                !comp.installed ->
                    if (strings.isId) "Belum terpasang" else "Not installed"
                comp.updateAvailable && !comp.latestVersion.isNullOrBlank() ->
                    "${comp.installedVersion ?: "installed"} → ${comp.latestVersion}"
                !comp.latestVersion.isNullOrBlank() ->
                    "${comp.installedVersion ?: "installed"} · Latest"
                else ->
                    comp.installedVersion ?: "installed"
            }
            Text(
                text = versionLine,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = when {
                    comp.updateAvailable -> colors.warning
                    comp.installed -> colors.accent
                    else -> colors.textTertiary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        val btnLabel = when {
            !comp.installed -> "Install"
            comp.updateAvailable -> "Update"
            else -> if (strings.isId) "Ulang" else "Reinstall"
        }
        val primaryBtn = !comp.installed || comp.updateAvailable
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (primaryBtn) colors.accent else colors.bgElevated)
                .clickable(enabled = !busy) { onAction() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (comp.installed && !comp.updateAvailable) {
                    Icon(Icons.Rounded.Check, null, tint = colors.textSecondary, modifier = Modifier.size(13.dp))
                }
                Text(
                    text = btnLabel,
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = if (primaryBtn) colors.onAccent else colors.textSecondary
                )
            }
        }
    }
}
