package app.randoread.ui

import app.randoread.api.ApiException
import app.randoread.api.Draft
import app.randoread.api.RandoreadApi
import app.randoread.api.Unauthorized
import app.randoread.api.Upload
import java.io.IOException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** A draft waiting for OK, with the time and photo captured when it was sent; [message] if an apply failed. */
data class PendingDraft(val draft: Draft, val nowIso: String, val image: Upload?, val applyID: String, val message: String? = null)

data class JournalState(
    val available: Boolean = false,
    val text: String = "",
    val image: Upload? = null,
    val sending: Boolean = false,
    val status: String = "",
    val pending: PendingDraft? = null,
    val applying: Boolean = false,
    /** Bumped when a shared photo arrives, so the bar focuses the caption box each time (05.12, D23). */
    val focusCaption: Int = 0,
) {
    val placeholder get() = if (image != null) Journal.CAPTION_PLACEHOLDER else Journal.DEFAULT_PLACEHOLDER
    val unavailableMessage get() = if (available) null else Journal.UNAVAILABLE
    val canSend get() = available && !sending
}

/**
 * The "Send to oh-two" bar (design doc 05.09.06, D10): the same behaviour as
 * static/journal.js, with time and waiting passed in so it's tested on the JVM.
 */
class Journal(
    private val api: RandoreadApi,
    private val clock: () -> OffsetDateTime = OffsetDateTime::now,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val onUnauthorized: () -> Unit = {},
    private val newApplyID: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    private val _state = MutableStateFlow(JournalState())
    val state: StateFlow<JournalState> = _state

    suspend fun refreshAvailability() {
        val available = try {
            api.journalAvailable()
        } catch (e: Unauthorized) {
            onUnauthorized(); false
        } catch (e: IOException) {
            false
        }
        _state.update { it.copy(available = available) }
    }

    fun edit(text: String) = _state.update { it.copy(text = text) }
    fun attach(image: Upload) = _state.update { it.copy(image = image) }
    fun clearImage() = _state.update { it.copy(image = null) }

    /** A photo from 📎 or a paste: attached, or the reason it wasn't shown in the status line. */
    fun attachPicked(picked: ImagePick.Picked) = when (picked) {
        is ImagePick.Picked.Image -> _state.update { it.copy(image = picked.upload, status = "") }
        is ImagePick.Picked.Refused -> _state.update { it.copy(status = picked.message) }
    }

    /** The last [JournalState.focusCaption] the bar acted on, so a return to Daily doesn't focus again. */
    var captionFocusedFor = 0

    /** A photo shared to randoread: attached like 📎, then the caption box is asked for. */
    fun attachShared(picked: ImagePick.Picked) {
        attachPicked(picked)
        if (picked is ImagePick.Picked.Image) _state.update { it.copy(focusCaption = it.focusCaption + 1) }
    }

    /** Enter or the send button. Ignored while a draft is in flight (05.08.04), with no text, or when unreachable. */
    suspend fun send() {
        val s = _state.value
        if (s.sending || !s.available || s.text.isBlank()) return
        val nowIso = localIso(clock())
        val text = s.text.trim()
        val image = s.image
        _state.update { it.copy(sending = true, status = "") }
        try {
            val draft = withRetry(onRetry = { n, total ->
                _state.update { it.copy(status = "Connection hiccup, retrying… ($n/$total)") }
            }) { api.journalDraft(text, nowIso) }
            _state.update {
                it.copy(sending = false, status = "", text = "", image = null, pending = PendingDraft(draft, nowIso, image, newApplyID()))
            }
        } catch (e: Unauthorized) {
            _state.update { it.copy(sending = false) }
            onUnauthorized()
        } catch (e: ApiException) {
            _state.update { it.copy(sending = false, status = e.message ?: "Failed to reach oh-two.") }
        } catch (e: IOException) {
            _state.update { it.copy(sending = false, status = "Failed to reach oh-two.") }
        }
    }

    /** "Don't update and close": nothing is written. */
    fun cancel() = _state.update { it.copy(pending = null, applying = false) }

    /** OK: writes the draft into today's note. Returns the heading it went under, or null if it failed. */
    suspend fun confirm(): String? {
        val p = _state.value.pending ?: return null
        if (_state.value.applying) return null
        _state.update { it.copy(applying = true, pending = p.copy(message = null)) }
        return try {
            withRetry { api.journalApply(p.draft.heading, p.draft.insertionMarkdown, p.nowIso, p.image, p.applyID) }
            _state.update { it.copy(applying = false, pending = null) }
            p.draft.heading
        } catch (e: Unauthorized) {
            _state.update { it.copy(applying = false) }
            onUnauthorized()
            null
        } catch (e: ApiException) {
            _state.update { it.copy(applying = false, pending = p.copy(message = e.message ?: FAILED_APPLY)) }
            null
        } catch (e: IOException) {
            _state.update { it.copy(applying = false, pending = p.copy(message = FAILED_APPLY)) }
            null
        }
    }

    /**
     * Retries a call whose *connection* failed, with growing gaps, as the web
     * does: NanoClaw spinning up a container can briefly break same-host
     * requests (static/journal.js). HTTP errors are answers, not retried.
     */
    private suspend fun <T> withRetry(onRetry: (Int, Int) -> Unit = { _, _ -> }, call: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return call()
            } catch (e: ApiException) {
                throw e
            } catch (e: IOException) {
                if (attempt == RETRY_DELAYS_MS.size) throw e
                attempt++
                onRetry(attempt, RETRY_DELAYS_MS.size)
                sleep(RETRY_DELAYS_MS[attempt - 1])
            }
        }
    }

    companion object {
        val RETRY_DELAYS_MS = listOf(500L, 1500L, 3000L)
        const val DEFAULT_PLACEHOLDER = "Tell oh-two something to note down…"
        const val CAPTION_PLACEHOLDER = "Add a caption for this photo…"
        const val UNAVAILABLE = "oh-two isn’t reachable — doylestone02 may be off the Tailscale network."
        const val FAILED_APPLY = "Failed to update the note."

        private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

        /** The phone's local time with its offset, e.g. 2026-12-23T08:30:05+01:00, like the web's localIso(). */
        fun localIso(now: OffsetDateTime): String = now.format(ISO)
    }
}
