package app.randoread.ui

/** How far a full-screen image is zoomed and moved (design doc 05.17, D56). Fitted and centred by default. */
data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f)

/** Stub: the red commit. */
class ZoomRule(viewW: Float, viewH: Float, contentW: Float, contentH: Float) {
    fun gesture(z: Zoom, cx: Float, cy: Float, panX: Float, panY: Float, factor: Float): Zoom = z
    fun doubleTap(z: Zoom, tx: Float, ty: Float): Zoom = z
}
