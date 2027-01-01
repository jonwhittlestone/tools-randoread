package app.randoread.render

import app.randoread.render.Block.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Turns the HTML the Go server renders (internal/markdown) into [Block]s the
 * app draws natively. [baseUrl] resolves relative links such as `api/asset?…`,
 * as the web app's `<base href>` does.
 */
object HtmlBlocks {
    fun parse(html: String, baseUrl: String): List<Block> {
        val body = Jsoup.parseBodyFragment(html, baseUrl).body()
        return body.children().flatMap(::block)
    }

    private fun block(el: Element): List<Block> = when (el.tagName()) {
        "h1", "h2", "h3", "h4", "h5", "h6" -> listOf(Heading(el.tagName()[1].digitToInt(), spans(el)))
        "p" -> paragraph(el)
        "ul", "ol" -> listItems(el, depth = 0)
        "table" -> listOf(table(el))
        "blockquote" -> listOf(Quote(spans(el)))
        "pre" -> listOf(code(el))
        "hr" -> listOf(Rule)
        "div" -> when {
            el.hasClass("video-embed") -> listOf(video(el))
            el.hasClass("youtube-embed") -> listOf(youTube(el))
            else -> listOf(unknown(el))
        }
        else -> listOf(unknown(el))
    }

    private fun paragraph(p: Element): List<Block> {
        p.selectFirst("object[type=application/pdf]")?.let { pdf ->
            // The label is the fallback link's text, without the 📄 that precedes it.
            return listOf(Embed(Embed.Kind.PDF, pdf.absUrl("data"), pdf.selectFirst("a")?.text() ?: pdf.text()))
        }
        val images = p.select("img")
        if (images.isNotEmpty() && p.text().isBlank()) return images.map { Image(it.absUrl("src"), it.attr("alt")) }
        return listOf(Paragraph(spans(p)))
    }

    private fun listItems(list: Element, depth: Int): List<Block> {
        val ordered = list.tagName() == "ol"
        val start = list.attr("start").toIntOrNull() ?: 1
        return list.children().filter { it.tagName() == "li" }.flatMapIndexed { i, li ->
            val box = li.children().firstOrNull { it.tagName() == "input" && it.attr("type") == "checkbox" }
            val own = li.childNodes().filterNot { it is Element && (it.tagName() in setOf("ul", "ol") || it == box) }
            val item = ListItem(
                depth = depth,
                spans = spans(own),
                number = if (ordered) start + i else null,
                checked = box?.hasAttr("checked"),
                taskIndex = box?.attr("data-task-index")?.toIntOrNull(),
                taskKey = box?.attr("data-task-key")?.ifEmpty { null },
            )
            // A photo in the item (oh-two writes one under each entry, 05.13) follows it as an image.
            val images = own.filterIsInstance<Element>().flatMap { if (it.tagName() == "img") listOf(it) else it.select("img") }
                .map { Image(it.absUrl("src"), it.attr("alt")) }
            listOf(item) + images + li.children().filter { it.tagName() in setOf("ul", "ol") }.flatMap { listItems(it, depth + 1) }
        }
    }

    private fun table(t: Element): Table {
        val header = t.select("thead th").map(::spans)
        val rows = t.select("tbody tr").map { tr ->
            tr.select("td").map { td ->
                val box = td.selectFirst("input[type=checkbox]")
                Cell(spans(td), box?.hasAttr("checked"), box?.attr("data-checkbox-index")?.toIntOrNull())
            }
        }
        return Table(header, rows)
    }

    private fun code(pre: Element): Code {
        val code = pre.selectFirst("code") ?: pre
        val language = code.classNames().firstOrNull { it.startsWith("language-") }?.removePrefix("language-")
        return Code(code.wholeText().trimEnd('\n'), language)
    }

    private fun video(div: Element): Embed {
        val source = div.selectFirst("video source")
        return Embed(Embed.Kind.VIDEO, source?.absUrl("src").orEmpty(), div.selectFirst("video a")?.text().orEmpty())
    }

    private fun youTube(div: Element) = YouTube(
        url = div.selectFirst("a.youtube-embed-link")?.absUrl("href").orEmpty(),
        thumbnail = div.selectFirst("img")?.absUrl("src").orEmpty(),
    )

    private fun unknown(el: Element) = Unknown(el.outerHtml(), el.text())

    // --- Inline text -------------------------------------------------------

    private fun spans(el: Element): List<Span> = spans(el.childNodes())

    /** Styled runs, whitespace collapsed as a browser would, adjacent equal styles merged. */
    private fun spans(nodes: List<Node>): List<Span> {
        val out = mutableListOf<Span>()
        nodes.forEach { collect(it, Span(""), out) }
        return tidy(out)
    }

    private fun collect(node: Node, style: Span, out: MutableList<Span>) {
        when (node) {
            is TextNode -> out += style.copy(text = node.wholeText.replace(WHITESPACE, " "))
            is Element -> {
                val inner = when (node.tagName()) {
                    "strong", "b" -> style.copy(bold = true)
                    "em", "i" -> style.copy(italic = true)
                    "code" -> style.copy(code = true)
                    "a" -> style.copy(href = node.absUrl("href").ifEmpty { null })
                    "br" -> { out += style.copy(text = "\n"); return }
                    "input" -> return
                    else -> style
                }
                // Paragraphs inside a quote or a list item are separate lines.
                if (node.tagName() == "p" && out.isNotEmpty()) out += style.copy(text = "\n")
                node.childNodes().forEach { collect(it, inner, out) }
            }
        }
    }

    private fun tidy(raw: List<Span>): List<Span> {
        val merged = mutableListOf<Span>()
        for (span in raw) {
            val last = merged.lastOrNull()
            // A space after a space (across style boundaries) collapses, as in HTML.
            val text = if (last != null && last.text.endsWith(" ") && span.text.startsWith(" ")) span.text.trimStart(' ') else span.text
            if (text.isEmpty()) continue
            if (last != null && last.copy(text = "") == span.copy(text = "")) merged[merged.lastIndex] = last.copy(text = last.text + text)
            else merged += span.copy(text = text)
        }
        // Trim the block's leading and trailing whitespace.
        if (merged.isNotEmpty()) merged[0] = merged[0].copy(text = merged[0].text.trimStart())
        if (merged.isNotEmpty()) merged[merged.lastIndex] = merged.last().copy(text = merged.last().text.trimEnd())
        return merged.filter { it.text.isNotEmpty() }
    }

    private val WHITESPACE = Regex("[ \\t\\r\\n]+")
}
