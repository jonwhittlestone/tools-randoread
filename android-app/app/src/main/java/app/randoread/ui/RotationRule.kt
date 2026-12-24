package app.randoread.ui

enum class Turn { ENTER, LEAVE_AND_PAUSE, NONE }

/**
 * What turning the phone does to a playing video (design doc 05.16.01, D47–D49).
 * Angles are OrientationEventListener's: 0 upright, 90 and 270 sideways, -1 flat.
 * Each band leaves a 30° margin either side of 45°, so a tilt there doesn't flicker.
 */
class RotationRule {
    // Sideways since full screen began: only then does upright leave (D48),
    // so pressing the button while holding the phone upright stays full screen.
    private var sidewaysWhileFull = false
    // Full screen was left another way (button, Back) while sideways: don't
    // bounce straight back in until the phone has been upright.
    private var waitForUpright = false
    private var wasFull = false

    fun on(angle: Int, playing: Boolean, full: Boolean, autoRotate: Boolean = true): Turn {
        if (wasFull && !full) {
            if (sidewaysWhileFull) waitForUpright = true
            sidewaysWhileFull = false
        }
        wasFull = full
        if (!autoRotate || angle < 0) return Turn.NONE
        val sideways = angle in 60..120 || angle in 240..300
        val upright = angle <= 30 || angle >= 330
        if (upright) waitForUpright = false
        return when {
            full && sideways -> { sidewaysWhileFull = true; Turn.NONE }
            full && upright && sidewaysWhileFull -> { sidewaysWhileFull = false; wasFull = false; Turn.LEAVE_AND_PAUSE }
            !full && sideways && playing && !waitForUpright -> { sidewaysWhileFull = true; wasFull = true; Turn.ENTER }
            else -> Turn.NONE
        }
    }
}
