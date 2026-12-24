package app.randoread.ui

import android.content.pm.ActivityInfo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Whether the staged video fills the screen in landscape (design doc 05.15, D43–D45). */
class FullScreen {
    private val _state = MutableStateFlow(false)
    val state: StateFlow<Boolean> = _state

    fun set(on: Boolean) {
        _state.value = on
    }

    /** Back: true if it left full screen (so Back is used up), false to pass it on. */
    fun back(): Boolean {
        if (!_state.value) return false
        _state.value = false
        return true
    }
}

/** What the activity should ask for: an ActivityInfo orientation, and whether the system bars hide. */
data class WindowRequest(val orientation: Int, val hideBars: Boolean)

fun windowFor(fullScreen: Boolean): WindowRequest =
    if (fullScreen) WindowRequest(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, hideBars = true)
    else WindowRequest(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, hideBars = false)
