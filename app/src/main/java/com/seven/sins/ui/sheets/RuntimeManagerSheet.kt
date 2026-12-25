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
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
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
    connected: Boolean,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onRefreshDroidspaces: () -> Unit,
    onSelectContainer: (String) -> Unit,
    onConnectContainer: (String) -> Unit,
    onStartContainer: (String) -> Unit,
    onStopContainer: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallComponent: (String) -> Unit,
    onUpdateAll: () -> Unit,
    onInstallCustomApt: (List<String>) -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customAptInput by remember { mutableStateOf("") }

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
                val activeContainer = dsStatus.containers.find { it.name == dsStatus.selectedContainer }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (connected) colors.accentSurface else colors.bgElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Dns,
                            null,
                            tint = if (connected) colors.accent else colors.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = activeContainer?.name ?: dsStatus.selectedContainer.ifBlank { "None" },
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.5.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = when {
                                    connected -> "DAEMON LIVE"
                                    activeContainer?.running == true -> "RUNNING"
                                    else -> "STOPPED"
                                },
                                fontFamily = appFont,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = if (connected) colors.onAccent else colors.textSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (connected) colors.accent else colors.bgElevated)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        val meta = buildString {
                            if (runtimeState.osPretty.isNotBlank()) append(runtimeState.osPretty)
                            else if (activeContainer != null) append(activeContainer.os)
                            if (runtimeState.daemonVersion.isNotBlank()) append(" · sevensinsd v${runtimeState.daemonVersion}")
                            if (runtimeState.storageMounted || activeContainer?.androidStorage == true) append(" · /sdcard")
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
                            val selected = c.name == dsStatus.selectedContainer
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) colors.accent else colors.bgElevated)
                                    .clickable(enabled = !dsStatus.busy) { onSelectContainer(c.name) }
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
                    val targetName = dsStatus.selectedContainer.ifBlank { "7sins" }
                    TonalPillButton(
                        icon = Icons.Outlined.CloudDownload,
                        label = if (connected) "Sync Daemon" else "Deploy & Connect",
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (!dsStatus.busy) onConnectContainer(targetName)
                    }
                    if (activeContainer?.running == true) {
                        TonalPillButton(
                            icon = Icons.Outlined.Stop,
                            label = "Stop",
                            containerColor = colors.bgElevated,
                            contentColor = colors.textPrimary
                        ) {
                            if (!dsStatus.busy) onStopContainer(targetName)
                        }
                    } else {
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
