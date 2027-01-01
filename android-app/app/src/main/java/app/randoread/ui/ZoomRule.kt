package app.randoread.ui

import kotlin.math.max

/** How far a full-screen image is zoomed and moved (design doc 05.17, D56). Fitted and centred by default. */
data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f)

/**
 * The zoom limits for a picture fitted to [contentW]×[contentH] on a [viewW]×[viewH] screen.
 * The picture is scaled about the screen's centre, then moved by (x, y), as Compose's graphicsLayer does.
 */
class ZoomRule(private val viewW: Float, private val viewH: Float, private val contentW: Float, private val contentH: Float) {

    /** One step of a pinch/drag: zoom by [factor] around the fingers at ([cx], [cy]), then move by the drag. */
    fun gesture(z: Zoom, cx: Float, cy: Float, panX: Float, panY: Float, factor: Float): Zoom {
        val scale = (z.scale * factor).coerceIn(MIN, MAX)
        val f = scale / z.scale
        // Keep the picture's point under the fingers where it is: q − c − t' = f × (q − c − t).
        val qx = cx - viewW / 2f
        val qy = cy - viewH / 2f
        return clamp(Zoom(scale, qx - f * (qx - z.x) + panX, qy - f * (qy - z.y) + panY))
    }

    /** Double-tap: fitted → 2.5× at the tapped point; zoomed → back to fitted. */
    fun doubleTap(z: Zoom, tx: Float, ty: Float): Zoom =
        if (z.scale > MIN) Zoom()
        else clamp(Zoom(DOUBLE, (tx - viewW / 2f) * (1f - DOUBLE), (ty - viewH / 2f) * (1f - DOUBLE)))

    /** A picture scaled by s overhangs the screen by (s × size − screen) / 2 on each side: that far it may move. */
    private fun clamp(z: Zoom): Zoom {
        val maxX = max(0f, (z.scale * contentW - viewW) / 2f)
        val maxY = max(0f, (z.scale * contentH - viewH) / 2f)
        // "+ 0f" turns -0.0 into 0.0, so a centred Zoom equals Zoom().
        return Zoom(z.scale, z.x.coerceIn(-maxX, maxX) + 0f, z.y.coerceIn(-maxY, maxY) + 0f)
    }

    companion object {
        const val MIN = 1f
        const val MAX = 5f
        const val DOUBLE = 2.5f
    }
}
