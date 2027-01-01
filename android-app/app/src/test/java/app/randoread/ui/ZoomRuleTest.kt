package app.randoread.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Zooming a note image full screen (design doc 05.17, D56). */
class ZoomRuleTest {
    // A 1000×500 screen showing a picture fitted to 1000×400.
    private val rule = ZoomRule(viewW = 1000f, viewH = 500f, contentW = 1000f, contentH = 400f)

    @Test fun startsFittedAndCentred() {
        assertThat(Zoom()).isEqualTo(Zoom(scale = 1f, x = 0f, y = 0f))
    }

    @Test fun scaleStaysBetweenOneAndFive() {
        assertThat(rule.gesture(Zoom(), cx = 500f, cy = 250f, panX = 0f, panY = 0f, factor = 20f).scale).isEqualTo(5f)
        assertThat(rule.gesture(Zoom(), cx = 500f, cy = 250f, panX = 0f, panY = 0f, factor = 0.2f).scale).isEqualTo(1f)
    }

    @Test fun noPanWhenFitted() {
        assertThat(rule.gesture(Zoom(), cx = 500f, cy = 250f, panX = 300f, panY = 300f, factor = 1f)).isEqualTo(Zoom())
    }

    @Test fun panStopsAtTheImageEdges() {
        // At 2×: 2000×800 on a 1000×500 screen overhangs 500 left/right and 150 top/bottom.
        val z = rule.gesture(Zoom(scale = 2f), cx = 500f, cy = 250f, panX = 900f, panY = -900f, factor = 1f)
        assertThat(z).isEqualTo(Zoom(scale = 2f, x = 500f, y = -150f))
    }

    @Test fun panMovesFreelyInsideTheLimits() {
        val z = rule.gesture(Zoom(scale = 2f), cx = 500f, cy = 250f, panX = 100f, panY = 50f, factor = 1f)
        assertThat(z).isEqualTo(Zoom(scale = 2f, x = 100f, y = 50f))
    }

    @Test fun pinchKeepsThePointUnderTheFingersStill() {
        // Pinch 2× around (750, 250), a quarter to the right of centre: it moves left by 250.
        val z = rule.gesture(Zoom(), cx = 750f, cy = 250f, panX = 0f, panY = 0f, factor = 2f)
        assertThat(z).isEqualTo(Zoom(scale = 2f, x = -250f, y = 0f))
    }

    @Test fun doubleTapZoomsToTwoAndAHalfAtTheTappedPoint() {
        val z = rule.doubleTap(Zoom(), tx = 600f, ty = 250f)
        assertThat(z.scale).isEqualTo(2.5f)
        assertThat(z.x).isEqualTo(-150f) // (600 − 500) × (1 − 2.5)
        assertThat(z.y).isEqualTo(0f)
    }

    @Test fun doubleTapNearAnEdgeIsClamped() {
        // At 2.5× the overhang is 750 across; tapping the far left asks for +750 × 1.5 = 750.
        val z = rule.doubleTap(Zoom(), tx = 0f, ty = 250f)
        assertThat(z.x).isEqualTo(750f)
    }

    @Test fun doubleTapWhenZoomedGoesBackToFitted() {
        assertThat(rule.doubleTap(Zoom(scale = 3f, x = 200f, y = 10f), tx = 10f, ty = 10f)).isEqualTo(Zoom())
    }

    @Test fun pinchingBackToOneRecentres() {
        val z = rule.gesture(Zoom(scale = 2f, x = 400f, y = 100f), cx = 500f, cy = 250f, panX = 0f, panY = 0f, factor = 0.3f)
        assertThat(z).isEqualTo(Zoom())
    }
}
