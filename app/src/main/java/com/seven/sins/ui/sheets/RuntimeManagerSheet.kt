@file:OptIn(ExperimentalMaterial3Api::class)

package com.seven.sins.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.nativecore.ToolPackInfo
import com.seven.sins.runtime.RuntimeInstallState
import com.seven.sins.ui.components.rememberTapOnlyFocusModifier
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.m3SegmentedShape

@Composable
fun RuntimeManagerBottomSheet(
    installState: RuntimeInstallState,
    strings: UiStrings,
    formatBytes: (Long) -> String,
    onDismiss: () -> Unit,
    onInstallCore: () -> Unit,
    onRemoveCore: () -> Unit,
    onInstallBase: (Boolean) -> Unit,
    onRemoveBase: () -> Unit,
    onInstallPackages: (List<String>) -> Unit,
    onUpgradePackages: () -> Unit,
    onCancelTask: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customPkgInput by remember { mutableStateOf("") }
    var confirmAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    confirmAction?.let { (message, action) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            containerColor = colors.bgSurface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = if (strings.isId) "Konfirmasi" else "Confirm",
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = { Text(text = message, fontFamily = appFont, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    action()
                }) {
                    Text(
                        text = if (strings.isId) "Lanjut" else "Continue",
                        color = colors.accent,
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) {
                    Text(text = strings.cancel, color = colors.textSecondary, fontFamily = appFont)
                }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.bgPrimary,
        contentColor = colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.borderDefault) },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (strings.isId) "Runtime & Paket" else "Runtime & Packages",
                fontFamily = appFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 24.sp,
                color = colors.textPrimary
            )

            if (installState.busy) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.heroContainer)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = installState.statusText.ifBlank {
                            if (strings.isId) "Mengunduh…" else "Downloading…"
                        },
                        fontFamily = appFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.5.sp,
                        color = colors.onHeroContainer
                    )
                    LinearProgressIndicator(
                        progress = { installState.progress.coerceIn(0.03f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = colors.accent,
                        trackColor = colors.bgElevated
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.bgSurface)
                                .clickable { onCancelTask() }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.Close, null, tint = colors.textPrimary, modifier = Modifier.size(15.dp))
                            Text(
                                text = strings.cancel,
                                fontFamily = appFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.5.sp,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            } else if (!installState.error.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.bgSurface)
                        .padding(14.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.ErrorOutline, null, tint = colors.danger, modifier = Modifier.size(20.dp))
                    Text(
                        text = installState.error,
                        fontFamily = appFont,
                        fontSize = 12.5.sp,
                        color = colors.danger,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else if (!installState.notice.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.heroContainer)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = colors.onHeroContainer, modifier = Modifier.size(19.dp))
                    Text(
                        text = installState.notice,
                        fontFamily = appFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = colors.onHeroContainer
                    )
                }
            }

            M3SectionLabel(if (strings.isId) "Core Runtime" else "Core Runtime")

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                CoreRuntimeItemCard(
                    title = "Antigravity Core",
                    subtitle = if (strings.isId) "ARM64 glibc + agy.va39 terbaru (wajib untuk Standalone)"
                    else "Latest ARM64 glibc + agy.va39 (required for Standalone)",
                    status = if (installState.coreReady) {
                        val ver = installState.agyVersion.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                        val sz = if (installState.glibcBytes > 0L) " · ${formatBytes(installState.glibcBytes)}" else ""
                        (if (strings.isId) "Terinstall$ver$sz" else "Installed$ver$sz")
                    } else {
                        if (strings.isId) "Belum terinstall" else "Not installed"
                    },
                    ready = installState.coreReady,
                    busy = installState.busy,
                    shape = m3SegmentedShape(0, 2),
                    primaryLabel = if (installState.coreReady) {
                        if (strings.isId) "Update" else "Update"
                    } else {
                        if (strings.isId) "Download" else "Download"
                    },
                    secondaryLabel = if (installState.coreReady) {
                        if (strings.isId) "Hapus" else "Remove"
                    } else null,
                    onPrimary = onInstallCore,
                    onSecondary = {
                        confirmAction = (if (strings.isId) {
                            "Hapus Antigravity Core? Akun dan riwayat chat tetap aman."
                        } else {
                            "Remove Antigravity Core? Accounts and chat history are kept."
                        }) to onRemoveCore
                    }
                )

                CoreRuntimeItemCard(
                    title = "Linux Base (Termux + Python + pkg)",
                    subtitle = if (strings.isId) "Bootstrap Bionic, bash, coreutils, Python, dan launcher pkg"
                    else "Bionic bootstrap, bash, coreutils, Python, and pkg launcher",
                    status = when {
                        installState.envReady -> {
                            val sz = if (installState.usrBytes > 0L) " · ${formatBytes(installState.usrBytes)}" else ""
                            if (strings.isId) "Terinstall · ${installState.installedPackages.size} paket$sz"
                            else "Installed · ${installState.installedPackages.size} packages$sz"
                        }
                        installState.bootstrapReady -> if (strings.isId) "Belum selesai (Python tertunda)" else "Incomplete (Python pending)"
                        else -> if (strings.isId) "Belum terinstall" else "Not installed"
                    },
                    ready = installState.envReady,
                    busy = installState.busy,
                    shape = m3SegmentedShape(1, 2),
                    primaryLabel = when {
                        installState.envReady -> if (strings.isId) "Reinstall" else "Reinstall"
                        installState.bootstrapReady -> if (strings.isId) "Lanjutkan" else "Resume"
                        else -> if (strings.isId) "Download" else "Download"
                    },
                    secondaryLabel = if (installState.envReady || installState.bootstrapReady) {
                        if (strings.isId) "Hapus" else "Remove"
                    } else null,
                    onPrimary = {
                        if (installState.envReady) {
                            confirmAction = (if (strings.isId) {
                                "Reinstall Linux Base? Paket tambahan di dalamnya akan direset."
                            } else {
                                "Reinstall Linux Base? Extra installed packages will be reset."
                            }) to { onInstallBase(true) }
                        } else {
                            onInstallBase(false)
                        }
                    },
                    onSecondary = {
                        confirmAction = (if (strings.isId) {
                            "Hapus Linux Base dan semua paketnya? Workspace tetap aman."
                        } else {
                            "Remove Linux Base and installed packages? Workspace files are kept."
                        }) to onRemoveBase
                    }
                )
            }

            M3SectionLabel(if (strings.isId) "Tool Packs" else "Tool Packs")

            if (!installState.envReady) {
                Text(
                    text = if (strings.isId) "Install Linux Base dulu untuk memasang tool packs."
                    else "Download Linux Base first to install tool packs.",
                    fontFamily = appFont,
                    fontSize = 12.5.sp,
                    color = colors.textSecondary
                )
            }

            val packs = installState.toolPacks
            val allMissing = remember(packs, installState.installedPackages) {
                packs.flatMap { p -> p.packages.filter { it !in installState.installedPackages } }.distinct()
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                packs.forEachIndexed { idx, pack ->
                    val missing = pack.packages.filter { it !in installState.installedPackages }
                    ToolPackCard(
                        pack = pack,
                        missingCount = missing.size,
                        baseReady = installState.envReady,
                        busy = installState.busy,
                        strings = strings,
                        shape = m3SegmentedShape(idx, packs.size),
                        onInstall = { onInstallPackages(missing) }
                    )
                }
            }

            if (installState.envReady && allMissing.isNotEmpty() && !installState.busy) {
                Button(
                    onClick = { onInstallPackages(allMissing) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    ),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Download, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (strings.isId) "Install Semua Tool Packs (${allMissing.size})"
                        else "Install All Tool Packs (${allMissing.size})",
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp
                    )
                }
            }

            M3SectionLabel("Packages (pkg)")

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.bgSurface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (strings.isId) "Install paket Termux bebas (pisahkan dengan spasi) atau upgrade semua paket terinstall."
                    else "Install any Termux package (space separated) or upgrade all installed packages.",
                    fontFamily = appFont,
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.bgElevated)
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                ) {
                    if (customPkgInput.isEmpty()) {
                        Text(
                            text = "clang cmake tmux",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 13.sp,
                            color = colors.textTertiary
                        )
                    }
                    BasicTextField(
                        value = customPkgInput,
                        onValueChange = { customPkgInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 13.sp,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(rememberTapOnlyFocusModifier())
                    )
                }
                if (!installState.busy) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TonalPillButton(
                            icon = Icons.Outlined.Download,
                            label = if (strings.isId) "Install" else "Install",
                            containerColor = if (installState.envReady) colors.accent else colors.bgElevated,
                            contentColor = if (installState.envReady) colors.onAccent else colors.textSecondary,
                            modifier = Modifier.weight(1f)
                        ) {
                            val names = customPkgInput.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                            if (installState.envReady && names.isNotEmpty()) {
                                customPkgInput = ""
                                onInstallPackages(names)
                            }
                        }
                        TonalPillButton(
                            icon = Icons.Outlined.Refresh,
                            label = if (strings.isId) "Upgrade Semua" else "Upgrade All",
                            containerColor = colors.bgElevated,
                            contentColor = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (installState.envReady) onUpgradePackages()
                        }
                    }
                }
            }

            Text(
                text = if (strings.isId) {
                    "Runtime dan paket disimpan di data aplikasi (app_glibc00 & app_u) dan tetap aman saat update APK selama ditandatangani dengan keystore yang sama."
                } else {
                    "Runtime and packages are stored in app data (app_glibc00 & app_u) and persist across APK updates signed with the same keystore."
                },
                fontFamily = appFont,
                fontSize = 11.5.sp,
                color = colors.textTertiary
            )
        }
    }
}

@Composable
private fun CoreRuntimeItemCard(
    title: String,
    subtitle: String,
    status: String,
    ready: Boolean,
    busy: Boolean,
    shape: RoundedCornerShape,
    primaryLabel: String,
    secondaryLabel: String?,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.bgSurface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (ready) Icons.Outlined.CheckCircle else Icons.Outlined.Terminal,
                contentDescription = null,
                tint = if (ready) colors.accent else colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                    color = colors.textPrimary
                )
                Text(
                    text = subtitle,
                    fontFamily = appFont,
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }
        }
        Text(
            text = status,
            fontFamily = appFont,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            color = if (ready) colors.accent else colors.warning
        )
        if (!busy) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TonalPillButton(
                    icon = if (ready) Icons.Outlined.Refresh else Icons.Outlined.Download,
                    label = primaryLabel,
                    containerColor = if (!ready) colors.accent else colors.bgElevated,
                    contentColor = if (!ready) colors.onAccent else colors.textPrimary,
                    modifier = Modifier.weight(1f),
                    onClick = onPrimary
                )
                if (secondaryLabel != null) {
                    TonalPillButton(
                        icon = Icons.Outlined.DeleteOutline,
                        label = secondaryLabel,
                        containerColor = colors.bgElevated,
                        contentColor = colors.danger,
                        modifier = Modifier.weight(1f),
                        onClick = onSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolPackCard(
    pack: ToolPackInfo,
    missingCount: Int,
    baseReady: Boolean,
    busy: Boolean,
    strings: UiStrings,
    shape: RoundedCornerShape,
    onInstall: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val total = pack.packages.size
    val have = total - missingCount
    val done = missingCount == 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.bgSurface)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = pack.title,
                fontFamily = appFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (done) (if (strings.isId) "Terinstall" else "Installed") else "$have/$total",
                fontFamily = appFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = if (done) colors.accent else colors.textSecondary
            )
        }
        Text(
            text = pack.description,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.5.sp,
            color = colors.textSecondary
        )
        if (baseReady && !done && !busy) {
            TonalPillButton(
                icon = Icons.Outlined.Download,
                label = if (strings.isId) "Install ($missingCount)" else "Install ($missingCount)",
                containerColor = colors.bgElevated,
                contentColor = colors.textPrimary,
                modifier = Modifier.fillMaxWidth(),
                onClick = onInstall
            )
        }
    }
}
