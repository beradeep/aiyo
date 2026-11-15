package com.beradeep.aiyo.ui.screens.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beradeep.aiyo.ui.LocalTypography
import com.beradeep.aiyo.ui.basics.components.Text
import com.beradeep.aiyo.ui.basics.components.card.Card
import com.beradeep.aiyo.ui.markdownColor
import com.beradeep.aiyo.ui.markdownTypography
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.compose.Markdown
import com.mikepenz.markdown.compose.components.MarkdownComponent
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.compose.elements.highlightedCodeBlock
import com.mikepenz.markdown.compose.elements.highlightedCodeFence
import com.mikepenz.markdown.model.MarkdownTypography
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.rememberStreamingMarkdownState

@Immutable
sealed interface MessageBubble {
    @Immutable
    data class Fixed(
        val content: String,
        val isUser: Boolean,
        val markdownState: State,
        val fontSize: Int
    ) : MessageBubble

    @Immutable
    data class Streaming(
        val content: String,
        val fontSize: Int
    ) : MessageBubble
}

@Composable
fun MessageBubble(bubble: MessageBubble) {
    when (bubble) {
        is MessageBubble.Fixed -> FixedMessageBubble(bubble)
        is MessageBubble.Streaming -> StreamingMessageBubble(bubble)
    }
}

@Composable
private fun FixedMessageBubble(bubble: MessageBubble.Fixed) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (bubble.isUser) Alignment.End else Alignment.Start
    ) {
        val textStyle = LocalTypography.current.body1.withFontSize(bubble.fontSize)
        val modifier =
            if (bubble.isUser) {
                Modifier.fillMaxWidth(0.9f)
            } else {
                Modifier.fillMaxWidth()
            }
        if (bubble.isUser) {
            Card(modifier, shape = MessageBubbleDefaults.UserBubbleShape) {
                Box(Modifier.padding(12.dp)) {
                    Text(text = bubble.content, style = textStyle)
                }
            }
        } else {
            Box(modifier.padding(12.dp)) {
                Markdown(
                    bubble.markdownState,
                    markdownColor(),
                    markdownTypographyFor(bubble.fontSize),
                    components = customMarkDownComponents(),
                    loading = { Text(text = bubble.content, style = textStyle) },
                    error = {
                        Text(
                            text = "Parse error: ${(bubble.markdownState as? State.Error)?.result}",
                            style = textStyle
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun StreamingMessageBubble(bubble: MessageBubble.Streaming) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        Box(Modifier.fillMaxWidth().padding(12.dp)) {
            val streamingState = rememberStreamingMarkdownState()
            var appendedLength by remember { mutableIntStateOf(0) }

            // The bubble's presence in the list is the stream's lifecycle; content only
            // grows, so every change appends just the new delta. A freshly composed
            // bubble (rotation, scroll-away and back) re-appends the full content once.
            LaunchedEffect(bubble.content) {
                if (bubble.content.length > appendedLength) {
                    streamingState.append(bubble.content.substring(appendedLength))
                    appendedLength = bubble.content.length
                }
            }

            Markdown(
                streamingState,
                markdownColor(),
                markdownTypographyFor(bubble.fontSize),
                components = customMarkDownComponents()
            )
        }
    }
}

@Composable
private fun markdownTypographyFor(fontSize: Int): MarkdownTypography {
    val typography = LocalTypography.current
    val textStyle = typography.body1.withFontSize(fontSize)
    return markdownTypography(
        h1 = typography.h1.withFontSize(fontSize + 8),
        h2 = typography.h2.withFontSize(fontSize + 6),
        h3 = typography.h3.withFontSize(fontSize + 4),
        h4 = typography.h4.withFontSize(fontSize + 2),
        h5 = textStyle,
        h6 = textStyle,
        text = textStyle,
        code = textStyle.copy(fontFamily = FontFamily.Monospace),
        inlineCode = textStyle.copy(fontFamily = FontFamily.Monospace),
        quote = textStyle,
        paragraph = textStyle,
        ordered = textStyle,
        bullet = textStyle,
        list = textStyle,
        table = textStyle
    )
}

private fun customMarkDownComponents() =
    markdownComponents(
        codeBlock = highlightedCodeBlock,
        codeFence = highlightedCodeFence,
        table = customMarkdownTable()
    )

private fun customMarkdownTable(): MarkdownComponent = {
    MarkdownTable(
        node = it.node,
        content = it.content,
        style = it.typography.table,
        headerBlock = { content, header, tableWidth, style ->
            MarkdownTableHeader(
                content = content,
                header = header,
                tableWidth = tableWidth,
                style = style,
                annotatorSettings = annotatorSettings(),
                maxLines = 2
            )
        },
        rowBlock = { content, header, tableWidth, style ->
            MarkdownTableRow(
                content = content,
                header = header,
                tableWidth = tableWidth,
                style = style,
                annotatorSettings = annotatorSettings(),
                maxLines = Int.MAX_VALUE
            )
        }
    )
}

private fun TextStyle.withFontSize(fontSize: Int): TextStyle {
    return copy(
        fontSize = fontSize.sp,
        lineHeight = (fontSize + 8).sp
    )
}

object MessageBubbleDefaults {

    val userBubbleTopEnd = 4.dp
    val userBubbleBottomEnd = 12.dp
    val userBubbleTopStart = 12.dp
    val userBubbleBottomStart = 12.dp

    val UserBubbleShape = RoundedCornerShape(
        topStart = userBubbleTopStart,
        topEnd = userBubbleTopEnd,
        bottomStart = userBubbleBottomStart,
        bottomEnd = userBubbleBottomEnd
    )
}
