package app.randoread.ui

import app.randoread.Fixtures
import app.randoread.api.RandoreadApi
import com.google.common.truth.Truth.assertThat
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

/** The Watching notes pane, as static/watching-notes.js (design doc 05.09.06, S3 commit 5). */
class NotesPaneTest {
    private val server = MockWebServer().apply { start() }
    private val api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }
    private val slept = mutableListOf<Long>()

    @After fun tearDown() = server.close()

    private fun pane(scope: CoroutineScope) = NotesPane(
        api = api, scope = scope, clock = { LocalTime.of(9, 5) },
        sleep = { slept += it; yield() },
    )
    private fun respond(fixture: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(Fixtures.read(fixture)).build())
    private fun fail(code: Int = 502, error: String = "failed to save note") =
        server.enqueue(MockResponse.Builder().code(code).body("""{"error":"$error"}""").build())
    private fun paths() = List(server.requestCount) { server.takeRequest() }.map { it.method + " " + it.url.encodedPath }

    private suspend fun opened(p: NotesPane) {
        respond("watching-note.json")
        p.toggle()
        p.awaitIdle()
    }

    @Test fun `folded by default, and nothing is fetched until it opens`() = runBlocking<Unit> {
        val p = pane(this)
        assertThat(p.state.value.expanded).isFalse()
        assertThat(server.requestCount).isEqualTo(0)
        opened(p)
        assertThat(p.state.value.expanded).isTrue()
        assertThat(p.state.value.active?.raw).startsWith("Synthetic notes.")
        assertThat(p.state.value.references.map { it.title }).containsExactly("synthetic / related note")
    }

    @Test fun `it loads once, so folding and reopening keeps what it has`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.toggle(); p.awaitIdle()
        p.toggle(); p.awaitIdle()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test fun `a failed load says so`() = runBlocking<Unit> {
        val p = pane(this)
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":"no video currently staged"}""").build())
        p.toggle(); p.awaitIdle()
        assertThat(p.state.value.error).isEqualTo("no video currently staged")
    }

    @Test fun `typing saves once, 1_5 s after the last change, with the time`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.edit()
        assertThat(p.state.value.draft).startsWith("Synthetic notes.")
        respond("watching-note.json")
        p.type("a"); p.type("ab"); p.type("abc")
        p.awaitIdle()
        val requests = List(server.requestCount) { server.takeRequest() }
        assertThat(requests.drop(1).map { it.body?.utf8() }).containsExactly("""{"content":"abc"}""")
        assertThat(slept).contains(1500L)
        assertThat(p.state.value.saveStatus).isEqualTo("Saved ✓ 09:05")
        assertThat(p.state.value.draft).isEqualTo("abc")
    }

    @Test fun `a failed save says so and keeps the text`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.edit()
        fail()
        p.type("abc"); p.awaitIdle()
        assertThat(p.state.value.saveStatus).isEqualTo("Failed to save")
        assertThat(p.state.value.draft).isEqualTo("abc")
    }

    @Test fun `Done saves a pending edit straight away and shows the note`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.edit()
        respond("watching-note.json")
        p.type("abc")
        p.done()
        assertThat(p.state.value.editing).isFalse()
        assertThat(paths().last()).isEqualTo("POST /randoread/api/watching/note")
        assertThat(slept).doesNotContain(1500L)
    }

    @Test fun `leaving the app flushes a pending edit`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.edit()
        respond("watching-note.json")
        p.type("abc")
        p.flush()
        assertThat(paths().last()).isEqualTo("POST /randoread/api/watching/note")
    }

    @Test fun `folding the pane flushes too, and with nothing pending nothing is sent`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.toggle(); p.awaitIdle()
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test fun `ticking a box saves it, and a failed tick is undone with a message`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        respond("watching-note.json")
        p.tick(0, checked = true)
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/watching/note")
        assertThat(server.takeRequest().body?.utf8()).isEqualTo("""{"index":0,"checked":true}""")
        assertThat(p.state.value.tickError).isNull()

        fail(404, "note not saved yet")
        p.tick(0, checked = true)
        assertThat(p.state.value.tickError).isEqualTo("Couldn't save that tick. Try again.")
    }

    @Test fun `a reference opens the related note, and tapping it again returns to main`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        respond("watching-note-related.json")
        p.openRelated("/jw-mind/synthetic/related-note.md"); p.awaitIdle()
        assertThat(p.state.value.related?.title).isEqualTo("synthetic / related note")
        assertThat(p.state.value.active?.raw).startsWith("# Related note")

        respond("watching-note.json")
        p.openRelated("/jw-mind/synthetic/related-note.md"); p.awaitIdle()
        assertThat(p.state.value.related).isNull()
        assertThat(paths().last()).isEqualTo("GET /randoread/api/watching/note")
    }

    @Test fun `editing a related note saves it at its own path`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        respond("watching-note-related.json")
        p.openRelated("/jw-mind/synthetic/related-note.md"); p.awaitIdle()
        p.edit()
        assertThat(p.state.value.draft).startsWith("# Related note")
        respond("watching-note-related.json")
        p.type("edited"); p.awaitIdle()
        val last = List(server.requestCount) { server.takeRequest() }.last()
        assertThat(last.url.encodedPath).isEqualTo("/randoread/api/watching/note/related-save")
        assertThat(last.body?.utf8()).isEqualTo("""{"path":"/jw-mind/synthetic/related-note.md","content":"edited"}""")
    }

    @Test fun `link search waits 250 ms after typing, and choosing a result links it and closes the picker`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.togglePicker()
        respond("watching-note-search.json")
        p.query("r"); p.query("re"); p.query("rel")
        p.awaitIdle()
        assertThat(slept).contains(250L)
        assertThat(p.state.value.results.map { it.title }).containsExactly("synthetic / related note", "synthetic / another note").inOrder()

        respond("watching-note.json")
        p.link("/jw-mind/synthetic/related-note.md"); p.awaitIdle()
        assertThat(p.state.value.picking).isFalse()
        val requests = paths()
        assertThat(requests.count { it.endsWith("/note/search") }).isEqualTo(1)
        assertThat(requests.last()).isEqualTo("POST /randoread/api/watching/note/related")
    }

    @Test fun `an empty search clears the results without asking`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.togglePicker()
        p.query("   "); p.awaitIdle()
        assertThat(p.state.value.results).isEmpty()
        assertThat(server.requestCount).isEqualTo(1)
    }

    // 05.11 (D21): voice typing hears the video through the mic, so focusing the editor pauses it.
    @Test fun `focusing the editor asks the video to pause, every time`() = runBlocking<Unit> {
        val p = pane(this)
        assertThat(p.state.value.pauseVideo).isEqualTo(0)
        p.editorFocused()
        assertThat(p.state.value.pauseVideo).isEqualTo(1)
        p.editorFocused() // played again, then back into the editor
        assertThat(p.state.value.pauseVideo).isEqualTo(2)
        assertThat(server.requestCount).isEqualTo(0)
    }

    // Jon's smoke test: played again while the editor kept focus, then typed: it has to pause again.
    @Test fun `typing asks the video to pause too, as the editor may keep focus after play`() = runBlocking<Unit> {
        val p = pane(this)
        opened(p)
        p.edit()
        respond("watching-note.json")
        p.editorFocused()
        p.type("a")
        assertThat(p.state.value.pauseVideo).isEqualTo(2)
        p.type("ab")
        assertThat(p.state.value.pauseVideo).isEqualTo(3)
        p.awaitIdle()
    }
}
