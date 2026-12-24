package app.randoread.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Turning the phone while a video plays (design doc 05.16.01, D47–D49). Angles as OrientationEventListener: 0 upright, 90/270 sideways. */
class RotationRuleTest {
    private val rule = RotationRule()

    @Test fun sidewaysWhilePlayingEntersFullScreen() {
        assertThat(rule.on(angle = 90, playing = true, full = false)).isEqualTo(Turn.ENTER)
        assertThat(RotationRule().on(angle = 270, playing = true, full = false)).isEqualTo(Turn.ENTER)
    }

    @Test fun sidewaysWhilePausedDoesNothing() {
        assertThat(rule.on(angle = 90, playing = false, full = false)).isEqualTo(Turn.NONE)
    }

    @Test fun uprightAfterSidewaysLeavesAndPauses() {
        rule.on(angle = 90, playing = true, full = false)
        rule.on(angle = 90, playing = true, full = true)
        assertThat(rule.on(angle = 0, playing = true, full = true)).isEqualTo(Turn.LEAVE_AND_PAUSE)
    }

    @Test fun theButtonWhileUprightStaysFullScreen() {
        rule.on(angle = 0, playing = true, full = false)
        assertThat(rule.on(angle = 0, playing = true, full = true)).isEqualTo(Turn.NONE)
        assertThat(rule.on(angle = 10, playing = true, full = true)).isEqualTo(Turn.NONE)
    }

    @Test fun afterTheButtonTurningSidewaysThenUprightLeaves() {
        rule.on(angle = 0, playing = true, full = true)
        rule.on(angle = 270, playing = true, full = true)
        assertThat(rule.on(angle = 350, playing = true, full = true)).isEqualTo(Turn.LEAVE_AND_PAUSE)
    }

    @Test fun nearFortyFiveDegreesNothingHappens() {
        assertThat(rule.on(angle = 45, playing = true, full = false)).isEqualTo(Turn.NONE)
        rule.on(angle = 90, playing = true, full = true)
        assertThat(rule.on(angle = 40, playing = true, full = true)).isEqualTo(Turn.NONE)
    }

    @Test fun leavingWithTheButtonWhileSidewaysDoesNotBounceBackIn() {
        rule.on(angle = 90, playing = true, full = false)
        rule.on(angle = 90, playing = true, full = true)
        // The button or Back left full screen; the phone is still sideways.
        assertThat(rule.on(angle = 90, playing = true, full = false)).isEqualTo(Turn.NONE)
        // Once it's been upright, sideways enters again.
        assertThat(rule.on(angle = 0, playing = true, full = false)).isEqualTo(Turn.NONE)
        assertThat(rule.on(angle = 90, playing = true, full = false)).isEqualTo(Turn.ENTER)
    }

    @Test fun autoRotateOffDoesNothing() {
        assertThat(rule.on(angle = 90, playing = true, full = false, autoRotate = false)).isEqualTo(Turn.NONE)
        rule.on(angle = 90, playing = true, full = true)
        assertThat(rule.on(angle = 0, playing = true, full = true, autoRotate = false)).isEqualTo(Turn.NONE)
    }

    @Test fun flatOnATableDoesNothing() {
        assertThat(rule.on(angle = -1, playing = true, full = false)).isEqualTo(Turn.NONE)
    }
}
