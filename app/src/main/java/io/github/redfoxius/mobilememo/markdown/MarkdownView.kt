package io.github.redfoxius.mobilememo.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.redfoxius.mobilememo.markdown.Markdown.Block
import io.github.redfoxius.mobilememo.markdown.Markdown.Inline.Span

/** Renders a note's Markdown. Task boxes are tappable and report their source line. */
@Composable
fun MarkdownView(source: String, onToggleTask: (line: Int) -> Unit, modifier: Modifier = Modifier) {
    val blocks = remember(source) { Markdown.parse(source) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val codeBackground = colors.surfaceVariant
    val linkColor = colors.primary

    fun inline(text: String) = styled(text, codeBackground, linkColor)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is Block.Heading -> Text(
                    inline(block.text),
                    style = when (block.level) {
                        1 -> type.headlineSmall
                        2 -> type.titleLarge
                        else -> type.titleMedium
                    },
                    modifier = Modifier.padding(top = 6.dp),
                )
                is Block.Paragraph -> Text(inline(block.text), style = type.bodyLarge)
                is Block.Bullet -> ListRow(block.depth, "•") { Text(inline(block.text), style = type.bodyLarge) }
                is Block.Numbered -> ListRow(block.depth, "${block.number}.") {
                    Text(inline(block.text), style = type.bodyLarge)
                }
                is Block.Task -> Row(
                    Modifier.padding(start = (block.depth * 20).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = block.checked, onCheckedChange = { onToggleTask(block.line) })
                    Text(
                        inline(block.text),
                        style = type.bodyLarge.copy(
                            textDecoration = if (block.checked) TextDecoration.LineThrough else null,
                            color = if (block.checked) colors.onSurfaceVariant else colors.onSurface,
                        ),
                    )
                }
                is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(colors.primary.copy(alpha = 0.6f)),
                    )
                    Text(
                        inline(block.text),
                        style = type.bodyLarge.copy(fontStyle = FontStyle.Italic, color = colors.onSurfaceVariant),
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
                is Block.Code -> Text(
                    block.text,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = type.bodyMedium.fontSize),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(codeBackground, RoundedCornerShape(8.dp))
                        .padding(12.dp),
                )
                Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun ListRow(depth: Int, marker: String, content: @Composable () -> Unit) {
    Row(Modifier.padding(start = (depth * 20 + 8).dp)) {
        Text(
            marker,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.widthIn(min = 20.dp),
        )
        content()
    }
}

private fun styled(text: String, codeBackground: Color, linkColor: Color): AnnotatedString = buildAnnotatedString {
    for (span in Markdown.Inline.parse(text)) {
        when (span) {
            is Span.Plain -> append(span.text)
            is Span.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(styled(span.text, codeBackground, linkColor)) }
            is Span.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(styled(span.text, codeBackground, linkColor)) }
            is Span.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(span.text) }
            is Span.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                append(span.text)
            }
            // Only web, mail and phone links open; anything else (intent:, javascript:, file:) stays text.
            is Span.Link -> if (!isSafeLink(span.url)) append(span.text) else withLink(
                LinkAnnotation.Url(
                    span.url,
                    TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                ),
            ) { append(span.text) }
        }
    }
}

private val SAFE_SCHEMES = setOf("http", "https", "mailto", "tel")

internal fun isSafeLink(url: String) = url.substringBefore(':', "").lowercase() in SAFE_SCHEMES
