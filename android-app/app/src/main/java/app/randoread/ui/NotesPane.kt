package app.randoread.ui

import app.randoread.api.ApiException
import app.randoread.api.NoteRef
import app.randoread.api.RandoreadApi
import app.randoread.api.RelatedNote
import app.randoread.api.Unauthorized
import app.randoread.api.WatchNote
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whichever note the pane shows: the video's own, or a related one ([title] set). */
data class ShownNote(val html: String, val raw: String, val path: String, val title: String? = null)

data class NotesUi(
    val expanded: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val main: WatchNote? = null,
    val related: RelatedNote? = null,
    val editing: Boolean = false,
    val draft: String = "",
    /** "", "Saving…", "Saved ✓ HH:mm" or "Failed to save", as on the web. */
    val saveStatus: String = "",
    val tickError: String? = null,
    val picking: Boolean = false,
    val results: List<NoteRef> = emptyList(),
    /** Bumped each time the editor gets focus; the player pauses whenever it changes (05.11, D21). */
    val pauseVideo: Int = 0,
) {
    val active: ShownNote?
        get() = related?.let { ShownNote(it.html, it.raw, it.path, it.title) } ?: main?.let { ShownNote(it.html, it.raw, it.path) }

    /** The "main | Related 1 | …" breadcrumb, from the video's own note. */
    val references: List<NoteRef> get() = main?.references.orEmpty()
}

/**
 * The Watching notes pane (design doc 05.09.06, S3 commit 5, D17): the same
 * behaviour as static/watching-notes.js, minus vim mode (D18). [scope] should
 * outlive the screen (the activity's), so a pending save still lands after
 * leaving the section; [sleep] and [clock] are passed in for the tests.
 */
class NotesPane(
    private val api: RandoreadApi,
    private val scope: CoroutineScope,
    private val clock: () -> LocalTime = LocalTime::now,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val onUnauthorized: () -> Unit = {},
) {
    private val _state = MutableStateFlow(NotesUi())
    val state: StateFlow<NotesUi> = _state

    private var loaded = false
    private var pending: String? = null
    private var loadJob: Job? = null
    private var saveJob: Job? = null
    private var searchJob: Job? = null
    private var flushJob: Job? = null
    private val saving = Mutex()
    private val ticking = Mutex()

    /** "▸ Notes": the first open fetches the note; folding saves any pending edit. */
    fun toggle() {
        val expanded = !_state.value.expanded
        _state.update { it.copy(expanded = expanded) }
        if (!expanded) flushJob = scope.launch { flush() }
        else if (!loaded) {
            loaded = true
            loadJob = scope.launch { loadMain() }
        }
    }

    /** "main" in the breadcrumb: always fetched fresh. */
    fun showMain() {
        loadJob = scope.launch { loadMain() }
    }

    /** A reference: shows that note in place of the video's own; tapping the open one goes back to main. */
    fun openRelated(path: String) {
        if (_state.value.related?.path == path) return showMain()
        loadJob = scope.launch {
            closeEditor()
            _state.update { it.copy(loading = true, error = null) }
            try {
                val note = api.relatedPreview(path)
                _state.update { it.copy(loading = false, related = note) }
            } catch (e: IOException) {
                fail(e, "Failed to load note.")
            }
        }
    }

    fun edit() {
        val note = _state.value.active ?: return
        _state.update { it.copy(editing = true, draft = note.raw, saveStatus = "") }
    }

    /**
     * The editor got focus: ask the video to pause. Voice typing is the
     * keyboard's recognizer on the mic, which also hears the speaker, and no
     * app can filter it. The video isn't resumed; press play to carry on.
     */
    fun editorFocused() = _state.update { it.copy(pauseVideo = it.pauseVideo + 1) }

    /** Each change restarts the 1.5 s wait; only the last text is saved. */
    fun type(text: String) {
        pending = text
        // Each change asks the video to pause too: after play the editor can keep focus,
        // so editorFocused() alone wouldn't pause it again (Jon's smoke test, 05.11).
        _state.update { it.copy(draft = text, saveStatus = "", pauseVideo = it.pauseVideo + 1) }
        saveJob?.cancel()
        saveJob = scope.launch {
            sleep(SAVE_DEBOUNCE_MS)
            pending?.let { save(it) }
        }
    }

    /** "Done": saves a pending edit now and shows the note again. */
    suspend fun done() = closeEditor()

    /** Saves a pending edit now (Done, folding, leaving the app); nothing pending sends nothing. */
    suspend fun flush() {
        saveJob?.cancel()
        pending?.let { save(it) }
    }

    /** A table-cell box in the video's own note. Ticks go one at a time; a failed one leaves the box as it was. */
    suspend fun tick(index: Int, checked: Boolean) = ticking.withLock {
        try {
            val note = api.setNoteCheckbox(index, checked)
            _state.update { it.copy(main = note, tickError = null) }
        } catch (e: Unauthorized) {
            onUnauthorized()
        } catch (e: IOException) {
            _state.update { it.copy(tickError = TICK_FAILED) }
        }
    }

    /** "🔗 Linking to existing note". */
    fun togglePicker() = _state.update { it.copy(picking = !it.picking, results = emptyList()) }

    /** Searches 250 ms after the last keystroke; a blank query just clears the results. */
    fun query(text: String) {
        searchJob?.cancel()
        val q = text.trim()
        if (q.isEmpty()) {
            _state.update { it.copy(results = emptyList()) }
            return
        }
        searchJob = scope.launch {
            sleep(SEARCH_DEBOUNCE_MS)
            try {
                val results = api.searchNotes(q)
                _state.update { it.copy(results = results) }
            } catch (e: IOException) {
                // As on the web: a failed search just leaves the list as it was.
            }
        }
    }

    /** Adds [path] to the video note's references (saving the note) and shows the note. */
    fun link(path: String) {
        loadJob = scope.launch {
            closeEditor()
            try {
                val note = api.addRelated(path)
                _state.update { it.copy(main = note, related = null, picking = false, results = emptyList()) }
            } catch (e: IOException) {
                // As on the web: the picker stays open to try again.
            }
        }
    }

    /** For tests: waits until every launched load, save, search and flush has finished. */
    suspend fun awaitIdle() {
        while (true) {
            val running = listOfNotNull(loadJob, saveJob, searchJob, flushJob).filter { it.isActive }
            if (running.isEmpty()) return
            running.forEach { it.join() }
        }
    }

    private suspend fun loadMain() {
        closeEditor()
        _state.update { it.copy(loading = true, error = null, related = null) }
        try {
            val note = api.watchingNote()
            _state.update { it.copy(loading = false, main = note) }
        } catch (e: IOException) {
            fail(e, "Failed to load notes.")
        }
    }

    private suspend fun closeEditor() {
        if (!_state.value.editing) return
        flush()
        _state.update { it.copy(editing = false) }
    }

    private suspend fun save(content: String) = saving.withLock {
        if (pending == content) pending = null
        _state.update { it.copy(saveStatus = "Saving…") }
        val related = _state.value.related
        try {
            if (related != null) {
                val note = api.saveRelated(related.path, content)
                _state.update { it.copy(related = note) }
            } else {
                val note = api.saveWatchingNote(content)
                _state.update { it.copy(main = note) }
            }
            _state.update { it.copy(saveStatus = "Saved ✓ " + clock().format(HH_MM)) }
        } catch (e: Unauthorized) {
            _state.update { it.copy(saveStatus = SAVE_FAILED) }
            onUnauthorized()
        } catch (e: IOException) {
            _state.update { it.copy(saveStatus = SAVE_FAILED) }
        }
    }

    private fun fail(e: IOException, fallback: String) {
        if (e is Unauthorized) onUnauthorized()
        val message = if (e is ApiException) e.message ?: fallback else fallback
        _state.update { it.copy(loading = false, error = message) }
    }

    companion object {
        const val SAVE_DEBOUNCE_MS = 1_500L
        const val SEARCH_DEBOUNCE_MS = 250L
        const val SAVE_FAILED = "Failed to save"
        const val TICK_FAILED = "Couldn't save that tick. Try again."
        private val HH_MM = DateTimeFormatter.ofPattern("HH:mm")
    }
}
