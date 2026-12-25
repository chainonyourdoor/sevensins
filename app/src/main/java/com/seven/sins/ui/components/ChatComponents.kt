package com.seven.sins.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.seven.sins.engine.AttachmentKind
import com.seven.sins.engine.AttachmentMeta
import com.seven.sins.engine.ChatMessage
import com.seven.sins.engine.ConfigOptionGroup
import com.seven.sins.engine.PermissionRequest
import com.seven.sins.engine.PlanEntry
import com.seven.sins.engine.SlashCommandItem
import com.seven.sins.engine.ToolCallState
import com.seven.sins.media.AttachmentManager
import com.seven.sins.media.VoiceRecordState
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.m3SegmentedShape
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@Composable
fun UserMessageBubble(
    message: ChatMessage,
    onAttachmentClick: (AttachmentMeta) -> Unit
) {
    val colors = LocalClaudeColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        if (message.attachments.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 6.dp)
            ) {
                items(message.attachments, key = { it.id }) { att ->
                    AttachmentPreviewCard(
                        att = att,
                        onClick = { onAttachmentClick(att) },
                        onRemove = null
                    )
                }
            }
        }
        if (message.text.isNotBlank()) {
            Box(
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp))
                    .background(colors.userBubbleBg)
                    .padding(horizontal = 16.dp, vertical = 11.dp)
            ) {
                Text(
                    text = message.text,
                    fontFamily = LocalAppFontFamily.current,
                    fontWeight = FontWeight.Normal,
                    fontSize = 15.5.sp,
                    lineHeight = 22.5.sp,
                    color = colors.userBubbleText
                )
            }
        }
    }
}

@Composable
fun AssistantMessageBlock(
    message: ChatMessage,
    strings: UiStrings,
    onLinkClick: (String) -> Unit
) {
    val colors = LocalClaudeColors.current
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Collapsible Thinking block (Claude-style warm muted disclosure)
        if (message.thought.isNotBlank()) {
            ThinkingAccordion(
                thought = message.thought,
                isThinkingNow = message.streaming && message.text.isBlank(),
                strings = strings
            )
        }

        // ACP Plan checklist
        if (message.plan.isNotEmpty()) {
            PlanChecklistCard(entries = message.plan)
        }

        // Tool executions (M3 Expressive borderless segmented timeline)
        if (message.tools.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val count = message.tools.size
                message.tools.forEachIndexed { idx, tool ->
                    ToolCallAccordion(
                        tool = tool,
                        shape = m3SegmentedShape(idx, count)
                    )
                }
            }
        }

        // Main assistant reply body
        if (message.text.isNotBlank()) {
            MarkdownView(
                text = message.text,
                onLinkClick = onLinkClick
            )
        }

        // Error note if turn failed (M3 borderless tonal card)
        if (!message.error.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.danger.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = colors.danger,
                    modifier = Modifier.size(17.dp)
                )
                Text(
                    text = message.error,
                    fontFamily = LocalAppFontFamily.current,
                    fontSize = 13.sp,
                    color = colors.danger
                )
            }
        }

        // Subtle footer actions on completed reply
        if (!message.streaming && message.text.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 2.dp)
            ) {
                ClaudeSparkMark(size = 15.dp, color = colors.textTertiary, animated = false)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            clipboard.setText(AnnotatedString(message.text))
                            copied = true
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
                        contentDescription = strings.copy,
                        tint = if (copied) colors.success else colors.textTertiary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (copied) strings.copied else strings.copy,
                        fontFamily = LocalAppFontFamily.current,
                        fontSize = 12.sp,
                        color = if (copied) colors.success else colors.textTertiary
                    )
                }
            }
        }
    }
}

/**
 * Unmistakable live activity indicator shown at the bottom of the chat whenever
 * Antigravity is actively thinking, running tools, or streaming a response.
 * Combines pulsing emblem, bouncing 3-dot wave, phase label, live elapsed timer,
 * and a sleek cobalt progress hairline so you can immediately tell it's working (not frozen).
 */
@Composable
fun LiveActivityIndicator(
    lastMessage: ChatMessage?,
    strings: UiStrings,
    modifier: Modifier = Modifier
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current

    var elapsedSec by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            elapsedSec++
        }
    }

    val activeTool = lastMessage?.takeIf { it.role == com.seven.sins.engine.MessageRole.ASSISTANT }
        ?.tools
        ?.lastOrNull {
            val st = it.status.lowercase(Locale.US)
            st in setOf("in_progress", "running", "pending", "")
        }

    val phaseText = when {
        lastMessage == null || lastMessage.role != com.seven.sins.engine.MessageRole.ASSISTANT ->
            strings.statusPreparing
        activeTool != null -> {
            val label = activeTool.title.ifBlank { activeTool.name }.take(34)
            "${strings.statusRunningTool} $label"
        }
        lastMessage.text.isNotBlank() -> strings.statusResponding
        lastMessage.thought.isNotBlank() -> strings.statusThinkingDeep
        lastMessage.tools.isNotEmpty() -> strings.statusDrafting
        else -> strings.statusPreparing
    }

    val transition = rememberInfiniteTransition(label = "live_activity_dots")
    val dot1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(560, delayMillis = 0, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "d1"
    )
    val dot2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(560, delayMillis = 160, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "d2"
    )
    val dot3 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(560, delayMillis = 320, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "d3"
    )

    val mins = elapsedSec / 60
    val secs = elapsedSec % 60
    val timerText = String.format(Locale.US, "%d:%02d", mins, secs)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.bgSurface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            ClaudeSparkMark(size = 18.dp, animated = true)

            Text(
                text = phaseText,
                fontFamily = appFont,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            // Smooth 3-dot wave proving 120Hz live execution
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(dot1, dot2, dot3).forEach { phase ->
                    Box(
                        modifier = Modifier
                            .offset(y = (-2.5f * phase).dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.38f + 0.62f * phase))
                    )
                }
            }

            // Live ticking elapsed timer
            Text(
                text = timerText,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.5.sp,
                color = colors.accent
            )
        }

        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
            color = colors.accent,
            trackColor = colors.accentSurface
        )
    }
}

@Composable
private fun ThinkingAccordion(
    thought: String,
    isThinkingNow: Boolean,
    strings: UiStrings
) {
    val colors = LocalClaudeColors.current
    var expanded by remember { mutableStateOf(false) }

    val liveSnippet = remember(thought, isThinkingNow, expanded) {
        if (!isThinkingNow || expanded) ""
        else thought.trim().lines().lastOrNull { it.isNotBlank() }?.trim()?.take(120).orEmpty()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.bgSurface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                ClaudeSparkMark(
                    size = 15.dp,
                    color = if (isThinkingNow) colors.accent else colors.textTertiary,
                    animated = isThinkingNow
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isThinkingNow) strings.thinking else strings.thoughtProcess,
                        fontFamily = LocalAppFontFamily.current,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = if (isThinkingNow) colors.accent else colors.textSecondary
                    )
                    if (liveSnippet.isNotBlank()) {
                        Text(
                            text = liveSnippet,
                            fontFamily = LocalAppFontFamily.current,
                            fontSize = 11.5.sp,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp)
            )
        }

        if (isThinkingNow && !expanded) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = colors.accent,
                trackColor = colors.accentSurface
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                HorizontalDivider(thickness = 0.6.dp, color = colors.borderSubtle)
                Text(
                    text = thought.trim(),
                    fontFamily = LocalAppFontFamily.current,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun ToolCallAccordion(
    tool: ToolCallState,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp)
) {
    val colors = LocalClaudeColors.current
    var expanded by remember { mutableStateOf(false) }
    val statusLower = tool.status.lowercase(Locale.US)
    val isRunning = statusLower in setOf("in_progress", "running", "pending", "")
    val isError = statusLower in setOf("failed", "error", "denied")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isRunning) colors.heroContainer.copy(alpha = 0.55f) else colors.bgSurface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when {
                isRunning -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.8.dp,
                    color = colors.accent
                )
                isError -> Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = colors.danger,
                    modifier = Modifier.size(16.dp)
                )
                else -> Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = colors.success,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = tool.title.ifBlank { tool.name },
                fontFamily = LocalAppFontFamily.current,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (tool.rawInput.isNotBlank() || tool.rawOutput.isNotBlank()) {
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded && (tool.rawInput.isNotBlank() || tool.rawOutput.isNotBlank())) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.codeBg)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (tool.rawInput.isNotBlank()) {
                    Text(
                        text = tool.rawInput,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = colors.inlineCodeText
                    )
                }
                if (tool.rawOutput.isNotBlank()) {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.borderSubtle)
                    Text(
                        text = tool.rawOutput.take(1500),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanChecklistCard(entries: List<PlanEntry>) {
    val colors = LocalClaudeColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.bgSurface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        entries.forEach { e ->
            val st = e.status.lowercase(Locale.US)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                when (st) {
                    "completed", "done" -> Icon(
                        Icons.Outlined.CheckCircle,
                        null,
                        tint = colors.success,
                        modifier = Modifier.size(16.dp)
                    )
                    "in_progress" -> CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = colors.accent
                    )
                    else -> Icon(
                        Icons.Outlined.RadioButtonUnchecked,
                        null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = e.content,
                    fontFamily = LocalAppFontFamily.current,
                    fontSize = 13.sp,
                    color = if (st == "completed" || st == "done") colors.textSecondary else colors.textPrimary
                )
            }
        }
    }
}

@Composable
fun PermissionApprovalCard(
    request: PermissionRequest,
    strings: UiStrings,
    onResolve: (optionId: String, enableAutoApprove: Boolean) -> Unit
) {
    val colors = LocalClaudeColors.current
    val allowOpt = request.options.firstOrNull { it.kind.startsWith("allow") || it.optionId.contains("allow") }
        ?: request.options.firstOrNull()
    val denyOpt = request.options.firstOrNull {
        (it.kind.startsWith("reject") || it.optionId.contains("deny") || it.optionId.contains("reject")) &&
            it.optionId != allowOpt?.optionId
    } ?: request.options.lastOrNull()?.takeIf { it.optionId != allowOpt?.optionId }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = colors.bgSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier.padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.PanTool,
                    contentDescription = null,
                    tint = colors.warning,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.permissionNeeded,
                        fontFamily = LocalAppFontFamily.current,
                        fontSize = 11.5.sp,
                        color = colors.warning,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = request.toolTitle,
                        fontFamily = LocalAppFontFamily.current,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                }
            }

            if (request.toolDetail.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 100.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.codeBg)
                        .padding(10.dp)
                ) {
                    Text(
                        text = request.toolDetail,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = colors.textSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (denyOpt != null) {
                    OutlinedButton(
                        onClick = { onResolve(denyOpt.optionId, false) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Text(strings.deny, fontSize = 13.sp, color = colors.textSecondary, maxLines = 1, softWrap = false)
                    }
                }
                if (allowOpt != null) {
                    OutlinedButton(
                        onClick = { onResolve(allowOpt.optionId, true) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Text(strings.alwaysAllow, fontSize = 13.sp, color = colors.textPrimary, maxLines = 1, softWrap = false)
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { onResolve(allowOpt.optionId, false) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Text(strings.allow, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
fun AttachmentPreviewCard(
    att: AttachmentMeta,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?
) {
    val colors = LocalClaudeColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(colors.bgSurface)
            .clickable { onClick() }
    ) {
        if (att.kind == AttachmentKind.IMAGE || att.kind == AttachmentKind.VIDEO) {
            Box(modifier = Modifier.size(68.dp)) {
                val src = att.previewUrl ?: att.path
                val model: Any = if (src.startsWith("http://") || src.startsWith("https://") || src.startsWith("data:")) {
                    src
                } else {
                    File(src)
                }
                AsyncImage(
                    model = model,
                    contentDescription = att.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                if (att.kind == AttachmentKind.VIDEO) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color(0x99000000)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .height(52.dp)
                    .widthIn(min = 110.dp, max = 180.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (att.kind == AttachmentKind.AUDIO) Icons.Outlined.AudioFile else Icons.Outlined.Description,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = att.name,
                        fontFamily = LocalAppFontFamily.current,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = AttachmentManager.formatBytes(att.size),
                        fontFamily = LocalAppFontFamily.current,
                        fontSize = 10.5.sp,
                        color = colors.textTertiary
                    )
                }
            }
        }

        if (onRemove != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC141413))
                    .clickable { onRemove() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

/**
 * Signature Claude Android floating rounded composer card.
 * Native BasicTextField + imePadding() gives 120Hz zero-glitch IME glides.
 */
@Composable
fun ClaudeComposer(
    text: String,
    onTextChange: (String) -> Unit,
    pendingAttachments: List<AttachmentMeta>,
    onRemoveAttachment: (String) -> Unit,
    onPreviewAttachment: (AttachmentMeta) -> Unit,
    configOptions: List<ConfigOptionGroup>,
    availableCommands: List<SlashCommandItem>,
    busy: Boolean,
    hasMessages: Boolean,
    voiceState: VoiceRecordState,
    strings: UiStrings,
    onAttachClick: () -> Unit,
    onModelClick: () -> Unit,
    onVoiceToggle: () -> Unit,
    onVoiceCancel: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalClaudeColors.current
    val haptic = LocalHapticFeedback.current

    val modelGroup = configOptions.firstOrNull { it.id == "model" }
    val effortGroup = configOptions.firstOrNull { it.id == "thought_level" }
    val modeGroup = configOptions.firstOrNull { it.id == "mode" }

    val modelLabel = remember(modelGroup) {
        val raw = modelGroup?.options?.firstOrNull { it.value == modelGroup.currentValue }?.name
            ?: modelGroup?.currentValue ?: "Model"
        raw.replace("Gemini ", "").replace("Claude ", "").take(22)
    }
    val effortLabel = remember(effortGroup) {
        effortGroup?.options?.firstOrNull { it.value == effortGroup.currentValue }?.name
            ?: effortGroup?.currentValue ?: ""
    }
    val modeLabel = remember(modeGroup) {
        modeGroup?.options?.firstOrNull { it.value == modeGroup.currentValue }?.name
            ?: modeGroup?.currentValue ?: ""
    }

    // Slash command suggestions when user starts with "/"
    val slashMatches = remember(text, availableCommands) {
        if (text.startsWith("/") && !text.contains(" ") && availableCommands.isNotEmpty()) {
            val q = text.removePrefix("/").lowercase(Locale.US)
            availableCommands.filter { it.name.lowercase(Locale.US).contains(q) }.take(6)
        } else emptyList()
    }

    val canSend = (text.isNotBlank() || pendingAttachments.isNotEmpty()) && !voiceState.recording
    val sendBtnBg by animateColorAsState(
        targetValue = when {
            busy -> colors.textPrimary
            canSend -> colors.accent
            else -> colors.bgElevated
        },
        label = "send_bg"
    )
    val sendIconTint by animateColorAsState(
        targetValue = when {
            busy -> colors.bgPrimary
            canSend -> colors.onAccent
            else -> colors.textTertiary
        },
        label = "send_tint"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        // Floating slash command menu (borderless M3 tonal card)
        AnimatedVisibility(visible = slashMatches.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.bgSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    slashMatches.forEach { cmd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onTextChange("/${cmd.name} ") }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Terminal,
                                null,
                                tint = colors.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "/${cmd.name}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary
                            )
                            if (cmd.description.isNotBlank()) {
                                Text(
                                    text = cmd.description,
                                    fontFamily = LocalAppFontFamily.current,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Main M3 Expressive borderless floating composer surface
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = colors.bgSurface,
            tonalElevation = 0.dp,
            shadowElevation = if (colors.isDark) 0.dp else 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 8.dp)
            ) {
                // Pending attachment thumbnails strip
                AnimatedVisibility(visible = pendingAttachments.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        items(pendingAttachments, key = { it.id }) { att ->
                            AttachmentPreviewCard(
                                att = att,
                                onClick = { onPreviewAttachment(att) },
                                onRemove = { onRemoveAttachment(att.id) }
                            )
                        }
                    }
                }

                // Live voice recording bar OR multiline text input
                if (voiceState.recording) {
                    VoiceRecordingBar(
                        state = voiceState,
                        onCancel = onVoiceCancel,
                        onFinish = onVoiceToggle
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 4.dp)
                            .heightIn(min = 28.dp, max = 148.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (text.isEmpty()) {
                            Text(
                                text = if (hasMessages) strings.replyPlaceholder else strings.askPlaceholder,
                                fontFamily = LocalAppFontFamily.current,
                                fontSize = 16.sp,
                                color = colors.textTertiary
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = onTextChange,
                            textStyle = TextStyle(
                                fontFamily = LocalAppFontFamily.current,
                                fontSize = 16.sp,
                                lineHeight = 23.sp,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.accent),
                            maxLines = 6,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Bottom action bar inside composer (exact Claude Android layout)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // '+' Attach button
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(colors.bgElevated.copy(alpha = 0.7f))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onAttachClick()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Attach",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Model / Effort / Mode selector pill
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (configOptions.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.bgElevated.copy(alpha = 0.72f))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onModelClick()
                                    }
                                    .padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = buildString {
                                        append(modelLabel)
                                        if (effortLabel.isNotBlank() && effortLabel != "None") {
                                            append(" · ")
                                            append(effortLabel)
                                        }
                                    },
                                    fontFamily = LocalAppFontFamily.current,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = colors.textTertiary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            if (modeLabel.isNotBlank() && modeLabel.lowercase(Locale.US) != "default") {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(colors.accentSurface)
                                        .clickable { onModelClick() }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.Tune,
                                        null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = modeLabel,
                                        fontFamily = LocalAppFontFamily.current,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.accent
                                    )
                                }
                            }
                        }
                    }

                    // Voice recorder mic button
                    if (!busy && !voiceState.recording) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onVoiceToggle()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Mic,
                                contentDescription = "Voice",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Circular Terracotta Send / Stop button
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(sendBtnBg)
                            .clickable(enabled = busy || canSend) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (busy) onStop() else onSend()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (busy) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                            contentDescription = if (busy) "Stop" else "Send",
                            tint = sendIconTint,
                            modifier = Modifier.size(if (busy) 18.dp else 20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceRecordingBar(
    state: VoiceRecordState,
    onCancel: () -> Unit,
    onFinish: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val pulse by rememberInfiniteTransition(label = "rec_pulse").animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
        label = "rec_alpha"
    )
    val mins = state.elapsedSeconds / 60
    val secs = state.elapsedSeconds % 60
    val timer = String.format(Locale.US, "%d:%02d", mins, secs)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.accentSurface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(colors.danger.copy(alpha = pulse))
        )
        Icon(
            imageVector = Icons.Rounded.GraphicEq,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = timer,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.bgElevated)
                .clickable { onCancel() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Close, "Cancel", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.accent)
                .clickable { onFinish() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Check, "Done", tint = colors.onAccent, modifier = Modifier.size(16.dp))
        }
    }
}
