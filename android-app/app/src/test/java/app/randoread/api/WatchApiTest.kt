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
