package app.randoread.ui

import app.randoread.api.ApiException
import app.randoread.api.Clipping
import app.randoread.api.Note
import app.randoread.api.RandoreadApi
import app.randoread.api.Section
import app.randoread.api.Unauthorized
import app.randoread.auth.LoginToken
import app.randoread.auth.Session
import app.randoread.render.Block
import app.randoread.render.Block.ListItem
import app.randoread.render.Folding
import app.randoread.render.HtmlBlocks
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** What the app remembers between launches. Backed by SharedPreferences on the phone. */
interface Store {
    var session: Session?
    var lastSection: String?
}

enum class Screen { STARTING, LOGIN, READING }

/** What the reading area shows: the section's note, or the Clippings list reached from its breadcrumb. */
enum class View { NOTE, CLIPPINGS }

data class AppState(
    val screen: Screen = Screen.STARTING,
    val loginError: String? = null,
    val busy: Boolean = false,
    val section: Section = Section.DAILY,
    val loading: Boolean = false,
    val note: Note? = null,
    val blocks: List<Block> = emptyList(),
    val folding: Folding = Folding(),
    val error: String? = null,
    val dropbox: String = "Dropbox: …",
    val dropboxConnected: Boolean? = null,
    val emailStatus: String? = null,
    val view: View = View.NOTE,
    val clippings: List<Clipping> = emptyList(),
    /** Send to RM2 labels in progress, by clipping path; absent = idle. */
    val rm2: Map<String, String> = emptyMap(),
    /** A block to bring into view once (after an oh-two apply); the UI clears it. */
    val scrollTo: Int? = null,
    /** A short message over the note, e.g. a tick that couldn't be saved (05.18); tapping it clears it. */
    val notice: String? = null,
) {
    /** Clipped titles read "Clippings / {article}", and "Clippings" opens the list (as on the web). */
    val clippingsBreadcrumb get() = note?.title?.startsWith(CLIPPINGS_PREFIX) == true

    fun rm2Label(clipping: Clipping) = rm2[clipping.path] ?: "Send to RM2"

    companion object {
        const val CLIPPINGS_PREFIX = "Clippings / "
    }

    /** On Daily the title doubles as "fold/unfold every ##" (design doc 05.04). */
    val titleFolds get() = section == Section.DAILY && note != null
}

/**
 * Everything the screens do, without Android: Compose only draws [state] and
 * calls these functions, so the behaviour is tested on the JVM.
 */
class AppModel(
    private val api: RandoreadApi,
    private val store: Store,
    private val clock: () -> Instant = Instant::now,
    /** How long a "Sent ✓" stays up; a parameter so tests don't wait. */
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state

    val baseUrl: String get() = api.url("").toString()
    fun dropboxConnectUrl(): String = api.dropboxAuthUrl().toString()

    suspend fun start() {
        val session = store.session
        if (session == null || !session.isValid(clock())) {
            store.session = null
            _state.update { it.copy(screen = Screen.LOGIN) }
            return
        }
        select(landing())
    }

    suspend fun login(input: String) {
        val token = LoginToken.parse(input)
        if (token == null) {
            _state.update { it.copy(screen = Screen.LOGIN, loginError = "Paste the login link or token.") }
            return
        }
        _state.update { it.copy(busy = true, loginError = null) }
        val session = try {
            api.validate(token)
        } catch (e: IOException) {
            _state.update { it.copy(screen = Screen.LOGIN, busy = false, loginError = NO_NETWORK) }
            return
        }
        if (session == null) {
            _state.update { it.copy(screen = Screen.LOGIN, busy = false, loginError = "That token isn't valid, or has expired.") }
            return
        }
        store.session = session
        _state.update { it.copy(busy = false) }
        select(landing())
    }

    /** A photo was shared to randoread (05.12, D23): the oh-two bar is on Daily, so go there now, or once logged in (D25). */
    suspend fun shareArrived() {
        if (_state.value.screen == Screen.READING) select(Section.DAILY) else dailyForShare = true
    }

    private var dailyForShare = false

    /** Where start and login land: Daily once after a share, else the last section. */
    private fun landing(): Section {
        if (dailyForShare) return Section.DAILY.also { dailyForShare = false }
        return Section.fromKey(store.lastSection) ?: Section.DAILY
    }

    fun logout(message: String? = null) {
        store.session = null
        _state.value = AppState(screen = Screen.LOGIN, loginError = message)
    }

    suspend fun select(section: Section) {
        store.lastSection = section.key
        _state.update {
            it.copy(screen = Screen.READING, section = section, view = View.NOTE, scrollTo = null, loading = true, note = null, blocks = emptyList(), error = null, emailStatus = null, notice = null)
        }
        if (section == Section.WATCHING) {
            _state.update { it.copy(loading = false) }
            return
        }
        val result = guard { api.note(section) } ?: return
        // A slow reply for a section the user has already left is dropped.
        if (_state.value.section != section) return
        result.fold(
            onSuccess = { note ->
                val blocks = HtmlBlocks.parse(note.html, baseUrl)
                val folding = if (section == Section.DAILY) Folding.allFolded(blocks, TITLE_FOLD_LEVEL) else Folding()
                _state.update { it.copy(loading = false, note = note, blocks = blocks, folding = folding) }
            },
            onFailure = { e -> _state.update { it.copy(loading = false, error = e.message) } },
        )
    }

    suspend fun refresh() = select(_state.value.section)

    /** After an oh-two apply: reload Daily with only the changed section open, scrolled to it. */
    suspend fun reloadDailyRevealing(headingMarkdown: String) {
        select(Section.DAILY)
        val s = _state.value
        if (s.section != Section.DAILY || s.note == null) return
        val (folding, index) = Folding.revealOnly(s.blocks, headingMarkdown)
        _state.update { it.copy(folding = folding, scrollTo = index) }
    }

    fun scrolled() = _state.update { it.copy(scrollTo = null) }

    suspend fun openClippings() {
        _state.update { it.copy(view = View.CLIPPINGS, loading = true, clippings = emptyList(), error = null) }
        val result = guard { api.clippings() } ?: return
        _state.update { s ->
            result.fold(
                onSuccess = { list ->
                    s.copy(loading = false, clippings = list, error = if (list.isEmpty()) "No clippings in the last 3 months." else null)
                },
                onFailure = { s.copy(loading = false, error = it.message) },
            )
        }
    }

    /** "Sending…" → "Sent ✓" or the server's reason → back to "Send to RM2" after 3 s. Ignored while a row is busy. */
    suspend fun sendToRemarkable(clipping: Clipping) {
        if (clipping.path in _state.value.rm2) return
        setRm2(clipping, "Sending…")
        val result = guard { api.sendToRemarkable(clipping.path, clipping.title) } ?: return
        setRm2(clipping, result.fold({ "Sent ✓" }, { it.message ?: "Failed" }))
        sleep(RM2_LABEL_MS)
        _state.update { it.copy(rm2 = it.rm2 - clipping.path) }
    }

    private fun setRm2(clipping: Clipping, label: String) = _state.update { it.copy(rm2 = it.rm2 + (clipping.path to label)) }

    /**
     * Ticks or unticks the Daily checklist item at [blockIndex] (05.18, D59–D61): shown at once, saved
     * into the note; flipped back if the save fails. A 409 (the note changed, or it's a new day) reloads Daily.
     */
    suspend fun tickTask(blockIndex: Int, checked: Boolean) {
        val s = _state.value
        val note = s.note ?: return
        if (s.section != Section.DAILY) return
        val item = s.blocks.getOrNull(blockIndex) as? ListItem ?: return
        val index = item.taskIndex ?: return
        val key = item.taskKey ?: return
        setTaskChecked(blockIndex, checked)
        val result = guard { api.setDailyCheckbox(note.path, index, checked, key) } ?: return
        val e = result.exceptionOrNull()
        when {
            e == null -> _state.update { it.copy(notice = null) }
            e is ApiException && e.status == 409 -> {
                select(Section.DAILY)
                _state.update { it.copy(notice = "The note changed, so it was reloaded. Tick again.") }
            }
            else -> {
                setTaskChecked(blockIndex, !checked)
                _state.update { it.copy(notice = "Couldn't save that tick. Try again.") }
            }
        }
    }

    private fun setTaskChecked(blockIndex: Int, checked: Boolean) = _state.update { st ->
        val item = st.blocks.getOrNull(blockIndex) as? ListItem ?: return@update st
        st.copy(blocks = st.blocks.toMutableList().also { it[blockIndex] = item.copy(checked = checked) })
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    fun toggleFold(index: Int) = _state.update { it.copy(folding = it.folding.toggle(index)) }

    fun toggleAllFromTitle() = _state.update {
        if (!it.titleFolds) it else it.copy(folding = it.folding.toggleAll(it.blocks, TITLE_FOLD_LEVEL))
    }

    suspend fun refreshDropbox() {
        val result = guard { api.dropboxConnected() } ?: return
        _state.update { s ->
            result.fold(
                onSuccess = { s.copy(dropbox = "Dropbox: " + if (it) "connected" else "not connected", dropboxConnected = it) },
                onFailure = { s.copy(dropbox = "Dropbox: status unavailable", dropboxConnected = null) },
            )
        }
    }

    suspend fun disconnectDropbox() {
        guard { api.dropboxDisconnect() } ?: return
        refreshDropbox()
    }

    suspend fun email() {
        val note = _state.value.note
        if (note == null) {
            _state.update { it.copy(emailStatus = "Load a note first.") }
            return
        }
        _state.update { it.copy(emailStatus = "Sending…") }
        val result = guard { api.email(note.path, note.title) } ?: return
        _state.update { s -> s.copy(emailStatus = result.fold({ "Sent!" }, { it.message ?: "Failed to send." })) }
    }

    /**
     * Runs an API call. A 401 logs out and returns null (the caller stops);
     * other failures come back as a Result with a readable message.
     */
    private suspend fun <T> guard(call: suspend () -> T): Result<T>? = try {
        Result.success(call())
    } catch (e: Unauthorized) {
        logout("Your login has expired. Paste the new login link.")
        null
    } catch (e: ApiException) {
        Result.failure(e)
    } catch (e: IOException) {
        Result.failure(IOException(NO_NETWORK, e))
    }

    companion object {
        const val TITLE_FOLD_LEVEL = 2
        const val RM2_LABEL_MS = 3000L
        const val NO_NETWORK = "Couldn't reach randoread. Check the connection and try again."
    }
}
