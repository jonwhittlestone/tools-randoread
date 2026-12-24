package app.randoread.ui

import android.content.pm.ActivityInfo
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Full-screen landscape video (design doc 05.15, D43–D45). */
class FullScreenTest {
    @Test fun startsOff() {
        assertThat(FullScreen().state.value).isFalse()
    }

    @Test fun theButtonTurnsItOnAndOff() {
        val fs = FullScreen()
        fs.set(true)
        assertThat(fs.state.value).isTrue()
        fs.set(false)
        assertThat(fs.state.value).isFalse()
    }

    @Test fun backLeavesFullScreenAndIsUsedUp() {
        val fs = FullScreen()
        fs.set(true)
        assertThat(fs.back()).isTrue()
        assertThat(fs.state.value).isFalse()
    }

    @Test fun backWhenNotFullScreenIsPassedOn() {
        val fs = FullScreen()
        assertThat(fs.back()).isFalse()
        assertThat(fs.state.value).isFalse()
    }

    @Test fun fullScreenAsksForLandscapeWithoutBars() {
        assertThat(windowFor(true)).isEqualTo(WindowRequest(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, hideBars = true))
    }

    @Test fun normalAsksForAnyOrientationWithBars() {
        assertThat(windowFor(false)).isEqualTo(WindowRequest(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, hideBars = false))
    }
}
