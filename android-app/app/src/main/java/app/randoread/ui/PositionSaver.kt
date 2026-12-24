package app.randoread.ui

/**
 * Decides when the play position is saved (design doc 05.16.02, D51): at most
 * every 10 s while playing, and whenever it pauses (which also covers leaving
 * the app). A video that ended saves 0, so next time starts from the beginning.
 */
class PositionSaver(private val now: () -> Long, private val save: (seconds: Long) -> Unit) {
    private var lastSave: Long? = null

    fun tick(positionMs: Long, playing: Boolean) {
        if (!playing) return
        val last = lastSave
        if (last != null && now() - last < SAVE_EVERY_MS) return
        lastSave = now()
        save(positionMs / 1000)
    }

    fun paused(positionMs: Long, ended: Boolean) {
        lastSave = now()
        save(if (ended) 0 else positionMs / 1000)
    }

    private companion object { const val SAVE_EVERY_MS = 10_000L }
}

/** The poster's play label: "▶", or "▶ 12:37" with a saved position (D52). */
fun resumeLabel(seconds: Int): String {
    if (seconds <= 0) return "▶"
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) "▶ %d:%02d:%02d".format(h, m, s) else "▶ %d:%02d".format(m, s)
}
