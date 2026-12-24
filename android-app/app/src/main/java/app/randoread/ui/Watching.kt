package app.randoread.ui

import app.randoread.api.ApiException
import app.randoread.api.HistoryVideo
import app.randoread.api.RandoreadApi
import app.randoread.api.Unauthorized
import app.randoread.api.WatchRecord
import app.randoread.api.WatchingState
import app.randoread.api.WatchingView
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** The "Get Next Video" button, by recordHTML's rule (handlers/watching.go): untagged wins over the daily limit. */
data class NextButton(val label: String, val enabled: Boolean) {
    companion object {
        fun of(record: WatchRecord) = when {
            record.emoji.isEmpty() -> NextButton("Get Next Video →", enabled = false)
            record.dailyLimitReached -> NextButton("Get Next Video ⏰", enabled = false)
            else -> NextButton("Get Next Video →", enabled = true)
        }
    }
}

/** A history row as the web's table shows it: the date only, and "emoji title". */
data class HistoryRow(val videoID: String, val date: String, val label: String) {
    companion object {
        fun of(v: HistoryVideo) = HistoryRow(v.videoID, v.categorizedAt.take(10), if (v.emoji.isNotEmpty()) "${v.emoji} ${v.title}" else v.title)
    }
}

data class WatchingUi(
    val loading: Boolean = false,
    val view: WatchingView? = null,
    /** Replaces the view: a failed load, an empty history, a refused stage. */
    val error: String? = null,
    /** A passing problem shown above the view, as the web's alert(). */
    val message: String? = null,
    /** The progress label while a Next or stage job runs ("Starting…", "42%", "Error: …"); null when idle. */
    val progress: String? = null,
    val showingHistory: Boolean = false,
    val history: List<HistoryRow> = emptyList(),
    /** The notes editor has focus (05.11, D22). */
    val editorFocused: Boolean = false,
) {
    /**
     * The compact layout (05.11, D22): pills and title hidden, a paused video
     * shrunk, so the keyboard leaves room for the editor. Back can drop the
     * keyboard while the editor keeps focus, so it takes both.
     */
    fun compact(imeVisible: Boolean) = editorFocused && imeVisible

    /** True while a job is being followed (an "Error: …" label ends it). */
    val polling get() = progress != null && !progress.startsWith("Error: ")
}

/**
 * Watching It Later (design doc 05.09.06, S3, D17): the same behaviour as the
 * watching parts of static/app.js, with waiting passed in so it's tested on
 * the JVM. The screen calls these from its own coroutine scope, so leaving
 * the section stops any polling.
 */
class Watching(
    private val api: RandoreadApi,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val onUnauthorized: () -> Unit = {},
) {
    private val _state = MutableStateFlow(WatchingUi())
    val state: StateFlow<WatchingUi> = _state

    /** The staged video filling the screen in landscape (05.15). */
    val fullScreen = FullScreen()

    fun editorFocus(focused: Boolean) = _state.update { it.copy(editorFocused = focused) }

    /** The notes pane for the staged video; [scope] should outlive the screen so a pending save still lands. */
    fun notesPane(scope: kotlinx.coroutines.CoroutineScope) = NotesPane(api, scope, onUnauthorized = onUnauthorized)

    /** A record's relative media URL (token included) as the absolute URL the player and Coil need. */
    fun media(relative: String): String = api.url(relative).toString()

    /** Shows the staged video; while nothing is staged yet, follows the fetch until it is. */
    suspend fun load(skipStaleCheck: Boolean = false) {
        _state.update { it.copy(loading = true, error = null, message = null, showingHistory = false, editorFocused = false) }
        val view = try {
            api.watching(skipStaleCheck)
        } catch (e: Unauthorized) {
            _state.update { it.copy(loading = false) }; onUnauthorized(); return
        } catch (e: ApiException) {
            _state.update { it.copy(loading = false, error = e.message) }; return
        } catch (e: IOException) {
            _state.update { it.copy(loading = false, error = "Failed to load watching it later.") }; return
        }
        _state.update { it.copy(loading = false, view = view, progress = null) }
        if (view.state != WatchingState.STAGED) follow(skipStaleCheck = false)
    }

    /** "Get Next Video": ignored while its button is disabled or a job is already being followed. */
    suspend fun next(record: WatchRecord) {
        if (!NextButton.of(record).enabled || _state.value.polling) return
        _state.update { it.copy(message = null) }
        try {
            api.next()
        } catch (e: Unauthorized) {
            onUnauthorized(); return
        } catch (e: IOException) {
            _state.update { it.copy(message = "Failed to fetch the next video: ${e.message}") }; return
        }
        follow(skipStaleCheck = false)
    }

    /** Tags the staged video (an empty [emoji] clears it), then reloads to show the new label and Next state. */
    suspend fun setEmoji(record: WatchRecord, emoji: String) {
        try {
            api.setEmoji(record.videoID, emoji)
        } catch (e: Unauthorized) {
            onUnauthorized(); return
        } catch (e: IOException) {
            _state.update { it.copy(message = "Failed to set emoji: ${e.message}") }; return
        }
        load()
    }

    /** Saves where a video got to (05.16.02). Best effort: a failed save just means an older resume point. */
    suspend fun savePosition(videoID: String, seconds: Long) {
        try {
            api.savePosition(videoID, seconds)
        } catch (e: IOException) {
            // Includes Unauthorized: the next load deals with an expired login.
        }
    }

    /** The "Watching it Later 👀" breadcrumb: every tagged video, most recently tagged first. */
    suspend fun openHistory() {
        _state.update { it.copy(showingHistory = true, loading = true, error = null, message = null, history = emptyList()) }
        val videos = try {
            api.history()
        } catch (e: Unauthorized) {
            _state.update { it.copy(loading = false) }; onUnauthorized(); return
        } catch (e: ApiException) {
            _state.update { it.copy(loading = false, error = e.message) }; return
        } catch (e: IOException) {
            _state.update { it.copy(loading = false, error = "Failed to load watching history.") }; return
        }
        _state.update {
            it.copy(loading = false, history = videos.map(HistoryRow::of), error = if (videos.isEmpty()) "No categorized videos yet." else null)
        }
    }

    fun closeHistory() = _state.update { it.copy(showingHistory = false, error = null) }

    /** Re-stages an older video, follows the job, then reloads it without the stale check (it's already tagged). */
    suspend fun stage(videoID: String) {
        _state.update {
            it.copy(
                showingHistory = false, error = null, message = null,
                view = WatchingView(title = TITLE, state = WatchingState.FETCHING),
            )
        }
        try {
            api.stage(videoID)
        } catch (e: Unauthorized) {
            onUnauthorized(); return
        } catch (e: ApiException) {
            _state.update { it.copy(error = e.message ?: "Failed to load video.") }; return
        } catch (e: IOException) {
            _state.update { it.copy(error = "Failed to load video: ${e.message}") }; return
        }
        follow(skipStaleCheck = true)
    }

    /**
     * Follows a Next or stage job: checks now, then every second. A dropped
     * check is retried (as the web's poll keeps trying); the job's own error,
     * "none left" or "done" ends it.
     */
    private suspend fun follow(skipStaleCheck: Boolean) {
        _state.update { it.copy(progress = STARTING) }
        while (true) {
            val status = try {
                api.nextStatus()
            } catch (e: Unauthorized) {
                _state.update { it.copy(progress = null) }; onUnauthorized(); return
            } catch (e: ApiException) {
                _state.update { it.copy(progress = "Error: ${e.message}") }; return
            } catch (e: IOException) {
                null
            }
            if (status != null) {
                when {
                    status.error.isNotEmpty() -> { _state.update { it.copy(progress = "Error: ${status.error}") }; return }
                    status.noneLeft -> {
                        _state.update { it.copy(progress = null, view = WatchingView(title = TITLE, state = WatchingState.CAUGHT_UP)) }
                        return
                    }
                    status.done -> { _state.update { it.copy(progress = null) }; load(skipStaleCheck); return }
                }
                if (status.totalBytes > 0) _state.update { it.copy(progress = "${status.percent.roundToInt()}%") }
            }
            sleep(POLL_MS)
        }
    }

    companion object {
        const val TITLE = "Watching it Later 👀"
        const val STARTING = "Starting…"
        const val POLL_MS = 1_000L
    }
}
