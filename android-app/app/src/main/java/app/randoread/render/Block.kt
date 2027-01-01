package app.randoread.render

/** A run of text with one style. A paragraph is a list of these. */
data class Span(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val href: String? = null,
)

/**
 * One block of a rendered note (design doc 05.09.04, D2). Sealed, so the UI's
 * `when` has to draw every kind: a new kind here won't compile until it does.
 */
sealed interface Block {
    data class Heading(val level: Int, val spans: List<Span>) : Block
    data class Paragraph(val spans: List<Span>) : Block
    /** [number] is set for numbered lists; [checked] for task items (`- [ ]`). */
    data class ListItem(
        val depth: Int, val spans: List<Span>, val number: Int? = null, val checked: Boolean? = null,
        /** For a task item: the server's number and key for the box, so it can be ticked (05.18). */
        val taskIndex: Int? = null, val taskKey: String? = null,
    ) : Block
    data class Table(val header: List<List<Span>>, val rows: List<List<Cell>>) : Block
    /** [checkboxIndex] numbers a table-cell box as the server does, for ticking it (Watching notes, 05.09.06). */
    data class Cell(val spans: List<Span>, val checked: Boolean? = null, val checkboxIndex: Int? = null)
    data class Quote(val spans: List<Span>) : Block
    data class Code(val text: String, val language: String?) : Block
    data object Rule : Block
    data class Image(val url: String, val alt: String) : Block
    /** A PDF or video the app opens elsewhere (browser / player) rather than inline. */
    data class Embed(val kind: Kind, val url: String, val label: String) : Block {
        enum class Kind { PDF, VIDEO }
    }
    data class YouTube(val url: String, val thumbnail: String) : Block
    /** Markup the parser doesn't understand yet: kept (shown as text) rather than dropped. */
    data class Unknown(val html: String, val text: String) : Block
}
