package app.randoread.api

import app.randoread.Fixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** S3 endpoints: Watching It Later's view, emoji, Next, progress, history and staging (design doc 05.09.06, D14). */
class WatchApiTest {
    private val server = MockWebServer()
    private lateinit var api: RandoreadApi

    @Before fun setUp() {
        server.start()
        api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }
    }

    @After fun tearDown() = server.close()

    private fun respond(fixture: String, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(Fixtures.read(fixture)).build())

    @Test fun `a staged video comes with its record`() = runBlocking {
        respond("watching-staged.json")
        val view = api.watching()
        assertThat(view.state).isEqualTo(WatchingState.STAGED)
        assertThat(view.title).isEqualTo("Watching it Later 👀")
        val r = view.record!!
        assertThat(r.videoID).isEqualTo("synthVid01")
        assertThat(r.title).isEqualTo("A synthetic video")
        assertThat(r.playlistRank).isEqualTo(3)
        assertThat(r.emoji).isEmpty()
        assertThat(r.dailyLimitReached).isFalse()
        assertThat(r.hlsURL).isEqualTo("api/watching/hls/index.m3u8?token=tok")
        assertThat(r.resumeAt).isEqualTo(757) // 05.16.02 (D52)
        val request = server.takeRequest()
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/watching")
        assertThat(request.url.query).isNull()
    }

    @Test fun `media URLs resolve against the app's base URL, token and all`() = runBlocking {
        respond("watching-staged.json")
        val r = api.watching().record!!
        assertThat(api.url(r.videoURL).toString()).isEqualTo(server.url("/randoread/api/watching/video?token=tok").toString())
    }

    @Test fun `fetching and caught up have no record`() = runBlocking {
        respond("watching-fetching.json")
        respond("watching-caught-up.json")
        assertThat(api.watching().let { it.state to it.record }).isEqualTo(WatchingState.FETCHING to null)
        assertThat(api.watching().let { it.state to it.record }).isEqualTo(WatchingState.CAUGHT_UP to null)
    }

    @Test fun `after staging from history the view is asked to skip the stale check`() = runBlocking {
        respond("watching-staged.json")
        api.watching(skipStaleCheck = true)
        assertThat(server.takeRequest().url.query).isEqualTo("skipStaleCheck=1")
    }

    @Test fun `emoji posts the video and the emoji`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"status":"ok"}""").build())
        api.setEmoji("synthVid01", "🔥")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/watching/emoji")
        assertThat(request.body?.utf8()).isEqualTo("""{"videoID":"synthVid01","emoji":"🔥"}""")
    }

    @Test fun `next starts the job, and a failure carries the server's words`() {
        server.enqueue(MockResponse.Builder().body("""{"status":"started"}""").build())
        runBlocking { api.next() }
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/watching/next")
        server.enqueue(MockResponse.Builder().code(502).body("""{"error":"failed to start fetching the next video"}""").build())
        val e = assertThrows(ApiException::class.java) { runBlocking { api.next() } }
        assertThat(e.message).isEqualTo("failed to start fetching the next video")
    }

    @Test fun `next status reads progress`() = runBlocking {
        respond("watching-next-status.json")
        val s = api.nextStatus()
        assertThat(s.running).isTrue()
        assertThat(s.done).isFalse()
        assertThat(s.totalBytes).isEqualTo(10_000_000L)
        assertThat(s.percent).isWithin(0.001).of(42.4)
        assertThat(s.error).isEmpty()
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/watching/next/status")
    }

    @Test fun `history lists categorized videos as sent`() = runBlocking {
        respond("watching-history.json")
        val videos = api.history()
        assertThat(videos.map { it.videoID }).containsExactly("synthVid02", "synthVid03").inOrder()
        assertThat(videos[0].emoji).isEqualTo("🔥")
        assertThat(videos[0].categorizedAt).isEqualTo("2026-12-10T20:15:00Z")
    }

    @Test fun `stage posts to the video's own path`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"status":"started"}""").build())
        api.stage("synth/Vid 02")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/watching/stage/synth%2FVid%2002")
    }
}

/** The Watching notes pane's endpoints (design doc 05.09.06, S3 commit 5). */
class NotesApiTest {
    private val server = MockWebServer()
    private lateinit var api: RandoreadApi

    @Before fun setUp() {
        server.start()
        api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }
    }

    @After fun tearDown() = server.close()

    private fun respond(fixture: String) = server.enqueue(MockResponse.Builder().body(Fixtures.read(fixture)).build())

    @Test fun `the video's note comes with its references`() = runBlocking {
        respond("watching-note.json")
        val note = api.watchingNote()
        assertThat(note.exists).isTrue()
        assertThat(note.raw).startsWith("Synthetic notes.")
        assertThat(note.references).containsExactly(NoteRef("synthetic / related note", "/jw-mind/synthetic/related-note.md"))
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/watching/note")
    }

    @Test fun `saving posts the content`() = runBlocking {
        respond("watching-note.json")
        api.saveWatchingNote("hello")
        val r = server.takeRequest()
        assertThat(r.method).isEqualTo("POST")
        assertThat(r.url.encodedPath).isEqualTo("/randoread/api/watching/note")
        assertThat(r.body?.utf8()).isEqualTo("""{"content":"hello"}""")
    }

    @Test fun `a tick posts the box's number and state`() = runBlocking {
        respond("watching-note.json")
        api.setNoteCheckbox(1, checked = false)
        val r = server.takeRequest()
        assertThat(r.url.encodedPath).isEqualTo("/randoread/api/watching/note/checkbox")
        assertThat(r.body?.utf8()).isEqualTo("""{"index":1,"checked":false}""")
    }

    @Test fun `search, link, preview and save a related note`() = runBlocking {
        respond("watching-note-search.json")
        respond("watching-note.json")
        respond("watching-note-related.json")
        respond("watching-note-related.json")
        assertThat(api.searchNotes("rel a").map { it.title }).containsExactly("synthetic / related note", "synthetic / another note").inOrder()
        api.addRelated("/jw-mind/synthetic/related-note.md")
        val preview = api.relatedPreview("/jw-mind/synthetic/related-note.md")
        assertThat(preview.title).isEqualTo("synthetic / related note")
        assertThat(preview.raw).startsWith("# Related note")
        api.saveRelated("/jw-mind/synthetic/related-note.md", "edited")

        val search = server.takeRequest()
        assertThat(search.url.encodedPath).isEqualTo("/randoread/api/watching/note/search")
        assertThat(search.url.queryParameter("q")).isEqualTo("rel a")
        assertThat(server.takeRequest().body?.utf8()).isEqualTo("""{"path":"/jw-mind/synthetic/related-note.md"}""")
        assertThat(server.takeRequest().url.queryParameter("path")).isEqualTo("/jw-mind/synthetic/related-note.md")
        assertThat(server.takeRequest().body?.utf8()).isEqualTo("""{"path":"/jw-mind/synthetic/related-note.md","content":"edited"}""")
    }

    @Test fun `an unsaved draft's references may be null`() = runBlocking {
        // Go encodes a nil slice as null: what /api/watching/note sends before the first save (found on the emulator).
        server.enqueue(MockResponse.Builder().body("""{"html":"<p>d</p>","raw":"d","path":"/p.md","exists":false,"references":null}""").build())
        assertThat(api.watchingNote().references).isEmpty()
    }

    @Test fun `a reply the app can't read is an IOException, which every caller handles, not a crash`() {
        server.enqueue(MockResponse.Builder().body("""{"html": 5""").build())
        assertThrows(java.io.IOException::class.java) { runBlocking { api.watchingNote() } }
    }

    // 05.16.02 (D50): the phone saves where the video got to.
    @Test fun `savePosition posts the video and whole seconds`() {
        server.enqueue(MockResponse.Builder().body("""{"status":"ok"}""").build())
        runBlocking { api.savePosition("synthVid01", 812) }
        val request = server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)
        assertThat(request).isNotNull()
        assertThat(request!!.method).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/watching/position")
        assertThat(request.body?.utf8()).isEqualTo("""{"videoID":"synthVid01","seconds":812}""")
    }
}
