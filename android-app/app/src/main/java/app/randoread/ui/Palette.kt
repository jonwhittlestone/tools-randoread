package app.randoread.ui

/**
 * The Dark Moss palette of the web app's static/style.css `:root`, as ARGB.
 * PaletteTest fails if this drifts from the CSS (design doc 05.09.04, D6).
 */
object Palette {
    const val bgPrimary = 0xFF161B22
    const val bgSecondary = 0xFF0D1117
    const val textNormal = 0xFFDEDEDE
    const val textMuted = 0xFFBBBBBB
    const val accent = 0xFF4C78CC
    const val accentHover = 0xFF5082DF
    const val cyan = 0xFF0FB3FF
    const val blockquote = 0xFF42ACCD
    const val border = 0xFF424958
    const val h1 = 0xFF289AFF
    const val h2 = 0xFF00F56A
    const val h3 = 0xFF0AF7FF
    const val h4 = 0xFFF9F871
    const val h5 = 0xFFFF5757
    const val h6 = 0xFFFF3CD5

    val headings = listOf(h1, h2, h3, h4, h5, h6)

    /** Keyed by the CSS custom property name, for the drift test. */
    val css = mapOf(
        "bg-primary" to bgPrimary, "bg-secondary" to bgSecondary,
        "text-normal" to textNormal, "text-muted" to textMuted,
        "accent" to accent, "accent-hover" to accentHover,
        "cyan" to cyan, "blockquote" to blockquote, "border" to border,
        "h1" to h1, "h2" to h2, "h3" to h3, "h4" to h4, "h5" to h5, "h6" to h6,
    )
}
