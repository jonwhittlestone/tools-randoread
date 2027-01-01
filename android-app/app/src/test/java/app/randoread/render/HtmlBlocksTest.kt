package app.randoread.render

import app.randoread.Fixtures
import app.randoread.render.Block.*
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Parses the Go renderer's real output (test/fixtures/api/kitchen-sink.html, kept current by a Go golden test). */
class HtmlBlocksTest {
    private val base = "https://howapped.zapto.org/randoread/"
    private val blocks = HtmlBlocks.parse(Fixtures.read("kitchen-sink.html"), base)

    private inline fun <reified T : Block> all() = blocks.filterIsInstance<T>()
    private fun text(spans: List<Span>) = spans.joinToString("") { it.text }

    @Test fun `headings keep their level and text, in order`() {
        assertThat(all<Heading>().map { it.level to text(it.spans) }).containsExactly(
            1 to "A synthetic clipped article",
            1 to "Heading one",
            2 to "Gratitudes",
            3 to "Todo",
            4 to "Table",
            2 to "Last section",
        ).inOrder()
    }

    @Test fun `inline styles and links become spans`() {
        val p = all<Paragraph>().first { text(it.spans).startsWith("A paragraph") }
        assertThat(p.spans.first { it.text == "bold" }.bold).isTrue()
        assertThat(p.spans.first { it.text == "italic" }.italic).isTrue()
        assertThat(p.spans.first { it.text == "inline code" }.code).isTrue()
        assertThat(p.spans.first { it.text == "link" }.href).isEqualTo("https://example.com/page")
        assertThat(p.spans.first { it.text == "https://example.org/bare" }.href).isEqualTo("https://example.org/bare")
    }

    @Test fun `the clipper header is a paragraph of two links`() {
        val first = blocks.first() as Paragraph
        assertThat(text(first.spans)).isEqualTo("🔗 View original | example.com")
        assertThat(first.spans.mapNotNull { it.href }.distinct()).containsExactly("https://example.com/articles/synthetic")
    }

    @Test fun `bullets keep their nesting depth`() {
        val items = all<ListItem>().filter { it.number == null && it.checked == null }
        assertThat(items.map { it.depth to text(it.spans) }).containsExactly(
            0 to "first bullet",
            0 to "second bullet with emphasis",
            1 to "nested bullet",
        ).inOrder()
    }

    @Test fun `numbered items carry their number`() {
        assertThat(all<ListItem>().filter { it.number != null }.map { it.number to text(it.spans) })
            .containsExactly(1 to "first numbered", 2 to "second numbered").inOrder()
    }

    @Test fun `task items carry the server's number and key for ticking (05_18)`() {
        assertThat(all<ListItem>().filter { it.checked != null }.map { it.taskIndex to it.taskKey })
            .containsExactly(0 to "b07a1ec2", 1 to "70935a47").inOrder()
    }

    @Test fun `task items carry checked state`() {
        assertThat(all<ListItem>().filter { it.checked != null }.map { it.checked to text(it.spans).trim() })
            .containsExactly(false to "an open task", true to "a done task").inOrder()
    }

    @Test fun `tables keep header, rows and cell checkboxes`() {
        val table = all<Table>().single()
        assertThat(table.header.map(::text)).containsExactly("Done", "Item").inOrder()
        assertThat(table.rows.map { row -> row.map { it.checked } }).containsExactly(listOf(false, null), listOf(true, null)).inOrder()
        assertThat(table.rows.map { text(it[1].spans) }).containsExactly("open row", "ticked row").inOrder()
    }

    @Test fun `quotes, code and rules`() {
        // A soft line break shows as a space, as in the browser.
        assertThat(text(all<Quote>().single().spans)).isEqualTo("A quoted line that continues.")
        val code = all<Code>().single()
        assertThat(code.text).isEqualTo("fmt.Println(\"code block\")")
        assertThat(code.language).isEqualTo("go")
        assertThat(all<Rule>()).hasSize(1)
    }

    @Test fun `images resolve relative asset URLs against the base`() {
        assertThat(all<Image>().map { it.url }).containsExactly(
            base + "api/asset?path=%2Fv%2Fassets%2Fphoto.png&token=tok",
            "https://example.com/remote.png",
        ).inOrder()
    }

    @Test fun `PDFs and videos become openable embeds`() {
        assertThat(all<Embed>().map { it.kind to it.label }).containsExactly(
            Embed.Kind.PDF to "scan.pdf",
            Embed.Kind.VIDEO to "clip.mp4",
        ).inOrder()
        assertThat(all<Embed>().first().url).isEqualTo(base + "api/asset?path=%2Fv%2Fassets%2Fscan.pdf&token=tok")
    }

    @Test fun `YouTube embeds keep the video and its thumbnail`() {
        val yt = all<YouTube>().single()
        assertThat(yt.url).isEqualTo("https://youtu.be/dQw4w9WgXcQ")
        assertThat(yt.thumbnail).isEqualTo("https://img.youtube.com/vi/dQw4w9WgXcQ/hqdefault.jpg")
    }

    @Test fun `wikilinks are plain text, as on the web`() {
        assertThat(all<Paragraph>().map { text(it.spans) }).contains("Another note and an alias.")
    }

    @Test fun `nothing in the note is dropped silently`() {
        assertThat(blocks.filterIsInstance<Unknown>()).isEmpty()
        assertThat(blocks.last()).isEqualTo(Paragraph(listOf(Span("Final paragraph."))))
    }

    @Test fun `markup the parser does not know is kept, not lost`() {
        val parsed = HtmlBlocks.parse("<details><summary>s</summary>x</details>", base)
        assertThat(parsed.single()).isInstanceOf(Unknown::class.java)
    }

    @Test fun `table-cell checkboxes keep the number the server ticks them by`() {
        val note = HtmlBlocks.parse(Fixtures.read("watching-note.json").let {
            kotlinx.serialization.json.Json.parseToJsonElement(it).let { e -> (e as kotlinx.serialization.json.JsonObject)["html"]!!.toString().let { q -> kotlinx.serialization.json.Json.decodeFromString<String>(q) } }
        }, base)
        val cells = note.filterIsInstance<Block.Table>().single().rows.map { it[1] }
        assertThat(cells.map { it.checked to it.checkboxIndex }).containsExactly(false to 0, true to 1).inOrder()
    }

    // 05.13: oh-two writes each photo inside its list item, as journal_apply.go does.
    @Test fun `a photo inside a list item follows the item as an image`() {
        val html = "<ul>\n<li><code>12:42</code>: Last Dec\n<img src=\"api/asset?path=%2Fa.jpg\" alt=\"assets/randoread/a.jpg\"></li>\n<li>next</li>\n</ul>"
        val parsed = HtmlBlocks.parse(html, base)
        assertThat(parsed).hasSize(3)
        assertThat(text((parsed[0] as ListItem).spans).trim()).isEqualTo("12:42: Last Dec")
        assertThat(parsed[1]).isEqualTo(Image("${base}api/asset?path=%2Fa.jpg", "assets/randoread/a.jpg"))
        assertThat(text((parsed[2] as ListItem).spans)).isEqualTo("next")
    }
}
