package app.randoread.render

import app.randoread.render.Block.*
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Same rules as static/foldable-headings.js (design doc 05.02.03, 05.04, 05.07). */
class FoldingTest {
    private fun h(level: Int, name: String) = Heading(level, listOf(Span(name)))
    private fun p(name: String) = Paragraph(listOf(Span(name)))

    //  0 intro   1 ## A   2 a   3 ### A1   4 a1   5 ## B   6 b
    private val note = listOf(p("intro"), h(2, "A"), p("a"), h(3, "A1"), p("a1"), h(2, "B"), p("b"))

    private fun names(blocks: List<Block>) = blocks.map {
        when (it) { is Heading -> it.spans[0].text; is Paragraph -> it.spans[0].text; else -> "?" }
    }

    @Test fun `nothing folded shows everything`() {
        assertThat(names(Folding().visible(note))).containsExactly("intro", "A", "a", "A1", "a1", "B", "b").inOrder()
    }

    @Test fun `a folded heading hides up to the next heading of its level`() {
        val folding = Folding().toggle(1)
        assertThat(names(folding.visible(note))).containsExactly("intro", "A", "B", "b").inOrder()
    }

    @Test fun `a folded sub-heading keeps its siblings`() {
        val folding = Folding().toggle(3)
        assertThat(names(folding.visible(note))).containsExactly("intro", "A", "a", "A1", "B", "b").inOrder()
    }

    @Test fun `toggling twice unfolds`() {
        assertThat(Folding().toggle(1).toggle(1).isFolded(1)).isFalse()
    }

    @Test fun `visible keeps each block's index so taps map back to the note`() {
        assertThat(Folding().toggle(1).visibleIndices(note)).containsExactly(0, 1, 5, 6).inOrder()
    }

    @Test fun `fold all folds every heading of a level`() {
        val folding = Folding.allFolded(note, level = 2)
        assertThat(names(folding.visible(note))).containsExactly("intro", "A", "B").inOrder()
        assertThat(folding.anyExpanded(note, 2)).isFalse()
    }

    @Test fun `toggle all folds everything if any section is open`() {
        val folding = Folding().toggle(5).toggleAll(note, level = 2)
        assertThat(folding.isFolded(1)).isTrue()
        assertThat(folding.isFolded(5)).isTrue()
    }

    @Test fun `toggle all unfolds when every section is already folded`() {
        val folding = Folding.allFolded(note, 2).toggleAll(note, 2)
        assertThat(folding.anyExpanded(note, 2)).isTrue()
        assertThat(names(folding.visible(note))).containsExactly("intro", "A", "a", "A1", "a1", "B", "b").inOrder()
    }

    @Test fun `a note without that level has nothing to toggle`() {
        val flat = listOf(p("x"), h(3, "only h3"))
        assertThat(Folding().toggleAll(flat, 2)).isEqualTo(Folding())
    }
}

/** After an oh-two apply, only the section that changed is open (static/journal.js revealSectionAfterReload). */
class RevealTest {
    private fun h(level: Int, name: String) = Heading(level, listOf(Span(name)))
    private fun p(name: String) = Paragraph(listOf(Span(name)))

    //  0 ## 🙏Gratitudes  1 g  2 ## 🗨 Log  3 ### Vent  4 v  5 ## 📌 etc.  6 e
    private val note = listOf(h(2, "🙏Gratitudes"), p("g"), h(2, "🗨 Log"), h(3, "Vent"), p("v"), h(2, "📌 etc."), p("e"))

    @Test fun `the target ## stays open, every other ## folds`() {
        val (folding, scrollTo) = Folding.revealOnly(note, "## 🙏Gratitudes")
        assertThat(folding.isFolded(0)).isFalse()
        assertThat(folding.isFolded(2)).isTrue()
        assertThat(folding.isFolded(5)).isTrue()
        assertThat(scrollTo).isEqualTo(0)
    }

    @Test fun `a ### target keeps its parent ## open`() {
        val (folding, scrollTo) = Folding.revealOnly(note, "### Vent")
        assertThat(folding.isFolded(2)).isFalse()
        assertThat(folding.isFolded(0)).isTrue()
        assertThat(scrollTo).isEqualTo(2)
    }

    @Test fun `an unknown heading leaves Daily's usual all-folded state`() {
        val (folding, scrollTo) = Folding.revealOnly(note, "## Nope")
        assertThat(folding).isEqualTo(Folding.allFolded(note, 2))
        assertThat(scrollTo).isNull()
    }
}
