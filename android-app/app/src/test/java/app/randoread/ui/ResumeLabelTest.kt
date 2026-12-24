package app.randoread.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The poster's "▶ 12:37" (design doc 05.16.02, D52). */
class ResumeLabelTest {
    @Test fun nothingSavedIsAPlainPlay() = assertThat(resumeLabel(0)).isEqualTo("▶")
    @Test fun minutesAndSeconds() = assertThat(resumeLabel(757)).isEqualTo("▶ 12:37")
    @Test fun underAMinute() = assertThat(resumeLabel(9)).isEqualTo("▶ 0:09")
    @Test fun hours() = assertThat(resumeLabel(3723)).isEqualTo("▶ 1:02:03")
}
