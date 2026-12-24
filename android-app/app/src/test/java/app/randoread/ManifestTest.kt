package app.randoread

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/** The activity handles rotation itself, so the video keeps playing (design doc 05.15, D46). */
class ManifestTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test fun mainActivityHandlesRotationItself() {
        val changes = Regex("""android:configChanges="([^"]*)"""").find(manifest)?.groupValues?.get(1).orEmpty().split("|")
        assertThat(changes).containsAtLeast("orientation", "screenSize", "screenLayout", "smallestScreenSize")
    }
}
