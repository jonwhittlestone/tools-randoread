package app.randoread.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.randoread.render.Block
import app.randoread.render.Block.*
import app.randoread.render.Span
import coil3.compose.AsyncImage

private val bodySize = 16.sp
private val headingSizes = listOf(26.sp, 22.sp, 19.sp, 17.sp, 16.sp, 15.sp)

/**
 * Draws one [Block]. Sealed: a new block kind won't compile until it's drawn here.
 * [onTick], when given, makes numbered table-cell boxes tappable (the Watching notes pane).
 */
@Composable
fun BlockView(
    block: Block, folded: Boolean, onHeadingTap: () -> Unit, onTick: ((index: Int, checked: Boolean) -> Unit)? = null,
    onTaskTick: ((checked: Boolean) -> Unit)? = null,
) {
    val uri = LocalUriHandler.current
    when (block) {
        is Heading -> Row(
            Modifier.fillMaxWidth().clickable(onClick = onHeadingTap).padding(top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Top, // the arrow stays on the first line of a long heading
        ) {
            val colour = c(Palette.headings[block.level - 1])
            Text(if (folded) "▸ " else "▾ ", color = colour, fontSize = headingSizes[block.level - 1])
            Text(annotated(block.spans), color = colour, fontSize = headingSizes[block.level - 1], fontWeight = FontWeight.Bold)
        }
        is Paragraph -> Body(block.spans, Modifier.padding(vertical = 6.dp))
        is ListItem -> Row(
            // A server-numbered task item ticks when tapped, where the caller can save it (Daily, 05.18).
            (if (onTaskTick != null && block.checked != null && block.taskIndex != null) {
                Modifier.fillMaxWidth().clickable(onClickLabel = if (block.checked) "Untick" else "Tick") { onTaskTick(!block.checked) }
            } else Modifier).padding(start = (8 + 18 * block.depth).dp, top = 2.dp, bottom = 2.dp),
        ) {
            val marker = when {
                block.checked == true -> "☑"
                block.checked == false -> "☐"
                block.number != null -> "${block.number}."
                else -> "•"
            }
            Text(marker, Modifier.widthIn(min = 22.dp), color = c(Palette.textMuted), fontSize = bodySize)
            Body(block.spans)
        }
        is Table -> TableView(block, onTick)
        is Quote -> Row(Modifier.padding(vertical = 6.dp).height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(c(Palette.blockquote)))
            Body(block.spans, Modifier.padding(start = 12.dp))
        }
        is Code -> Box(
            Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(6.dp))
                .background(c(Palette.bgPrimary)).horizontalScroll(rememberScrollState()).padding(12.dp),
        ) { Text(block.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = c(Palette.textNormal)) }
        Rule -> HorizontalDivider(Modifier.padding(vertical = 12.dp), color = c(Palette.border))
        is Image -> {
            // Tap to open it full screen and zoom (05.17, D55).
            val viewer = remember { ImageViewer() }
            AsyncImage(
                model = block.url,
                contentDescription = block.alt,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(4.dp))
                    .clickable(onClickLabel = "View full screen") { viewer.show(block.url, block.alt) },
            )
            ImageViewerDialog(viewer)
        }
        is Embed -> Text(
            (if (block.kind == Embed.Kind.PDF) "📄 " else "🎬 ") + block.label,
            Modifier.fillMaxWidth().clickable { uri.openUri(block.url) }.padding(vertical = 10.dp),
            color = c(Palette.cyan), fontSize = bodySize,
        )
        is YouTube -> Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { uri.openUri(block.url) }) {
            AsyncImage(block.thumbnail, "YouTube video thumbnail", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
            Text("▶", Modifier.align(Alignment.Center), color = c(Palette.textNormal), fontSize = 40.sp)
        }
        is Unknown -> Text(block.text, Modifier.padding(vertical = 6.dp), color = c(Palette.textMuted), fontSize = bodySize)
    }
}

@Composable
private fun Body(spans: List<Span>, modifier: Modifier = Modifier) =
    Text(annotated(spans), modifier, color = c(Palette.textNormal), fontSize = bodySize, lineHeight = 24.sp)

@Composable
private fun TableView(table: Table, onTick: ((Int, Boolean) -> Unit)?) {
    // Columns as wide as their widest cell; the table scrolls sideways if it's wider than the screen.
    Box(Modifier.padding(vertical = 6.dp).horizontalScroll(rememberScrollState())) {
        Column(Modifier.border(1.dp, c(Palette.border))) {
            val cells = listOf(table.header.map { Cell(it) }) + table.rows
            cells.forEachIndexed { r, row ->
                Row(Modifier.height(IntrinsicSize.Min)) {
                    row.forEach { cell ->
                        val text = (when (cell.checked) { true -> "☑ "; false -> "☐ "; null -> "" }) + plain(cell.spans)
                        val index = cell.checkboxIndex
                        val tap = if (onTick != null && index != null && cell.checked != null) {
                            Modifier.clickable { onTick(index, !cell.checked) }
                        } else Modifier
                        Text(
                            text,
                            Modifier.width(IntrinsicSize.Max).widthIn(min = 64.dp, max = 260.dp).fillMaxHeight()
                                .border(0.5.dp, c(Palette.border)).then(tap).padding(8.dp),
                            color = c(Palette.textNormal), fontSize = 14.sp,
                            fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

private fun plain(spans: List<Span>) = spans.joinToString("") { it.text }

/** Spans as styled text; links open in the browser (Compose's default for LinkAnnotation.Url). */
fun annotated(spans: List<Span>): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        val style = SpanStyle(
            fontWeight = if (span.bold) FontWeight.Bold else null,
            fontStyle = if (span.italic) FontStyle.Italic else null,
            fontFamily = if (span.code) FontFamily.Monospace else null,
            background = if (span.code) c(Palette.bgPrimary) else androidx.compose.ui.graphics.Color.Unspecified,
        )
        if (span.href != null) {
            withLink(LinkAnnotation.Url(span.href, TextLinkStyles(SpanStyle(color = c(Palette.cyan))))) {
                withStyle(style) { append(span.text) }
            }
        } else {
            withStyle(style) { append(span.text) }
        }
    }
}
