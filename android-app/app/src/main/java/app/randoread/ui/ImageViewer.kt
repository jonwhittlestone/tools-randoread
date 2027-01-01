package app.randoread.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.min

/** Which note image is open full screen, if any (design doc 05.17, D55, D57). */
class ImageViewer {
    data class Shown(val url: String, val alt: String)

    private val _open = MutableStateFlow<Shown?>(null)
    val open: StateFlow<Shown?> = _open

    fun show(url: String, alt: String) {
        _open.value = Shown(url, alt)
    }

    fun close() {
        _open.value = null
    }

    /** Back: true if it closed the image (so Back is used up), false to pass it on. */
    fun back(): Boolean {
        if (_open.value == null) return false
        _open.value = null
        return true
    }
}

/** The open image, if any: alone on black, pinch/drag/double-tap to zoom ([ZoomRule]), ✕ or Back to close. */
@Composable
fun ImageViewerDialog(viewer: ImageViewer) {
    val shown by viewer.open.collectAsState()
    val image = shown ?: return
    Dialog(
        onDismissRequest = { viewer.back() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        var view by remember { mutableStateOf(Size.Zero) }
        var picture by remember { mutableStateOf(Size.Zero) }
        var zoom by remember { mutableStateOf(Zoom()) }
        // The picture as drawn with ContentScale.Fit: its own size scaled to fit the screen.
        val fitted = if (picture.width > 0f && picture.height > 0f && view.width > 0f) {
            val s = min(view.width / picture.width, view.height / picture.height)
            Size(picture.width * s, picture.height * s)
        } else view
        // The gesture handlers start once, so they read the rule through this, which follows size changes.
        val rule by rememberUpdatedState(ZoomRule(view.width, view.height, fitted.width, fitted.height))

        Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { view = Size(it.width.toFloat(), it.height.toFloat()) }) {
            AsyncImage(
                // Up to 4096 px (not screen size) so zoomed-in text stays sharp; INEXACT never scales a smaller one up.
                model = ImageRequest.Builder(LocalPlatformContext.current).data(image.url)
                    .size(4096, 4096).precision(Precision.INEXACT).build(),
                contentDescription = image.alt,
                contentScale = ContentScale.Fit,
                onSuccess = { picture = it.painter.intrinsicSize },
                modifier = Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { p -> zoom = rule.doubleTap(zoom, p.x, p.y) })
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, factor, _ ->
                            zoom = rule.gesture(zoom, centroid.x, centroid.y, pan.x, pan.y, factor)
                        }
                    }
                    .graphicsLayer { scaleX = zoom.scale; scaleY = zoom.scale; translationX = zoom.x; translationY = zoom.y },
            )
            Box(
                Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp).size(48.dp)
                    .clip(CircleShape).background(Color(0x99000000))
                    .clickable(onClickLabel = "Close") { viewer.close() },
                contentAlignment = Alignment.Center,
            ) { Text("✕", color = Color.White, fontSize = 22.sp) }
        }
    }
}
