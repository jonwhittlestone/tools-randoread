package app.randoread

import java.io.File

/** Reads a shared API fixture from the repo's test/fixtures/api/ (design doc D6). */
object Fixtures {
    private val dir = File(System.getProperty("fixtures.dir") ?: error("fixtures.dir not set (see app/build.gradle.kts)"))
    fun read(name: String): String = File(dir, name).readText()
}
