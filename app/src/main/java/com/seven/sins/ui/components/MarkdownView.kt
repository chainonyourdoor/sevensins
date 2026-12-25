package com.seven.sins.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.ui.theme.ClaudeColors
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import kotlinx.coroutines.delay

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class CodeBlock(val language: String, val code: String) : MdBlock()
    data class BulletItem(val indent: Int, val text: String) : MdBlock()
    data class NumberedItem(val number: String, val text: String) : MdBlock()
    data class BlockQuote(val text: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data object Divider : MdBlock()
}

private val HR_REGEX = Regex("""^([-*_])\1{2,}$""")
private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.+)$""")
private val TABLE_SEP_REGEX = Regex("""^\|?[\s:|-]+\|[\s:|-]*$""")
private val BULLET_REGEX = Regex("""^(\s*)[-*+]\s+(.+)$""")
private val NUMBERED_REGEX = Regex("""^\s*(\d+\.)\s+(.+)$""")

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val out = mutableListOf<MdBlock>()
    var i = 0
    val paraBuf = StringBuilder()

    fun flushPara() {
        val t = paraBuf.toString().trim()
        if (t.isNotEmpty()) out.add(MdBlock.Paragraph(t))
        paraBuf.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // Fenced code block
        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val codeBuf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(lines[i])
                i++
            }
            if (i < lines.size) i++ // consume closing ```
            out.add(MdBlock.CodeBlock(lang, codeBuf.toString()))
            continue
        }

        if (trimmed.isEmpty()) {
            flushPara()
            i++
            continue
        }

        // Horizontal rule
        if (trimmed.matches(HR_REGEX)) {
            flushPara()
            out.add(MdBlock.Divider)
            i++
            continue
        }

        // Headings
        val hMatch = HEADING_REGEX.find(trimmed)
        if (hMatch != null) {
            flushPara()
            out.add(MdBlock.Heading(hMatch.groupValues[1].length.coerceAtMost(4), hMatch.groupValues[2].trim()))
            i++
            continue
        }

        // Blockquote
        if (trimmed.startsWith(">")) {
            flushPara()
            val qBuf = StringBuilder()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                val stripped = lines[i].trim().removePrefix(">").trimStart()
                if (qBuf.isNotEmpty()) qBuf.append('\n')
                qBuf.append(stripped)
                i++
            }
            out.add(MdBlock.BlockQuote(qBuf.toString()))
            continue
        }

        // Markdown table
        if (trimmed.contains('|') && i + 1 < lines.size &&
            lines[i + 1].trim().matches(TABLE_SEP_REGEX)
        ) {
            flushPara()
            val headers = splitTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            out.add(MdBlock.Table(headers, rows))
            continue
        }

        // Bullet item
        val bMatch = BULLET_REGEX.find(line)
        if (bMatch != null) {
            flushPara()
            val indent = (bMatch.groupValues[1].length / 2).coerceAtMost(3)
            out.add(MdBlock.BulletItem(indent, bMatch.groupValues[2]))
            i++
            continue
        }

        // Numbered list item
        val nMatch = NUMBERED_REGEX.find(line)
        if (nMatch != null) {
            flushPara()
            out.add(MdBlock.NumberedItem(nMatch.groupValues[1], nMatch.groupValues[2]))
            i++
            continue
        }

        if (paraBuf.isNotEmpty()) paraBuf.append('\n')
        paraBuf.append(line)
        i++
    }
    flushPara()
    return out
}

private fun splitTableRow(row: String): List<String> =
    row.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

private val INLINE_TOKEN_REGEX = Regex(
    """(`[^`\n]+`)|(\[[^\]]+\]\([^)]+\))|(\*\*\*[^*\n]+\*\*\*)|(\*\*[^*\n]+\*\*)|(\*[^*\n]+\*)|(~~[^~\n]+~~)"""
)

private fun buildInlineAnnotated(
    text: String,
    colors: ClaudeColors,
    bodyFont: FontFamily
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (m in INLINE_TOKEN_REGEX.findAll(text)) {
        if (m.range.first > cursor) {
            append(text.substring(cursor, m.range.first))
        }
        val tok = m.value
        when {
            tok.startsWith("`") && tok.endsWith("`") -> {
                withStyle(
                    SpanStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 13.5.sp,
                        background = colors.inlineCodeBg,
                        color = colors.inlineCodeText
                    )
                ) {
                    append(" ${tok.substring(1, tok.length - 1)} ")
                }
            }
            tok.startsWith("[") && tok.contains("](") -> {
                val closeBracket = tok.indexOf("](")
                val label = tok.substring(1, closeBracket)
                val url = tok.substring(closeBracket + 2, tok.length - 1)
                pushStringAnnotation(tag = "URL", annotation = url)
                withStyle(
                    SpanStyle(
                        color = colors.accent,
                        textDecoration = TextDecoration.Underline,
                        fontFamily = bodyFont,
                        fontWeight = FontWeight.Medium
                    )
                ) {
                    append(label)
                }
                pop()
            }
            tok.startsWith("***") && tok.endsWith("***") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic)) {
                    append(tok.substring(3, tok.length - 3))
                }
            }
            tok.startsWith("**") && tok.endsWith("**") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(tok.substring(2, tok.length - 2))
                }
            }
            tok.startsWith("*") && tok.endsWith("*") -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(tok.substring(1, tok.length - 1))
                }
            }
            tok.startsWith("~~") && tok.endsWith("~~") -> {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = colors.textSecondary)) {
                    append(tok.substring(2, tok.length - 2))
                }
            }
            else -> append(tok)
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

@Suppress("DEPRECATION")
@Composable
fun MarkdownView(
    text: String,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalClaudeColors.current
    val bodyFont = LocalAppFontFamily.current
    val blocks = remember(text) { parseMarkdownBlocks(text) }

    val baseBodyStyle = TextStyle(
        fontFamily = bodyFont,
        fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp,
        lineHeight = 23.5.sp,
        color = colors.textPrimary
    )

    SelectionContainer(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            for (block in blocks) {
                when (block) {
                    is MdBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 22.sp
                            2 -> 19.sp
                            3 -> 17.sp
                            else -> 15.5.sp
                        }
                        val annotated = remember(block.text, colors, bodyFont) {
                            buildInlineAnnotated(block.text, colors, bodyFont)
                        }
                        ClickableText(
                            text = annotated,
                            style = TextStyle(
                                fontFamily = bodyFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = size,
                                lineHeight = (size.value + 7f).sp,
                                color = colors.textPrimary
                            ),
                            modifier = Modifier.padding(top = 6.dp),
                            onClick = { offset ->
                                annotated.getStringAnnotations("URL", offset, offset)
                                    .firstOrNull()?.let { onLinkClick(it.item) }
                            }
                        )
                    }

                    is MdBlock.Paragraph -> {
                        val annotated = remember(block.text, colors, bodyFont) {
                            buildInlineAnnotated(block.text, colors, bodyFont)
                        }
                        ClickableText(
                            text = annotated,
                            style = baseBodyStyle,
                            onClick = { offset ->
                                annotated.getStringAnnotations("URL", offset, offset)
                                    .firstOrNull()?.let { onLinkClick(it.item) }
                            }
                        )
                    }

                    is MdBlock.BulletItem -> {
                        val annotated = remember(block.text, colors, bodyFont) {
                            buildInlineAnnotated(block.text, colors, bodyFont)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (block.indent * 16 + 4).dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "•",
                                style = baseBodyStyle.copy(color = colors.textSecondary),
                                modifier = Modifier.padding(end = 10.dp)
                            )
                            ClickableText(
                                text = annotated,
                                style = baseBodyStyle,
                                modifier = Modifier.weight(1f),
                                onClick = { offset ->
                                    annotated.getStringAnnotations("URL", offset, offset)
                                        .firstOrNull()?.let { onLinkClick(it.item) }
                                }
                            )
                        }
                    }

                    is MdBlock.NumberedItem -> {
                        val annotated = remember(block.text, colors, bodyFont) {
                            buildInlineAnnotated(block.text, colors, bodyFont)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = block.number,
                                style = baseBodyStyle.copy(
                                    fontFamily = bodyFont,
                                    color = colors.textSecondary,
                                    fontSize = 14.5.sp
                                ),
                                modifier = Modifier.padding(end = 8.dp, top = 1.dp)
                            )
                            ClickableText(
                                text = annotated,
                                style = baseBodyStyle,
                                modifier = Modifier.weight(1f),
                                onClick = { offset ->
                                    annotated.getStringAnnotations("URL", offset, offset)
                                        .firstOrNull()?.let { onLinkClick(it.item) }
                                }
                            )
                        }
                    }

                    is MdBlock.BlockQuote -> {
                        val annotated = remember(block.text, colors, bodyFont) {
                            buildInlineAnnotated(block.text, colors, bodyFont)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .padding(vertical = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(colors.accent.copy(alpha = 0.75f))
                            )
                            Spacer(Modifier.width(12.dp))
                            ClickableText(
                                text = annotated,
                                style = baseBodyStyle.copy(color = colors.textSecondary),
                                modifier = Modifier.weight(1f),
                                onClick = { offset ->
                                    annotated.getStringAnnotations("URL", offset, offset)
                                        .firstOrNull()?.let { onLinkClick(it.item) }
                                }
                            )
                        }
                    }

                    is MdBlock.CodeBlock -> {
                        ClaudeCodeBlockCard(language = block.language, code = block.code)
                    }

                    is MdBlock.Table -> {
                        ClaudeMarkdownTable(headers = block.headers, rows = block.rows)
                    }

                    MdBlock.Divider -> {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            thickness = 0.8.dp,
                            color = colors.borderSubtle
                        )
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ClaudeCodeBlockCard(language: String, code: String) {
    val colors = LocalClaudeColors.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.codeBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.codeHeaderBg)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = language.ifBlank { "code" },
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                color = colors.textSecondary
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
                    contentDescription = "Copy",
                    tint = if (copied) colors.success else colors.accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (copied) "Copied" else "Copy",
                    fontFamily = LocalAppFontFamily.current,
                    fontSize = 12.sp,
                    color = if (copied) colors.success else colors.accent
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            val highlighted = remember(code, colors) { highlightCodeSimple(code, colors) }
            Text(
                text = highlighted,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 13.sp,
                lineHeight = 19.5.sp,
                color = colors.textPrimary
            )
        }
    }
}

private val CODE_HIGHLIGHT_REGEX = Regex(
    """(#[^\n]*|//[^\n]*)|("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')|\b(fun|val|var|class|object|interface|return|if|else|when|for|while|import|package|suspend|private|public|override|def|from|async|await|const|let|function|export|try|catch|true|false|null|None|True|False)\b|\b(\d+(?:\.\d+)?)\b"""
)

private fun highlightCodeSimple(code: String, colors: ClaudeColors): AnnotatedString = buildAnnotatedString {
    val commentCol = colors.textTertiary
    val stringCol = colors.success
    val kwCol = colors.accent
    val numCol = colors.warning

    var idx = 0
    for (m in CODE_HIGHLIGHT_REGEX.findAll(code)) {
        if (m.range.first > idx) append(code.substring(idx, m.range.first))
        val col = when {
            m.groups[1] != null -> commentCol
            m.groups[2] != null -> stringCol
            m.groups[3] != null -> kwCol
            m.groups[4] != null -> numCol
            else -> colors.textPrimary
        }
        withStyle(SpanStyle(color = col)) { append(m.value) }
        idx = m.range.last + 1
    }
    if (idx < code.length) append(code.substring(idx))
}

@Composable
private fun ClaudeMarkdownTable(headers: List<String>, rows: List<List<String>>) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.bgSurface)
            .horizontalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier
                .background(colors.codeHeaderBg)
                .padding(vertical = 8.dp)
        ) {
            for (h in headers) {
                Text(
                    text = h,
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = colors.textPrimary,
                    modifier = Modifier
                        .width(140.dp)
                        .padding(horizontal = 12.dp)
                )
            }
        }
        for (r in rows) {
            HorizontalDivider(thickness = 0.6.dp, color = colors.borderSubtle)
            Row(modifier = Modifier.padding(vertical = 8.dp)) {
                for (cIdx in headers.indices) {
                    Text(
                        text = r.getOrElse(cIdx) { "" },
                        fontFamily = appFont,
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .width(140.dp)
                            .padding(horizontal = 12.dp)
                    )
                }
            }
        }
    }
}
