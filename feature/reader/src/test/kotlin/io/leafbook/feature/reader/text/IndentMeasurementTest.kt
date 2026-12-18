package io.leafbook.feature.reader.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * What a first-line indent does to the offsets of a measured paragraph.
 *
 * The reader keeps the position of a word as an offset into the chapter's text, and the band
 * under that word is drawn from the measured paragraph. If the indent moved the offsets without
 * the layout saying so, the band would land on the wrong words.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IndentMeasurementTest {
    @get:Rule
    val compose = createComposeRule()

    private var result: TextLayoutResult? = null

    @Composable
    private fun Probe() {
        val measurer = rememberTextMeasurer()
        result = measurer.measure(
            text = "在网络泡沫破裂之前，无论谁嘲讽新经济的潜力，都是无可救药的抵制使用",
            style = TextStyle(fontSize = 20.sp, textIndent = TextIndent(firstLine = 2.em)),
            constraints = Constraints(maxWidth = 200),
        )
    }

    @Test
    fun theIndentIsMeasured() {
        compose.setContent { Probe() }
        val r = result!!
        assertTrue("the paragraph has more than one line", r.lineCount > 1)
        val first = r.getHorizontalPosition(0, true)
        val second = r.getHorizontalPosition(r.getLineStart(1), true)
        assertTrue("the first line is not indented: $first", first > 0f)
        assertTrue("the second line is indented as well: $second", second < first)
    }
}
