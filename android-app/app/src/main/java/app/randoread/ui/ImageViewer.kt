package app.randoread.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Stub: the red commit. */
class ImageViewer {
    data class Shown(val url: String, val alt: String)

    val open: StateFlow<Shown?> = MutableStateFlow(null)

    fun show(url: String, alt: String) {}
    fun close() {}
    fun back(): Boolean = true
}
