package app.randoread.ui

import app.randoread.api.Upload

/**
 * Chooses the photo to attach from pasted or picked content (design doc
 * 05.09.06, D12), the same rule as static/clipboard-image.js: the first item
 * whose MIME type starts with "image/". Platform types stay out, so it's tested on the JVM;
 * the UI wraps each content URI as an [Item].
 */
object ImagePick {
    /** The server's limit (handlers/journal_apply.go, journalImageMaxBytes). */
    const val MAX_BYTES = 20L shl 20
    const val TOO_LARGE = "That photo is over 20 MB, too large to send."

    /** One candidate: its type, display name and size if known, and how to read its bytes. */
    class Item(val mime: String?, val name: String?, val size: Long?, val read: () -> ByteArray)

    sealed interface Picked {
        data class Image(val upload: Upload) : Picked
        data class Refused(val message: String) : Picked
    }

    /** The first image, refused if too large; null when there's none, so a text paste goes ahead. */
    fun first(items: List<Item>): Picked? {
        val item = items.firstOrNull { it.mime?.startsWith("image/") == true } ?: return null
        if ((item.size ?: 0) > MAX_BYTES) return Picked.Refused(TOO_LARGE)
        val bytes = item.read()
        if (bytes.size > MAX_BYTES) return Picked.Refused(TOO_LARGE)
        val mime = item.mime!!
        return Picked.Image(Upload(item.name ?: "photo.${extension(mime)}", mime, bytes))
    }

    private fun extension(mime: String) = when (val sub = mime.substringAfter('/').substringBefore(';')) {
        "jpeg" -> "jpg"
        else -> sub
    }
}
