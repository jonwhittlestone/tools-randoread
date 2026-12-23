package app.randoread.ui

import app.randoread.api.Upload
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ImagePickTest {
    private fun item(mime: String?, name: String? = null, size: Long? = 3, bytes: ByteArray = byteArrayOf(1, 2, 3)) =
        ImagePick.Item(mime = mime, name = name, size = size, read = { bytes })

    @Test fun `the first image wins, as imageFromClipboard does`() {
        val items = listOf(item("text/plain"), item("image/png", "a.png"), item("image/jpeg", "b.jpg"))
        val picked = ImagePick.first(items) as ImagePick.Picked.Image
        assertThat(picked.upload.name).isEqualTo("a.png")
        assertThat(picked.upload.mime).isEqualTo("image/png")
        assertThat(picked.upload.bytes).isEqualTo(byteArrayOf(1, 2, 3))
    }

    @Test fun `no image means the paste is left alone`() {
        assertThat(ImagePick.first(listOf(item("text/plain"), item(null)))).isNull()
        assertThat(ImagePick.first(emptyList())).isNull()
    }

    @Test fun `a photo without a name is named from its type`() {
        val picked = ImagePick.first(listOf(item("image/jpeg", name = null))) as ImagePick.Picked.Image
        assertThat(picked.upload.name).isEqualTo("photo.jpg")
        val webp = ImagePick.first(listOf(item("image/webp", name = null))) as ImagePick.Picked.Image
        assertThat(webp.upload.name).isEqualTo("photo.webp")
    }

    @Test fun `over 20 MB is refused before the bytes are read`() {
        var read = false
        val big = ImagePick.Item("image/jpeg", "big.jpg", size = ImagePick.MAX_BYTES + 1, read = { read = true; ByteArray(0) })
        assertThat(ImagePick.first(listOf(big))).isEqualTo(ImagePick.Picked.Refused(ImagePick.TOO_LARGE))
        assertThat(read).isFalse()
    }

    @Test fun `an unknown size is checked after reading`() {
        val big = item("image/png", "big.png", size = null, bytes = ByteArray((ImagePick.MAX_BYTES + 1).toInt()))
        assertThat(ImagePick.first(listOf(big))).isEqualTo(ImagePick.Picked.Refused(ImagePick.TOO_LARGE))
        val ok = item("image/png", "ok.png", size = null)
        assertThat(ImagePick.first(listOf(ok))).isInstanceOf(ImagePick.Picked.Image::class.java)
    }

    @Test fun `exactly 20 MB is allowed, as the server's limit is inclusive`() {
        val edge = ImagePick.Item("image/png", "edge.png", size = ImagePick.MAX_BYTES, read = { byteArrayOf(9) })
        assertThat(ImagePick.first(listOf(edge))).isInstanceOf(ImagePick.Picked.Image::class.java)
    }

    @Test fun `the journal attaches a picked image or shows why it was refused`() {
        val journal = Journal(api = app.randoread.api.RandoreadApi(okhttp3.HttpUrl.Builder().scheme("http").host("localhost").build(), okhttp3.OkHttpClient()) { "tok" })
        journal.attachPicked(ImagePick.Picked.Refused(ImagePick.TOO_LARGE))
        assertThat(journal.state.value.image).isNull()
        assertThat(journal.state.value.status).isEqualTo(ImagePick.TOO_LARGE)
        journal.attachPicked(ImagePick.Picked.Image(Upload("a.png", "image/png", byteArrayOf(1))))
        assertThat(journal.state.value.image?.name).isEqualTo("a.png")
        assertThat(journal.state.value.status).isEmpty()
    }
}
