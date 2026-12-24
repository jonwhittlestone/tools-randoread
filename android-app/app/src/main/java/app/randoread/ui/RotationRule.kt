package app.randoread.ui

enum class Turn { ENTER, LEAVE_AND_PAUSE, NONE }

/** What turning the phone does to a playing video (design doc 05.16.01, D47–D49). */
class RotationRule {
    fun on(angle: Int, playing: Boolean, full: Boolean, autoRotate: Boolean = true): Turn = Turn.NONE
}
