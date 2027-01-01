package app.randoread.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Tapping a note image opens it full screen; ✕ or Back closes it (design doc 05.17, D55, D57). */
class ImageViewerTest {
    @Test fun startsClosed() {
        assertThat(ImageViewer().open.value).isNull()
    }

    @Test fun aTapOpensThatImage() {
        val v = ImageViewer()
        v.show("https://example.test/recipe.png", "recipe")
        assertThat(v.open.value).isEqualTo(ImageViewer.Shown("https://example.test/recipe.png", "recipe"))
    }

    @Test fun closeShutsIt() {
        val v = ImageViewer()
        v.show("https://example.test/a.png", "")
        v.close()
        assertThat(v.open.value).isNull()
    }

    @Test fun backClosesItWhenOpen() {
        val v = ImageViewer()
        v.show("https://example.test/a.png", "")
        assertThat(v.back()).isTrue()
        assertThat(v.open.value).isNull()
    }

    @Test fun backIsPassedOnWhenClosed() {
        assertThat(ImageViewer().back()).isFalse()
    }
}
