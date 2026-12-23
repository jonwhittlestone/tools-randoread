package app.randoread.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns

/** Wraps a picked or pasted content URI for [ImagePick]: type, name and size up front, bytes only when chosen. */
fun ContentResolver.imageItem(uri: Uri): ImagePick.Item {
    var name: String? = null
    var size: Long? = null
    runCatching {
        query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let { name = c.getString(it) }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
            }
        }
    }
    return ImagePick.Item(
        mime = getType(uri),
        name = name,
        size = size,
        read = { openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0) },
    )
}
