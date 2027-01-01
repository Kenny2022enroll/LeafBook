package io.leafbook.app

import org.junit.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * What the release build has to keep.
 *
 * The release build is minified. The names of the enum constants are written down - into the
 * database, into the sync documents, into the answers the web reader gives - and a build that
 * shortens them writes a name the next build cannot read back: a book stored as "EPUB" by one
 * build comes back as plain text by the next, and cannot be opened.
 *
 * The rule that keeps the names is in the release rules. This test is here so that nobody
 * takes it away without noticing.
 */
class ReleaseBuildContractTest {
    @Test
    fun theReleaseRulesKeepTheNamesOfTheEnumConstants() {
        val rules = releaseRules()

        assertTrue(
            rules.contains("enum io.leafbook.**"),
            "the release rules have to keep the enum constants of the app",
        )
        assertTrue(
            rules.contains("public static ** *;"),
            "the release rules have to keep the names of the enum constants, not only values() and valueOf()",
        )
    }

    /** The rules of the release build, wherever the test happens to run from. */
    private fun releaseRules(): String {
        val candidates = listOf(File("proguard-rules.pro"), File("app/proguard-rules.pro"))
        val file = candidates.firstOrNull { it.isFile }
            ?: error("the release rules are missing: " + candidates.joinToString())
        return file.readText()
    }
}
