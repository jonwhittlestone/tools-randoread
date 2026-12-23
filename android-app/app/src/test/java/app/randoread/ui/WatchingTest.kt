package app.randoread.ui

import app.randoread.Fixtures
import app.randoread.api.RandoreadApi
import app.randoread.api.WatchRecord
import app.randoread.api.WatchingState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

/** Watching It Later's behaviour, as static/app.js (design doc 05.09.06, S3 commit 3). */
class WatchingTest {
    private val server = MockWebServer().apply { start() }
    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
    private val slept = mutableListOf<Long>()
    private val progressDuringSleep = mutableListOf<String?>()
    private var unauthorized = false
    private lateinit var watching: Watching

    init {
        watching = Watching(
            api = RandoreadApi(server.url("/randoread/"), client) { "tok" },
            sleep = { slept += it; progressDuringSleep += watching.state.value.progress },
            onUnauthorized = { unauthorized = true },
        )
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun fixture(name: String, code: Int = 200) = respond(Fixtures.read(name), code)
    private fun status(done: Boolean = false, noneLeft: Boolean = false, percent: Double = 0.0, total: Long = 0, error: String = "") =
        respond("""{"running":${!done},"done":$done,"noneLeft":$noneLeft,"bytesTransferred":0,"totalBytes":$total,"percent":$percent,"error":"$error"}""")
    private fun requests() = List(server.requestCount) { server.takeRequest() }.map { it.method + " " + it.url.encodedPath + (it.url.query?.let { q -> "?$q" } ?: "") }
    private val state get() = watching.state.value

    private fun record(emoji: String = "", limit: Boolean = false) =
        WatchRecord(videoID = "v", title = "t", emoji = emoji, dailyLimitReached = limit, videoURL = "a", thumbnailURL = "b")

    // --- The Next button: recordHTML's rule ------------------------------------

    @Test fun `Next is disabled until the video is tagged`() {
        assertThat(NextButton.of(record(emoji = ""))).isEqualTo(NextButton("Get Next Video →", enabled = false))
        assertThat(NextButton.of(record(emoji = "🔥"))).isEqualTo(NextButton("Get Next Video →", enabled = true))
    }

    @Test fun `once today's video is used Next shows the clock, and untagged wins over that`() {
        assertThat(NextButton.of(record(emoji = "🔥", limit = true))).isEqualTo(NextButton("Get Next Video ⏰", enabled = false))
        assertThat(NextButton.of(record(emoji = "", limit = true))).isEqualTo(NextButton("Get Next Video →", enabled = false))
    }

    // --- Loading -----------------------------------------------------------------

    @Test fun `load shows the staged video`() = runBlocking {
        fixture("watching-staged.json")
        watching.load()
        assertThat(state.view?.state).isEqualTo(WatchingState.STAGED)
        assertThat(state.view?.record?.title).isEqualTo("A synthetic video")
        assertThat(state.loading).isFalse()
        assertThat(state.progress).isNull()
    }

    @Test fun `loading while a fetch is running follows it to the end`() = runBlocking {
        fixture("watching-fetching.json")
        status(percent = 10.0, total = 100)
        status(done = true)
        fixture("watching-staged.json")
        watching.load()
        assertThat(requests()).containsExactly(
            "GET /randoread/api/watching", "GET /randoread/api/watching/next/status",
            "GET /randoread/api/watching/next/status", "GET /randoread/api/watching",
        ).inOrder()
        assertThat(state.view?.state).isEqualTo(WatchingState.STAGED)
    }

    @Test fun `a failed load says so`() = runBlocking {
        respond("""{"error":"failed to reach watchitlater"}""", 502)
        watching.load()
        assertThat(state.error).isEqualTo("failed to reach watchitlater")
    }

    @Test fun `a 401 hands back to login`() = runBlocking {
        fixture("auth-invalid.json", 401)
        watching.load()
        assertThat(unauthorized).isTrue()
    }

    // --- Next and its progress -----------------------------------------------------

    @Test fun `Next polls every second, showing the percentage, then reloads`() = runBlocking {
        respond("""{"status":"started"}""")
        status()                                  // no size yet
        status(percent = 42.4, total = 1000)
        status(done = true, percent = 100.0, total = 1000)
        fixture("watching-staged.json")
        watching.next(record(emoji = "🔥"))
        assertThat(slept).containsExactly(1000L, 1000L).inOrder()
        assertThat(progressDuringSleep).containsExactly("Starting…", "42%").inOrder()
        assertThat(requests().first()).isEqualTo("POST /randoread/api/watching/next")
        assertThat(state.progress).isNull()
        assertThat(state.view?.state).isEqualTo(WatchingState.STAGED)
    }

    @Test fun `Next does nothing while its button is disabled`() = runBlocking {
        watching.next(record(emoji = ""))
        watching.next(record(emoji = "🔥", limit = true))
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test fun `a refused Next says why and starts no polling`() = runBlocking {
        respond("""{"error":"failed to start fetching the next video"}""", 502)
        watching.next(record(emoji = "🔥"))
        assertThat(state.message).isEqualTo("Failed to fetch the next video: failed to start fetching the next video")
        assertThat(server.requestCount).isEqualTo(1)
        assertThat(state.progress).isNull()
    }

    @Test fun `a job error stops polling and shows it`() = runBlocking {
        respond("""{"status":"started"}""")
        status(error = "yt-dlp exploded")
        watching.next(record(emoji = "🔥"))
        assertThat(state.progress).isEqualTo("Error: yt-dlp exploded")
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test fun `nothing left means caught up`() = runBlocking {
        respond("""{"status":"started"}""")
        status(noneLeft = true)
        watching.next(record(emoji = "🔥"))
        assertThat(state.view?.state).isEqualTo(WatchingState.CAUGHT_UP)
        assertThat(state.progress).isNull()
    }

    @Test fun `a dropped status check keeps polling`() = runBlocking {
        respond("""{"status":"started"}""")
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        status(done = true)
        fixture("watching-staged.json")
        watching.next(record(emoji = "🔥"))
        assertThat(state.view?.state).isEqualTo(WatchingState.STAGED)
    }

    // --- Emoji ---------------------------------------------------------------------

    @Test fun `choosing an emoji saves it and reloads`() = runBlocking {
        respond("""{"status":"ok"}""")
        fixture("watching-staged.json")
        watching.setEmoji(record(), "🔥")
        val sent = server.takeRequest()
        assertThat(sent.body?.utf8()).isEqualTo("""{"videoID":"v","emoji":"🔥"}""")
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/watching")
    }

    @Test fun `a failed emoji save says why`() = runBlocking {
        respond("""{"error":"failed to set emoji"}""", 502)
        watching.setEmoji(record(), "🔥")
        assertThat(state.message).isEqualTo("Failed to set emoji: failed to set emoji")
    }

    // --- History -------------------------------------------------------------------

    @Test fun `the breadcrumb opens the history list`() = runBlocking {
        fixture("watching-history.json")
        watching.openHistory()
        assertThat(state.showingHistory).isTrue()
        assertThat(state.history.map { it.label }).containsExactly("🔥 A synthetic older video", "An untagged-title synthetic video").inOrder()
        assertThat(state.history.map { it.date }).containsExactly("2026-12-10", "2026-12-01").inOrder()
    }

    @Test fun `an empty history says so`() = runBlocking {
        respond("""{"videos":[]}""")
        watching.openHistory()
        assertThat(state.error).isEqualTo("No categorized videos yet.")
    }

    @Test fun `staging an older video follows the job, then reloads without the stale check`() = runBlocking {
        respond("""{"status":"started"}""")
        status(done = true)
        fixture("watching-staged.json")
        watching.stage("synthVid02")
        assertThat(requests()).containsExactly(
            "POST /randoread/api/watching/stage/synthVid02",
            "GET /randoread/api/watching/next/status",
            "GET /randoread/api/watching?skipStaleCheck=1",
        ).inOrder()
        assertThat(state.showingHistory).isFalse()
    }

    @Test fun `a refused stage shows the server's words`() = runBlocking {
        respond("""{"error":"failed to stage video"}""", 502)
        watching.stage("x")
        assertThat(state.error).isEqualTo("failed to stage video")
        assertThat(state.progress).isNull()
    }

    // 05.11 (D22): with the keyboard up over the notes editor, the pills and
    // title hide and the paused video shrinks. Back can drop the keyboard
    // while the editor keeps focus, so it takes both.
    @Test fun `compact only while the editor has focus and the keyboard shows`() {
        assertThat(watching.state.value.compact(imeVisible = true)).isFalse()
        watching.editorFocus(true)
        assertThat(watching.state.value.compact(imeVisible = true)).isTrue()
        assertThat(watching.state.value.compact(imeVisible = false)).isFalse()
        watching.editorFocus(false)
        assertThat(watching.state.value.compact(imeVisible = true)).isFalse()
    }

    @Test fun `loading a video ends compact, as its editor is gone`() = runBlocking<Unit> {
        watching.editorFocus(true)
        fixture("watching-staged.json")
        watching.load()
        assertThat(watching.state.value.compact(imeVisible = true)).isFalse()
    }

}

class EmojisTest {
    private val js = java.io.File(System.getProperty("static.dir"), "emoji-picker.js").readText()
    private val webList = Regex("""\{ emoji: "([^"]+)", keywords: \[([^\]]*)\] \}""").findAll(js).map { m ->
        Emojis.Entry(m.groupValues[1], Regex("\"([^\"]+)\"").findAll(m.groupValues[2]).map { it.groupValues[1] }.toList())
    }.toList()

    @Test fun `the list is the web picker's EMOJI_LIST, in order`() {
        assertThat(webList).isNotEmpty()
        assertThat(Emojis.all).isEqualTo(webList)
    }

    @Test fun `search matches keywords or the emoji, ignoring case and spaces`() {
        assertThat(Emojis.search("  FIRE ").map { it.emoji }).containsExactly("🔥")
        assertThat(Emojis.search("🔥").map { it.emoji }).containsExactly("🔥")
        assertThat(Emojis.search("")).isEqualTo(Emojis.all)
        assertThat(Emojis.search("zzzznothing")).isEmpty()
    }
}
