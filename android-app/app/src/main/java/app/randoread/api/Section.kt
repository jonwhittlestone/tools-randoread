package app.randoread.api

/** The note sections of the toolbar, as in the web app's pills and `#hash` names. */
enum class Section(val endpoint: String, val label: String, val key: String) {
    DAILY("api/daily", "Daily 📅", "daily"),
    RANDO("api/rando", "Rando ♻", "rando"),
    RANDO_CLIPPED("api/rando-clipped", "Rando Clipped 🎠", "rando-clipped"),
    CLIPPED("api/clipped", "Most Recently Clipped ✂️", "clipped");

    companion object {
        fun fromKey(key: String?): Section? = entries.firstOrNull { it.key == key }
    }
}
