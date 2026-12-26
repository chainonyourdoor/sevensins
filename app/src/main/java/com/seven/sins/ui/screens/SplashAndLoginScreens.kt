package com.seven.sins.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.engine.AndroidStorageMode
import com.seven.sins.engine.DroidspacesStatus
import com.seven.sins.engine.OAuthState
import com.seven.sins.ui.components.ClaudeSparkMark
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.m3SegmentedShape

@Composable
fun InAppLoginScreen(
    oauthState: OAuthState,
    targetProfileId: String = "1",
    strings: UiStrings,
    onStartLogin: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSubmitManualCode: (String) -> Unit,
    onCancelLogin: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val clipboard = LocalClipboardManager.current
    var manualCode by remember(oauthState.authUrl, oauthState.profileId) { mutableStateOf("") }

    BackHandler {
        onCancelLogin()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgPrimary)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            ClaudeSparkMark(size = 58.dp, floating = true)

            Spacer(Modifier.height(2.dp))

            Text(
                text = "Antigravity OAuth",
                fontFamily = appFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 24.sp,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )

            Text(
                text = "${strings.profileLabel} #$targetProfileId",
                fontFamily = appFont,
                fontSize = 13.5.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(10.dp))

            if (!oauthState.active) {
                Button(
                    onClick = onStartLogin,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    ),
                    contentPadding = PaddingValues(vertical = 15.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.signInGoogle,
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }

                TextButton(onClick = onCancelLogin) {
                    Text(
                        text = strings.cancel,
                        fontFamily = appFont,
                        fontSize = 13.5.sp,
                        color = colors.textSecondary
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(colors.bgSurface)
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (oauthState.authUrl.isNullOrBlank() || oauthState.verifying) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            strokeWidth = 2.4.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Text(
                        text = oauthState.statusMessage,
                        fontFamily = appFont,
                        fontSize = 14.sp,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )

                    if (!oauthState.authUrl.isNullOrBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onOpenUrl(oauthState.authUrl) },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accent,
                                    contentColor = colors.onAccent
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.OpenInBrowser, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.openBrowserAgain, fontFamily = appFont, fontSize = 13.sp)
                            }
                            Button(
                                onClick = { clipboard.setText(AnnotatedString(oauthState.authUrl)) },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.bgElevated,
                                    contentColor = colors.textPrimary
                                )
                            ) {
                                Icon(Icons.Outlined.ContentCopy, null, tint = colors.textPrimary, modifier = Modifier.size(17.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.bgElevated)
                            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (manualCode.isEmpty()) {
                                Text(
                                    text = strings.pasteCodeHint,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.5.sp,
                                    color = colors.textTertiary
                                )
                            }
                            BasicTextField(
                                value = manualCode,
                                onValueChange = { manualCode = it },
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
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.accentSurface)
                                .clickable {
                                    val clip = clipboard.getText()?.text?.trim().orEmpty()
                                    if (clip.isNotEmpty()) manualCode = clip
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Outlined.ContentPaste,
                                contentDescription = "Paste",
                                tint = colors.onHeroContainer,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    Button(
                        onClick = { if (manualCode.isNotBlank()) onSubmitManualCode(manualCode) },
                        enabled = manualCode.isNotBlank() && !oauthState.verifying,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(strings.submitCode, fontFamily = appFont, fontWeight = FontWeight.SemiBold)
                    }

                    Text(
                        text = strings.cancel,
                        fontFamily = appFont,
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clickable { onCancelLogin() }
                            .padding(vertical = 4.dp)
                    )
                }
            }

            if (!oauthState.error.isNullOrBlank()) {
                Text(
                    text = oauthState.error,
                    fontFamily = appFont,
                    fontSize = 13.sp,
                    color = colors.danger,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun ContainerSetupScreen(
    dsStatus: DroidspacesStatus,
    initialStorageMode: AndroidStorageMode,
    strings: UiStrings,
    onRefresh: () -> Unit,
    onSetupConnect: (containerName: String, storageMode: AndroidStorageMode) -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    var pickedName by remember(dsStatus.containers) {
        mutableStateOf(
            dsStatus.containers.firstOrNull { it.name == dsStatus.selectedContainer }?.name
                ?: dsStatus.containers.firstOrNull { it.running }?.name
                ?: dsStatus.containers.firstOrNull()?.name
                ?: ""
        )
    }
    var storageMode by remember(initialStorageMode) { mutableStateOf(initialStorageMode) }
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
                        "Mode Read-Write mengizinkan agent di dalam container mengubah dan menghapus file di /mnt/android (/storage/emulated/0). Default Read-Only lebih aman jika kamu hanya perlu baca file."
                    else
                        "Read-Write mode lets agents inside the container modify or delete files under /mnt/android (/storage/emulated/0). Read-Only is safer if you only need to inspect files.",
                    fontFamily = appFont,
                    fontSize = 13.5.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    storageMode = AndroidStorageMode.READ_WRITE
                    confirmRwDialog = false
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgPrimary)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ClaudeSparkMark(size = 54.dp, floating = true)

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = if (strings.isId) "Pilih Container Droidspaces" else "Choose Droidspaces Container",
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = if (strings.isId)
                        "Hanya container yang kamu pilih yang akan dipasang sevensinsd. Workspace tetap aman di dalam container."
                    else
                        "Only the container you pick will be configured with sevensinsd. Workspace stays isolated inside the container.",
                    fontFamily = appFont,
                    fontSize = 13.sp,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center
                )
            }

            if (dsStatus.busy) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.heroContainer)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                            text = dsStatus.statusMessage.ifBlank { "Setting up container..." },
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.5.sp,
                            color = colors.onHeroContainer
                        )
                    }
                    LinearProgressIndicator(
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (strings.isId) "Container Terdeteksi" else "Installed Containers",
                    fontFamily = appFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = colors.accent,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(colors.bgSurface)
                        .clickable(enabled = !dsStatus.busy) { onRefresh() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = strings.refresh,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            if (!dsStatus.scanned) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.bgSurface)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = if (strings.isId) "Memindai container Droidspaces..." else "Scanning Droidspaces containers...",
                        fontFamily = appFont,
                        fontSize = 13.sp,
                        color = colors.textSecondary
                    )
                }
            } else if (dsStatus.containers.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.bgSurface)
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.Dns, null, tint = colors.textTertiary, modifier = Modifier.size(26.dp))
                    Text(
                        text = if (strings.isId) "Belum ada container di Droidspaces" else "No Droidspaces containers found",
                        fontFamily = appFont,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        color = colors.textPrimary
                    )
                    Text(
                        text = if (strings.isId)
                            "Buat dulu container Ubuntu 24.04 di aplikasi Droidspaces, lalu ketuk Refresh di atas."
                        else
                            "Create a Linux container (e.g. Ubuntu 24.04) in Droidspaces first, then tap Refresh above.",
                        fontFamily = appFont,
                        fontSize = 12.5.sp,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    dsStatus.containers.forEachIndexed { idx, c ->
                        val selected = pickedName == c.name
                        val shape = m3SegmentedShape(idx, dsStatus.containers.size)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(if (selected) colors.heroContainer else colors.bgSurface)
                                .clickable(enabled = !dsStatus.busy) { pickedName = c.name }
                                .padding(horizontal = 15.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (c.running) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .border(1.8.dp, colors.textTertiary, CircleShape)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = c.name,
                                    fontFamily = appFont,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = if (selected) colors.onHeroContainer else colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${c.os} · ${c.netMode.uppercase()}" + if (c.running) " · Online" else " · Stopped",
                                    fontFamily = appFont,
                                    fontSize = 12.sp,
                                    color = if (selected) colors.onHeroContainer.copy(alpha = 0.78f) else colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = colors.onHeroContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.bgSurface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (strings.isId) "Akses Storage Android (/mnt/android)" else "Android Storage Access (/mnt/android)",
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    color = colors.textPrimary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        AndroidStorageMode.OFF to (if (strings.isId) "Mati" else "Off"),
                        AndroidStorageMode.READ_ONLY to "Read-Only",
                        AndroidStorageMode.READ_WRITE to "Read-Write"
                    ).forEach { (mode, label) ->
                        val active = storageMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) colors.accent else colors.bgElevated)
                                .clickable(enabled = !dsStatus.busy) {
                                    if (mode == AndroidStorageMode.READ_WRITE && storageMode != AndroidStorageMode.READ_WRITE) {
                                        confirmRwDialog = true
                                    } else {
                                        storageMode = mode
                                    }
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = if (active) colors.onAccent else colors.textPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
                Text(
                    text = when (storageMode) {
                        AndroidStorageMode.OFF -> if (strings.isId)
                            "Container terisolasi penuh. Semua file hanya di dalam /root/workspace."
                        else
                            "Fully isolated container. All files stay inside /root/workspace."
                        AndroidStorageMode.READ_ONLY -> if (strings.isId)
                            "Workspace di /root/workspace. File HP bisa dibaca di /mnt/android (dikunci read-only oleh kernel)."
                        else
                            "Workspace in /root/workspace. Android files readable at /mnt/android (kernel-enforced read-only)."
                        AndroidStorageMode.READ_WRITE -> if (strings.isId)
                            "Workspace di /root/workspace. Agent diizinkan baca & tulis ke /mnt/android."
                        else
                            "Workspace in /root/workspace. Agents allowed to read & write /mnt/android."
                    },
                    fontFamily = appFont,
                    fontSize = 11.5.sp,
                    color = colors.textSecondary
                )
            }

            Button(
                onClick = { if (pickedName.isNotBlank()) onSetupConnect(pickedName, storageMode) },
                enabled = pickedName.isNotBlank() && !dsStatus.busy,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent
                ),
                contentPadding = PaddingValues(vertical = 15.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (pickedName.isNotBlank()) {
                        if (strings.isId) "Pasang & Sambungkan $pickedName" else "Setup & Connect $pickedName"
                    } else {
                        if (strings.isId) "Pilih Container Dulu" else "Select a Container"
                    },
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
            }
        }
    }
}
