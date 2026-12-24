package app.randoread.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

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

/** Applies [windowFor] to the activity while on screen; puts the window back when it leaves. */
@Composable
fun FullScreenWindow(on: Boolean) {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity, on) {
        activity.apply(windowFor(on))
        onDispose { if (on) activity.apply(windowFor(false)) }
    }
}

private fun Activity.apply(request: WindowRequest) {
    requestedOrientation = request.orientation
    WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (request.hideBars) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
