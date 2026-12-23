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

/** S2 endpoints: clippings list, Send to RM2, oh-two status/draft/apply (design doc 05.09.06). */
class SendApiTest {
    private val server = MockWebServer()
    private lateinit var api: RandoreadApi

    @Before fun setUp() {
        server.start()
        api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }
    }

    @After fun tearDown() = server.close()

    private fun respond(code: Int, fixture: String) =
        server.enqueue(MockResponse.Builder().code(code).body(Fixtures.read(fixture)).build())

    @Test fun `clippings lists path, title and date, newest first as sent`() = runBlocking {
        respond(200, "clippings.json")
        val list = api.clippings()
        assertThat(list.map { it.title }).containsExactly("synthetic-newer", "synthetic-older").inOrder()
        assertThat(list[0]).isEqualTo(Clipping("/jw-mind/Clippings/synthetic-newer.md", "synthetic-newer", "2026-12-19 06:11"))
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/clippings")
    }

    @Test fun `send to RM2 posts path and title`() = runBlocking {
        respond(200, "rm2-sent.json")
        api.sendToRemarkable("/jw-mind/Clippings/a.md", "a")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/clippings/send-to-remarkable")
        assertThat(request.body?.utf8()).isEqualTo("""{"path":"/jw-mind/Clippings/a.md","title":"a"}""")
    }

    @Test fun `send to RM2 failure carries the server's message`() {
        server.enqueue(MockResponse.Builder().code(502).body("""{"error":"failed to deliver epub to reMarkable: timeout"}""").build())
        val e = assertThrows(ApiException::class.java) { runBlocking { api.sendToRemarkable("/p", "t") } }
        assertThat(e.message).isEqualTo("failed to deliver epub to reMarkable: timeout")
    }

    @Test fun `journal status reads available`() = runBlocking {
        respond(200, "journal-status.json")
        assertThat(api.journalAvailable()).isTrue()
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/journal/status")
    }

    @Test fun `journal draft posts text and local time, and decodes the draft`() = runBlocking {
        respond(200, "journal-draft.json")
        val draft = api.journalDraft("grateful for tea", "2026-12-23T08:30:00Z")
        assertThat(draft).isEqualTo(Draft("## 🙏Gratitudes", "1. A synthetic gratitude.", "Added to Gratitudes. Lovely."))
        val request = server.takeRequest()
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/journal/draft")
        assertThat(request.body?.utf8()).isEqualTo("""{"userText":"grateful for tea","nowIso":"2026-12-23T08:30:00Z"}""")
    }

    @Test fun `a 429 from draft is Busy, with the server's words`() {
        respond(429, "journal-busy.json")
        val e = assertThrows(Busy::class.java) { runBlocking { api.journalDraft("x", "2026-12-23T08:30:00Z") } }
        assertThat(e.message).isEqualTo("oh-two is busy, try again in a moment")
    }

    @Test fun `apply without a photo sends the form fields and its applyID`() = runBlocking {
        respond(200, "journal-apply.json")
        val applied = api.journalApply("## 🙏Gratitudes", "1. x", "2026-12-23T08:30:00Z", image = null, applyID = "draft-1")
        assertThat(applied.path).isEqualTo("/jw-mind/periodic/daily/2026-12-23-W52-Wed.md")
        val request = server.takeRequest()
        assertThat(request.headers["Content-Type"]).startsWith("multipart/form-data")
        val body = request.body!!.utf8()
        assertThat(body).contains("name=\"heading\"\r\n\r\n## 🙏Gratitudes\r\n")
        assertThat(body).contains("name=\"insertionMarkdown\"\r\n\r\n1. x\r\n")
        assertThat(body).contains("name=\"nowIso\"\r\n\r\n2026-12-23T08:30:00Z\r\n")
        assertThat(body).contains("name=\"applyID\"\r\n\r\ndraft-1\r\n")
        assertThat(body).doesNotContain("name=\"image\"")
    }

    @Test fun `apply with a photo adds it as the image part`() = runBlocking {
        respond(200, "journal-apply.json")
        api.journalApply("## H", "x", "2026-12-23T08:30:00Z", Upload("tree.jpg", "image/jpeg", byteArrayOf(1, 2, 3)), "draft-1")
        val body = server.takeRequest().body!!.utf8()
        assertThat(body).contains("name=\"image\"; filename=\"tree.jpg\"")
        assertThat(body).contains("Content-Type: image/jpeg")
    }

    @Test fun `apply 422 explains the heading moved`() {
        server.enqueue(MockResponse.Builder().code(422).body("""{"error":"heading no longer found in today's note — try again"}""").build())
        val e = assertThrows(ApiException::class.java) { runBlocking { api.journalApply("## H", "x", "now", null, "draft-1") } }
        assertThat(e.status).isEqualTo(422)
        assertThat(e.message).isEqualTo("heading no longer found in today's note — try again")
    }
}
