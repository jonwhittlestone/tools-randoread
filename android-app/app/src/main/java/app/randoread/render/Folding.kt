package app.randoread.render

import app.randoread.render.Block.Heading

/**
 * Which headings are folded, by block index. Immutable: every change returns a
 * new value, so Compose sees it as new state. The rules match
 * static/foldable-headings.js: a folded heading hides everything up to the next
 * heading of the same or a higher level, so a folded ## takes its ###s with it.
 */
data class Folding(val folded: Set<Int> = emptySet()) {

    fun isFolded(index: Int) = index in folded

    fun toggle(index: Int) = Folding(if (index in folded) folded - index else folded + index)

    /** Indices of the blocks to draw. */
    fun visibleIndices(blocks: List<Block>): List<Int> {
        val shown = mutableListOf<Int>()
        var hideUntilLevel: Int? = null // inside a folded section of this level
        blocks.forEachIndexed { i, block ->
            val level = (block as? Heading)?.level
            if (hideUntilLevel != null && level != null && level <= hideUntilLevel!!) hideUntilLevel = null
            if (hideUntilLevel != null) return@forEachIndexed
            shown += i
            if (level != null && i in folded) hideUntilLevel = level
        }
        return shown
    }

    fun visible(blocks: List<Block>): List<Block> = visibleIndices(blocks).map(blocks::get)

    fun anyExpanded(blocks: List<Block>, level: Int) = headings(blocks, level).any { it !in folded }

    /** Tapping the Daily title: if any section of [level] is open, fold them all; otherwise open them all. */
    fun toggleAll(blocks: List<Block>, level: Int): Folding {
        val targets = headings(blocks, level)
        if (targets.isEmpty()) return this
        return if (anyExpanded(blocks, level)) Folding(folded + targets) else Folding(folded - targets.toSet())
    }

    companion object {
        /** The Daily note opens with every ## collapsed (design doc 05.07). */
        fun allFolded(blocks: List<Block>, level: Int) = Folding(headings(blocks, level).toSet())

        /**
         * After an oh-two apply: every ## (and #) folded except the one the new
         * line landed under, plus the index to scroll to. [headingMarkdown] is
         * NanoClaw's heading, e.g. "### Vent"; a ### keeps its parent ## open.
         * Unknown headings fall back to Daily's usual all-folded state.
         */
        fun revealOnly(blocks: List<Block>, headingMarkdown: String): Pair<Folding, Int?> {
            val target = headingMarkdown.replace(Regex("^#+\\s*"), "").trim()
            val hit = blocks.indexOfFirst { it is Heading && it.spans.joinToString("") { s -> s.text }.trim() == target }
            if (hit < 0) return allFolded(blocks, 2) to null
            val keep = (hit downTo 0).firstOrNull { ((blocks[it] as? Heading)?.level ?: 99) <= 2 } ?: hit
            val topLevel = blocks.indices.filter { ((blocks[it] as? Heading)?.level ?: 99) <= 2 }
            return Folding((topLevel - keep).toSet()) to keep
        }

        private fun headings(blocks: List<Block>, level: Int) =
            blocks.indices.filter { (blocks[it] as? Heading)?.level == level }
    }
}
