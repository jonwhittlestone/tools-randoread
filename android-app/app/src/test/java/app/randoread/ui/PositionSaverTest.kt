package app.randoread.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** When the phone saves the play position (design doc 05.16.02, D51). */
class PositionSaverTest {
    private var clock = 0L
    private val saved = mutableListOf<Long>()
    private val saver = PositionSaver(now = { clock }, save = { saved += it })

    @Test fun whilePlayingItSavesAtMostEveryTenSeconds() {
        saver.tick(positionMs = 1_000, playing = true)
        clock += 4_000
        saver.tick(positionMs = 5_000, playing = true)
        assertThat(saved).containsExactly(1L)
        clock += 10_000
        saver.tick(positionMs = 15_000, playing = true)
        assertThat(saved).containsExactly(1L, 15L).inOrder()
    }

    @Test fun pausedTicksDontSave() {
        saver.tick(positionMs = 5_000, playing = false)
        assertThat(saved).isEmpty()
    }

    @Test fun pausingSaves() {
        saver.paused(positionMs = 757_900, ended = false)
        assertThat(saved).containsExactly(757L)
    }

    @Test fun endingSavesZero() {
        saver.paused(positionMs = 789_000, ended = true)
        assertThat(saved).containsExactly(0L)
    }
}
