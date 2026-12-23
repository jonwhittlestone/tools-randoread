package app.randoread.ui

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/** The app's colours come from the web app's static/style.css (design doc D6): this fails if they drift. */
class PaletteTest {
    private val css = File(System.getProperty("static.dir"), "style.css").readText()
    private val root = Regex("""(?s):root\s*\{(.*?)\}""").find(css)!!.groupValues[1]
    private val vars = Regex("""--([a-z0-9-]+):\s*#([0-9a-fA-F]{3,6})\s*;""").findAll(root)
        .associate { it.groupValues[1] to expand(it.groupValues[2]) }

    private fun expand(hex: String) = (if (hex.length == 3) hex.map { "$it$it" }.joinToString("") else hex).lowercase()

    @Test fun `every css colour is in the palette, with the same value`() {
        assertThat(vars).isNotEmpty()
        assertThat(Palette.css.mapValues { "%06x".format(it.value and 0xFFFFFF) }).isEqualTo(vars)
    }

    @Test fun `heading colours are h1 to h6 in order`() {
        assertThat(Palette.headings.map { "%06x".format(it and 0xFFFFFF) })
            .containsExactly(vars["h1"], vars["h2"], vars["h3"], vars["h4"], vars["h5"], vars["h6"]).inOrder()
    }
}
