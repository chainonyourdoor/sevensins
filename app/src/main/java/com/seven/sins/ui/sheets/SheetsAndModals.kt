package com.seven.sins.ui.sheets

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.seven.sins.engine.AppLang
import com.seven.sins.engine.AttachmentKind
import com.seven.sins.engine.ColorPalette
import com.seven.sins.engine.ConfigOptionGroup
import com.seven.sins.engine.ContainerRuntimeState
import com.seven.sins.engine.ContextUsage
import com.seven.sins.engine.DirEntry
import com.seven.sins.engine.DroidspacesStatus
import com.seven.sins.engine.FilePreviewData
import com.seven.sins.engine.FontChoice
import com.seven.sins.engine.MemoryState
import com.seven.sins.engine.QuotaRow
import com.seven.sins.engine.QuotaState
import com.seven.sins.engine.ThemeMode
import com.seven.sins.engine.UserPrefs
import com.seven.sins.media.AttachmentManager
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.M3ExpressiveSwitch
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.m3SegmentedShape
import java.io.File
import java.text.SimpleDateFormat
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.Locale

@Composable
internal fun M3SectionLabel(text: String) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Text(
        text = text,
        fontFamily = appFont,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        color = colors.accent,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp)
    )
}

@Composable
internal fun TonalPillButton(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val appFont = LocalAppFontFamily.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = contentColor, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            fontFamily = appFont,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Material 3 Expressive 3-item Attach Sheet (Camera, Photos & Videos, Files & PDFs)
 * using borderless tonal cards and clean monochrome outlined icons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachBottomSheet(
    strings: UiStrings,
    onDismiss: () -> Unit,
    onCamera: () -> Unit,
    onPhotoVideo: () -> Unit,
    onFiles: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.bgPrimary,
        contentColor = colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.borderDefault) },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AttachCircleAction(
                    icon = Icons.Outlined.PhotoCamera,
                    label = strings.attachCamera,
                    modifier = Modifier.weight(1f)
                ) {
                    onDismiss(); onCamera()
                }
                AttachCircleAction(
                    icon = Icons.Outlined.Image,
                    label = strings.attachPhotoVideo,
                    modifier = Modifier.weight(1f)
                ) {
                    onDismiss(); onPhotoVideo()
                }
                AttachCircleAction(
                    icon = Icons.Outlined.Description,
                    label = strings.attachFile,
                    modifier = Modifier.weight(1f)
                ) {
                    onDismiss(); onFiles()
                }
            }
            Text(
                text = if (strings.isId) "Foto dikirim inline · Video & dokumen dibaca langsung dari penyimpanan"
                else "Photos sent inline · Videos & files read directly from storage",
                fontFamily = appFont,
                fontSize = 11.5.sp,
                color = colors.textTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun AttachCircleAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(colors.bgSurface)
            .clickable { onClick() }
            .padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(colors.userBubbleBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, label, tint = colors.userBubbleText, modifier = Modifier.size(22.dp))
        }
        Text(
            text = label,
            fontFamily = appFont,
            fontWeight = FontWeight.Medium,
            fontSize = 12.5.sp,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelConfigBottomSheet(
    configOptions: List<ConfigOptionGroup>,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onSelect: (configId: String, value: String) -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = strings.modelAndEffort,
                fontFamily = appFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                color = colors.textPrimary
            )

            configOptions.forEach { group ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val heading = when (group.id) {
                        "model" -> strings.model
                        "thought_level" -> strings.effort
                        "mode" -> strings.execMode
                        else -> group.name
                    }
                    M3SectionLabel(heading)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        group.options.forEachIndexed { idx, opt ->
                            val selected = opt.value == group.currentValue
                            val shape = m3SegmentedShape(idx, group.options.size)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(if (selected) colors.heroContainer else colors.bgSurface)
                                    .clickable { onSelect(group.id, opt.value) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = opt.name,
                                        fontFamily = appFont,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        fontSize = 14.5.sp,
                                        color = if (selected) colors.onHeroContainer else colors.textPrimary
                                    )
                                    if (opt.description.isNotBlank()) {
                                        Text(
                                            text = opt.description,
                                            fontFamily = appFont,
                                            fontSize = 12.sp,
                                            color = if (selected) {
                                                colors.onHeroContainer.copy(alpha = 0.78f)
                                            } else {
                                                colors.textSecondary
                                            }
                                        )
                                    }
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        null,
                                        tint = colors.onHeroContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Borderless Material 3 Expressive Usage & Quota sheet with segmented groups
 * and calm pastel progress bars.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuotaBottomSheet(
    quota: QuotaState,
    contextUsage: ContextUsage?,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val spinAngle: Float = if (quota.loading) {
        val transition = rememberInfiniteTransition(label = "quota_spin")
        val a by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "quota_spin_deg"
        )
        a
    } else 0f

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.quota,
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 22.sp,
                        color = colors.textPrimary
                    )
                    val subtitle = buildString {
                        if (!quota.email.isNullOrBlank()) append(quota.email)
                        if (!quota.tier.isNullOrBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(quota.tier)
                        }
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            fontFamily = appFont,
                            fontSize = 12.5.sp,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.bgSurface)
                        .clickable(enabled = !quota.loading) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRefresh()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = strings.refresh,
                        tint = colors.textPrimary,
                        modifier = Modifier
                            .size(19.dp)
                            .rotate(spinAngle)
                    )
                }
            }

            AnimatedVisibility(visible = quota.loading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = colors.accent,
                    trackColor = colors.bgHover
                )
            }

            if (contextUsage != null && contextUsage.size > 0) {
                val frac = (contextUsage.used.toFloat() / contextUsage.size.toFloat()).coerceIn(0f, 1f)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(colors.bgSurface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (strings.isId) "Context Sesi Ini" else "Session Context",
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "${contextUsage.used / 1000}k / ${contextUsage.size / 1000}k",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            color = colors.textSecondary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = if (frac > 0.8f) colors.danger else colors.accent,
                        trackColor = colors.bgHover
                    )
                }
            }

            if (quota.loading && quota.rows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = colors.accent, strokeWidth = 2.2.dp)
                }
            } else if (!quota.error.isNullOrBlank() && quota.rows.isEmpty()) {
                Text(
                    text = quota.error,
                    fontFamily = appFont,
                    fontSize = 13.5.sp,
                    color = colors.danger
                )
            } else {
                val grouped = remember(quota.rows) { quota.rows.groupBy { it.group } }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    grouped.forEach { (groupName, items) ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            M3SectionLabel(groupName)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                items.forEachIndexed { idx, row ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(m3SegmentedShape(idx, items.size))
                                            .background(colors.bgSurface)
                                            .padding(horizontal = 16.dp, vertical = 13.dp)
                                    ) {
                                        SymmetricalQuotaRow(row = row, isId = strings.isId)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (quota.updatedAt > 0L) {
                val timeStr = remember(quota.updatedAt) {
                    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(quota.updatedAt))
                }
                Text(
                    text = if (strings.isId) "Diperbarui pukul $timeStr" else "Updated at $timeStr",
                    fontFamily = appFont,
                    fontSize = 11.5.sp,
                    color = colors.textTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SymmetricalQuotaRow(row: QuotaRow, isId: Boolean) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val pct = row.percent ?: 0
    val barColor = when {
        row.disabled -> colors.textTertiary.copy(alpha = 0.4f)
        pct <= 20 -> colors.danger
        pct <= 45 -> colors.warning
        else -> colors.accent
    }
    val resetText = remember(row.resetAt, isId) { formatResetCountdown(row.resetAt, isId) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = row.label.replace(" Remaining", "", ignoreCase = true),
                fontFamily = appFont,
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!resetText.isNullOrBlank()) {
                    Text(
                        text = resetText,
                        fontFamily = appFont,
                        fontSize = 11.5.sp,
                        color = colors.textTertiary
                    )
                }
                Text(
                    text = row.remaining,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = if (row.disabled) colors.textTertiary else colors.accent
                )
            }
        }
        LinearProgressIndicator(
            progress = { if (row.disabled) 0f else (pct / 100f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(999.dp)),
            color = barColor,
            trackColor = colors.bgHover
        )
    }
}

private fun formatResetCountdown(iso: String?, isId: Boolean): String? {
    if (iso.isNullOrBlank()) return null
    return runCatching {
        val target = Instant.parse(iso)
        val now = Instant.now()
        val dur = Duration.between(now, target)
        if (dur.isNegative || dur.isZero) return@runCatching if (isId) "Segera reset" else "Resetting"
        val days = dur.toDays()
        val hours = dur.toHours() % 24
        val mins = dur.toMinutes() % 60
        when {
            days > 0 -> if (isId) "Reset ${days}h ${hours}j" else "Resets ${days}d ${hours}h"
            hours > 0 -> if (isId) "Reset ${hours}j ${mins}m" else "Resets ${hours}h ${mins}m"
            else -> if (isId) "Reset ${mins}m" else "Resets ${mins}m"
        }
    }.getOrNull() ?: iso.take(16).replace('T', ' ')
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceBottomSheet(
    initialPath: String,
    hasAllFilesAccess: Boolean,
    loadDir: suspend (String) -> Triple<List<DirEntry>, String?, List<DirEntry>>,
    formatPath: (String) -> String,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onSelectPath: (String) -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var currentPath by remember(initialPath) { mutableStateOf(initialPath) }
    var dirs by remember { mutableStateOf<List<DirEntry>>(emptyList()) }
    var parent by remember { mutableStateOf<String?>(null) }
    var presets by remember { mutableStateOf<List<DirEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(currentPath, hasAllFilesAccess) {
        loading = true
        val (d, p, pr) = loadDir(currentPath)
        dirs = d.filter { it.isDir }
        parent = p
        if (pr.isNotEmpty()) presets = pr
        loading = false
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = strings.workspace,
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    color = colors.textPrimary
                )
                Button(
                    onClick = { onSelectPath(currentPath); onDismiss() },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(strings.useThisFolder, fontFamily = appFont, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (!hasAllFilesAccess) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.heroContainer)
                        .clickable { onRequestStorageAccess() }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.SdStorage, null, tint = colors.onHeroContainer, modifier = Modifier.size(20.dp))
                    Text(
                        text = if (strings.isId) "Aktifkan Akses Semua File agar bisa baca /sdcard"
                        else "Enable All Files Access to browse /sdcard",
                        fontFamily = appFont,
                        fontSize = 12.5.sp,
                        color = colors.onHeroContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { p ->
                    val active = currentPath == p.path
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) colors.accent else colors.bgSurface)
                            .clickable { currentPath = p.path }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = p.name,
                            fontFamily = appFont,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 12.5.sp,
                            color = if (active) colors.onAccent else colors.textPrimary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.bgSurface)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (parent != null) {
                    val parentTarget = parent!!
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Up",
                        tint = colors.textPrimary,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { currentPath = parentTarget }
                    )
                }
                Text(
                    text = formatPath(currentPath),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (loading && dirs.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = colors.accent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                } else if (dirs.isEmpty()) {
                    item {
                        Text(
                            text = if (strings.isId) "(Tidak ada subfolder)" else "(No subfolders)",
                            fontFamily = appFont,
                            fontSize = 13.sp,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
                itemsIndexed(dirs, key = { _, it -> it.path }) { idx, d ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(m3SegmentedShape(idx, dirs.size))
                            .background(colors.bgSurface)
                            .clickable { currentPath = d.path }
                            .padding(horizontal = 15.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Outlined.FolderOpen,
                            null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = d.name,
                            fontFamily = appFont,
                            fontSize = 14.5.sp,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Rounded.ChevronRight,
                            null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun paletteLabel(palette: ColorPalette): String = when (palette) {
    ColorPalette.PERIWINKLE -> "Periwinkle"
    ColorPalette.SAGE -> "Sage"
    ColorPalette.SAND -> "Sand"
    ColorPalette.MAUVE -> "Mauve"
    ColorPalette.NEUTRAL -> "Neutral"
}

private fun paletteSwatchColor(palette: ColorPalette): Color = when (palette) {
    ColorPalette.PERIWINKLE -> Color(0xFFB8C6F0)
    ColorPalette.SAGE -> Color(0xFFA8CEB6)
    ColorPalette.SAND -> Color(0xFFD8C4AA)
    ColorPalette.MAUVE -> Color(0xFFD9BCD1)
    ColorPalette.NEUTRAL -> Color(0xFFC4C4C4)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    prefs: UserPrefs,
    dsStatus: DroidspacesStatus,
    runtimeState: ContainerRuntimeState,
    connected: Boolean,
    providersCount: Int,
    autoApprove: Boolean,
    uploadsBytes: Long,
    hasAllFilesAccess: Boolean,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onOpenContainerManager: () -> Unit,
    onOpenProviders: () -> Unit,
    onUpdatePrefs: (ThemeMode, AppLang, FontChoice, Boolean, ColorPalette) -> Unit,
    onUpdateDaemonUrlOverride: (String) -> Unit,
    onToggleAutoApprove: (Boolean) -> Unit,
    onRequestStorageAccess: () -> Unit,
    onClearUploads: () -> Unit,
    onRestartEngine: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var daemonUrlDraft by remember(prefs.daemonUrlOverride) {
        mutableStateOf(prefs.daemonUrlOverride.ifBlank { dsStatus.daemonUrl })
    }
    val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val installedAgents = runtimeState.components.count { it.kind == "agent" && it.installed }
    val installedTools = runtimeState.components.count { it.kind != "agent" && it.installed }
    val updatableCount = runtimeState.components.count { it.installed && it.updateAvailable }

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
                text = strings.settings,
                fontFamily = appFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 24.sp,
                color = colors.textPrimary
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (connected) colors.heroContainer else colors.bgSurface)
                    .clickable {
                        onDismiss()
                        onOpenContainerManager()
                    }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = if (connected) Icons.Outlined.TaskAlt else Icons.Outlined.CloudOff,
                    contentDescription = null,
                    tint = if (connected) colors.onHeroContainer else colors.warning,
                    modifier = Modifier.size(24.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (connected) {
                                if (strings.isId) "Terhubung" else "Connected"
                            } else {
                                if (strings.isId) "Belum Terhubung" else "Disconnected"
                            },
                            fontFamily = appFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            color = if (connected) colors.onHeroContainer else colors.textPrimary
                        )
                        Text(
                            text = "DROIDSPACES",
                            fontFamily = appFont,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            color = if (connected) colors.onAccent else colors.textPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (connected) colors.accent else colors.bgHover)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = if (connected) {
                            "${dsStatus.selectedContainer} · $installedAgents agents · $installedTools tools" +
                                if (updatableCount > 0) " · $updatableCount updates" else ""
                        } else {
                            dsStatus.error ?: if (strings.isId) "Ketuk untuk deploy & sambungkan container"
                            else "Tap to deploy & connect container"
                        },
                        fontFamily = appFont,
                        fontSize = 12.5.sp,
                        color = if (connected) colors.onHeroContainer.copy(alpha = 0.80f) else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            M3SectionLabel(if (strings.isId) "Linux Container & Providers" else "Linux Container & Providers")
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                M3SegmentedActionRow(
                    icon = Icons.Outlined.Dns,
                    title = if (strings.isId) "Container, Agent & Tools" else "Container, Agents & Tools",
                    subtitle = if (updatableCount > 0) {
                        if (strings.isId) "$updatableCount update upstream tersedia" else "$updatableCount upstream update(s) available"
                    } else {
                        if (strings.isId) "Kelola Droidspaces, Hermes, OpenCode, agy & paket"
                        else "Manage Droidspaces, Hermes, OpenCode, agy & packages"
                    },
                    shape = m3SegmentedShape(0, 2),
                    onClick = {
                        onDismiss()
                        onOpenContainerManager()
                    }
                )
                M3SegmentedActionRow(
                    icon = Icons.Outlined.Key,
                    title = if (strings.isId) "Custom Providers & API Keys" else "Custom Providers & API Keys",
                    subtitle = if (strings.isId) "$providersCount provider custom · OpenAI/Anthropic + OAuth agy"
                    else "$providersCount custom provider(s) · OpenAI/Anthropic + agy OAuth",
                    shape = m3SegmentedShape(1, 2),
                    onClick = {
                        onDismiss()
                        onOpenProviders()
                    }
                )
            }

            M3SectionLabel(if (strings.isId) "Tampilan & Tema" else "Theme settings")

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val themeCount = if (supportsDynamic) 5 else 4
                var rowIdx = 0

                M3SegmentedChoiceCard(
                    icon = Icons.Outlined.Translate,
                    title = strings.language,
                    subtitle = when (prefs.language) {
                        AppLang.AUTO -> if (strings.isId) "Ikuti sistem" else "Follow System"
                        AppLang.ID -> "Indonesia"
                        AppLang.EN -> "English"
                    },
                    shape = m3SegmentedShape(rowIdx++, themeCount),
                    options = listOf(
                        AppLang.AUTO to "Auto",
                        AppLang.ID to "Indonesia",
                        AppLang.EN to "English"
                    ),
                    selected = prefs.language,
                    onSelect = { lang ->
                        if (lang != prefs.language) {
                            onUpdatePrefs(prefs.themeMode, lang, prefs.fontChoice, prefs.dynamicColor, prefs.colorPalette)
                        }
                    }
                )

                M3SegmentedChoiceCard(
                    icon = Icons.Outlined.DarkMode,
                    title = strings.theme,
                    subtitle = when (prefs.themeMode) {
                        ThemeMode.DARK -> if (strings.isId) "Gelap" else "Dark"
                        ThemeMode.LIGHT -> if (strings.isId) "Terang" else "Light"
                        ThemeMode.SYSTEM -> if (strings.isId) "Ikuti sistem" else "Follow system"
                    },
                    shape = m3SegmentedShape(rowIdx++, themeCount),
                    options = listOf(
                        ThemeMode.DARK to if (strings.isId) "Gelap" else "Dark",
                        ThemeMode.LIGHT to if (strings.isId) "Terang" else "Light",
                        ThemeMode.SYSTEM to if (strings.isId) "Sistem" else "System"
                    ),
                    selected = prefs.themeMode,
                    onSelect = { mode ->
                        if (mode != prefs.themeMode) {
                            onUpdatePrefs(mode, prefs.language, prefs.fontChoice, prefs.dynamicColor, prefs.colorPalette)
                        }
                    }
                )

                if (supportsDynamic) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(m3SegmentedShape(rowIdx++, themeCount))
                            .background(colors.bgSurface)
                            .clickable {
                                onUpdatePrefs(
                                    prefs.themeMode,
                                    prefs.language,
                                    prefs.fontChoice,
                                    !prefs.dynamicColor,
                                    prefs.colorPalette
                                )
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Palette,
                            null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (strings.isId) "Warna dinamis" else "Dynamic colours",
                                fontFamily = appFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (strings.isId) "Ikuti tema warna sistem (Monet)"
                                else "Dynamic colours using system themes",
                                fontFamily = appFont,
                                fontSize = 12.5.sp,
                                color = colors.textSecondary
                            )
                        }
                        M3ExpressiveSwitch(
                            checked = prefs.dynamicColor,
                            onCheckedChange = { enabled ->
                                onUpdatePrefs(
                                    prefs.themeMode,
                                    prefs.language,
                                    prefs.fontChoice,
                                    enabled,
                                    prefs.colorPalette
                                )
                            }
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(m3SegmentedShape(rowIdx++, themeCount))
                        .background(colors.bgSurface)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Style,
                            null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (strings.isId) "Gaya palet" else "Palette style",
                                fontFamily = appFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (prefs.dynamicColor && supportsDynamic) {
                                    if (strings.isId) "System Monet · ketuk palet untuk override"
                                    else "System Monet · tap a preset to override"
                                } else {
                                    "${paletteLabel(prefs.colorPalette)} Monet"
                                },
                                fontFamily = appFont,
                                fontSize = 12.5.sp,
                                color = colors.textSecondary
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        ColorPalette.entries.forEach { pal ->
                            val selected = !prefs.dynamicColor && prefs.colorPalette == pal
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) colors.heroContainer else colors.bgElevated)
                                    .clickable {
                                        onUpdatePrefs(
                                            prefs.themeMode,
                                            prefs.language,
                                            prefs.fontChoice,
                                            false,
                                            pal
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(paletteSwatchColor(pal))
                                )
                                Text(
                                    text = paletteLabel(pal),
                                    fontFamily = appFont,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    fontSize = 12.5.sp,
                                    color = if (selected) colors.onHeroContainer else colors.textPrimary
                                )
                            }
                        }
                    }
                }

                M3SegmentedChoiceCard(
                    icon = Icons.Outlined.FormatSize,
                    title = strings.bodyFont,
                    subtitle = when (prefs.fontChoice) {
                        FontChoice.SYSTEM -> if (strings.isId) "Font sistem" else "System default"
                        FontChoice.SANS -> "Sans"
                        FontChoice.SERIF -> "Serif"
                    },
                    shape = m3SegmentedShape(rowIdx, themeCount),
                    options = listOf(
                        FontChoice.SYSTEM to if (strings.isId) "Sistem" else "System",
                        FontChoice.SANS to "Sans",
                        FontChoice.SERIF to "Serif"
                    ),
                    selected = prefs.fontChoice,
                    onSelect = { font ->
                        if (font != prefs.fontChoice) {
                            onUpdatePrefs(prefs.themeMode, prefs.language, font, prefs.dynamicColor, prefs.colorPalette)
                        }
                    }
                )
            }

            M3SectionLabel(if (strings.isId) "Perilaku & Daemon" else "Behaviour & Daemon")

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(m3SegmentedShape(0, 2))
                        .background(colors.bgSurface)
                        .clickable { onToggleAutoApprove(!autoApprove) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        Icons.Outlined.VerifiedUser,
                        null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.autoApprove,
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (strings.isId) "Jalankan command & edit file tanpa popup izin"
                            else "Execute commands & file edits without prompts",
                            fontFamily = appFont,
                            fontSize = 12.5.sp,
                            color = colors.textSecondary
                        )
                    }
                    M3ExpressiveSwitch(
                        checked = autoApprove,
                        onCheckedChange = onToggleAutoApprove
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(m3SegmentedShape(1, 2))
                        .background(colors.bgSurface)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Link,
                            null,
                            tint = if (connected) colors.accent else colors.warning,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Daemon URL",
                                fontFamily = appFont,
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (strings.isId) "Default http://127.0.0.1:8787 (port forward Droidspaces)"
                                else "Default http://127.0.0.1:8787 (Droidspaces port forward)",
                                fontFamily = appFont,
                                fontSize = 12.sp,
                                color = colors.textSecondary
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.bgElevated)
                            .padding(start = 14.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BasicTextField(
                            value = daemonUrlDraft,
                            onValueChange = { daemonUrlDraft = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.5.sp,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.accent)
                                .clickable {
                                    onDismiss()
                                    onUpdateDaemonUrlOverride(daemonUrlDraft)
                                }
                                .padding(horizontal = 13.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = if (strings.isId) "Sambung" else "Connect",
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = colors.onAccent
                            )
                        }
                    }
                }
            }

            M3SectionLabel(if (strings.isId) "Pemeliharaan" else "Maintenance")

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val showStorage = !hasAllFilesAccess
                val maintCount = if (showStorage) 3 else 2
                var mIdx = 0

                if (showStorage) {
                    M3SegmentedActionRow(
                        icon = Icons.Outlined.SdStorage,
                        title = strings.storageAccess,
                        subtitle = if (strings.isId) "Izinkan akses /sdcard untuk lampiran" else "Allow /sdcard access for files",
                        shape = m3SegmentedShape(mIdx++, maintCount),
                        onClick = onRequestStorageAccess
                    )
                }

                M3SegmentedActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    title = strings.clearCache,
                    subtitle = AttachmentManager.formatBytes(uploadsBytes),
                    shape = m3SegmentedShape(mIdx++, maintCount),
                    onClick = onClearUploads
                )

                M3SegmentedActionRow(
                    icon = Icons.Outlined.RestartAlt,
                    title = strings.restartEngine,
                    subtitle = if (strings.isId) "Mulai ulang proses agent ACP di dalam container"
                    else "Restart active ACP agent process in container",
                    shape = m3SegmentedShape(mIdx, maintCount),
                    onClick = { onRestartEngine(); onDismiss() }
                )
            }
        }
    }
}

@Composable
private fun <T> M3SegmentedChoiceCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.bgSurface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = appFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    color = colors.textPrimary
                )
                Text(
                    text = subtitle,
                    fontFamily = appFont,
                    fontSize = 12.5.sp,
                    color = colors.textSecondary
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(colors.bgElevated)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            options.forEach { (value, label) ->
                val active = value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) colors.heroContainer else Color.Transparent)
                        .clickable { onSelect(value) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontFamily = appFont,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 12.5.sp,
                        color = if (active) colors.onHeroContainer else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun M3SegmentedActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    shape: RoundedCornerShape,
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
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = appFont,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
                color = colors.textPrimary
            )
            Text(
                text = subtitle,
                fontFamily = appFont,
                fontSize = 12.5.sp,
                color = colors.textSecondary
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * Persistent cross-chat Memory sheet synced to ~/.gemini/config/GEMINI.md.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryBottomSheet(
    memoryState: MemoryState,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onAddMemory: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var input by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = colors.bgSurface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(if (strings.isId) "Hapus Semua Memory?" else "Clear All Memories?", fontFamily = appFont) },
            text = { Text(if (strings.isId) "Semua memory tersimpan akan dihapus dari container." else "All saved memories will be deleted from the container.", fontFamily = appFont) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearAll()
                }) { Text(strings.delete, color = colors.danger, fontFamily = appFont) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(strings.cancel, color = colors.textSecondary, fontFamily = appFont)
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colors.heroContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Psychology,
                            null,
                            tint = colors.onHeroContainer,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Memory",
                            fontFamily = appFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 21.sp,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (strings.isId) "${memoryState.items.size} tersimpan · Sync ke Hermes, AGENTS.md & GEMINI.md"
                            else "${memoryState.items.size} saved · Synced to Hermes, AGENTS.md & GEMINI.md",
                            fontFamily = appFont,
                            fontSize = 12.sp,
                            color = colors.textSecondary
                        )
                    }
                }
                M3ExpressiveSwitch(
                    checked = memoryState.enabled,
                    onCheckedChange = onToggleEnabled
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.bgSurface)
                    .padding(start = 16.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (input.isEmpty()) {
                        Text(
                            text = if (strings.isId) "Tulis hal yang harus diingat AI..."
                            else "Add something for sevensins to remember...",
                            fontFamily = appFont,
                            fontSize = 13.5.sp,
                            color = colors.textTertiary
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = TextStyle(
                            fontFamily = appFont,
                            fontSize = 14.sp,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.accent),
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (input.isNotBlank()) colors.accent else colors.bgElevated)
                        .clickable(enabled = input.isNotBlank()) {
                            onAddMemory(input)
                            input = ""
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Add,
                        "Add",
                        tint = if (input.isNotBlank()) colors.onAccent else colors.textTertiary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 90.dp, max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (memoryState.items.isEmpty()) {
                    item {
                        Text(
                            text = if (strings.isId) "Belum ada memory. Tambahkan preferensi, info device, atau gaya bahasa biar diingat di setiap chat baru."
                            else "No saved memories yet. Add preferences, device info, or style notes to remember across all chats.",
                            fontFamily = appFont,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp)
                        )
                    }
                }
                itemsIndexed(memoryState.items, key = { _, it -> it.id }) { idx, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(m3SegmentedShape(idx, memoryState.items.size))
                            .background(colors.bgSurface)
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = item.text,
                            fontFamily = appFont,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                            color = if (memoryState.enabled) colors.textPrimary else colors.textTertiary,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { onDeleteMemory(item.id) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                strings.delete,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (memoryState.items.isNotEmpty()) {
                TonalPillButton(
                    icon = Icons.Outlined.DeleteOutline,
                    label = if (strings.isId) "Hapus Semua Memory" else "Clear All Memories",
                    containerColor = colors.danger.copy(alpha = 0.14f),
                    contentColor = colors.danger,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { confirmClear = true }
                )
            }
        }
    }
}

@Composable
fun FilePreviewDialog(
    preview: FilePreviewData,
    onDismiss: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(colors.bgPrimary)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.bgSurface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preview.name,
                        fontFamily = appFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${preview.path} · ${AttachmentManager.formatBytes(preview.size)}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(colors.bgElevated)
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, "Close", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                when {
                    !preview.error.isNullOrBlank() -> {
                        Text(preview.error, color = colors.danger, fontFamily = appFont)
                    }
                    preview.kind == AttachmentKind.IMAGE -> {
                        val imgModel: Any = if (
                            preview.path.startsWith("http://") ||
                            preview.path.startsWith("https://") ||
                            preview.path.startsWith("data:")
                        ) preview.path else File(preview.path)
                        AsyncImage(
                            model = imgModel,
                            contentDescription = preview.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    preview.kind == AttachmentKind.VIDEO ||
                        preview.kind == AttachmentKind.AUDIO ||
                        preview.kind == AttachmentKind.PDF -> {
                        Text(
                            text = "${preview.kind.name} · ${AttachmentManager.formatBytes(preview.size)}\n${preview.path}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.5.sp,
                            color = colors.textSecondary
                        )
                    }
                    else -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (preview.truncated) {
                                Text(
                                    text = "Preview truncated at 256 KB",
                                    fontFamily = appFont,
                                    fontSize = 11.5.sp,
                                    color = colors.warning,
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = preview.content,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ImageLightboxDialog(
    path: String,
    title: String,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xEE0D0D0D))
                .clickable { onDismiss() }
        ) {
            val model: Any = if (
                path.startsWith("http://") ||
                path.startsWith("https://") ||
                path.startsWith("data:")
            ) path else File(path)
            AsyncImage(
                model = model,
                contentDescription = title,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 40.dp, end = 16.dp)
                    .clip(CircleShape)
                    .background(Color(0x88000000))
            ) {
                Icon(Icons.Rounded.Close, "Close", tint = Color.White)
            }
        }
    }
}
