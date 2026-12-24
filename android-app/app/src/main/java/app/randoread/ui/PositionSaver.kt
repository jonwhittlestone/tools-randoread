package app.randoread.ui

/** Decides when the play position is saved (design doc 05.16.02, D51). Stub. */
class PositionSaver(private val now: () -> Long, private val save: (Long) -> Unit) {
    fun tick(positionMs: Long, playing: Boolean) {}
    fun paused(positionMs: Long, ended: Boolean) {}
}

/** The poster's play label: "▶", or "▶ 12:37" with a saved position (D52). */
fun resumeLabel(seconds: Int): String = ""
