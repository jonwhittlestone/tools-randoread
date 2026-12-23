package app.randoread.api

import app.randoread.Fixtures
import app.randoread.auth.Session
import com.google.common.truth.Truth.assertThat
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class RandoreadApiTest {
    private val server = MockWebServer()
    private lateinit var api: RandoreadApi

    @Before fun setUp() {
        server.start()
        // The real server lives under a path prefix, so the client must resolve relative to it.
        api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }
    }

    @After fun tearDown() = server.close()

    private fun respond(code: Int, fixture: String) =
        server.enqueue(MockResponse.Builder().code(code).body(Fixtures.read(fixture)).build())

    @Test fun `validate returns a session with the server's expiry`() = runBlocking {
        respond(200, "auth-valid.json")
        val session = api.validate("abc")
        assertThat(session).isEqualTo(Session("abc", Instant.parse("2027-01-12T09:30:00Z")))
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/auth")
    }

    @Test fun `validate passes the token as a query parameter`() = runBlocking {
        respond(200, "auth-valid.json")
        api.validate("a b")
        assertThat(server.takeRequest().url.queryParameter("token")).isEqualTo("a b")
    }

    @Test fun `validate of a wrong token is null`() = runBlocking {
        respond(401, "auth-invalid.json")
        assertThat(api.validate("nope")).isNull()
    }

    @Test fun `each section fetches its endpoint with the token header`() = runBlocking {
        for (section in Section.entries) {
            respond(200, "note.json")
            api.note(section)
            val request = server.takeRequest()
            assertThat(request.url.encodedPath).isEqualTo("/randoread/" + section.endpoint)
            assertThat(request.headers["X-Auth-Token"]).isEqualTo("tok")
        }
    }

    @Test fun `a note decodes title, html and path`() = runBlocking {
        respond(200, "note.json")
        val note = api.note(Section.DAILY)
        assertThat(note.title).isEqualTo("2026-12-23-W52-Wed.md")
        assertThat(note.html).contains("<h2>Gratitudes</h2>")
        assertThat(note.path).isEqualTo("/jw-mind/periodic/daily/2026-12-23-W52-Wed.md")
    }

    @Test fun `401 is Unauthorized so the app can return to login`() {
        respond(401, "auth-invalid.json")
        assertThrows(Unauthorized::class.java) { runBlocking { api.note(Section.RANDO) } }
    }

    @Test fun `other errors carry the server's message`() {
        respond(502, "error.json")
        val e = assertThrows(ApiException::class.java) { runBlocking { api.note(Section.DAILY) } }
        assertThat(e.status).isEqualTo(502)
        assertThat(e.message).isEqualTo("failed to fetch today's daily note")
    }

    @Test fun `dropbox status reads connected`() = runBlocking {
        respond(200, "dropbox-status.json")
        assertThat(api.dropboxConnected()).isTrue()
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/dropbox/status")
    }

    @Test fun `dropbox disconnect posts`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"status":"disconnected"}""").build())
        api.dropboxDisconnect()
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/dropbox/disconnect")
    }

    @Test fun `the dropbox connect page carries the token, for the browser`() {
        assertThat(api.dropboxAuthUrl().toString())
            .isEqualTo(server.url("/randoread/api/dropbox/auth?token=tok").toString())
    }

    @Test fun `email posts the note's path and title as JSON`() = runBlocking {
        respond(200, "email-sent.json")
        api.email(path = "/jw-mind/a.md", title = "a.md")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/randoread/api/email")
        assertThat(request.body?.utf8()).isEqualTo("""{"path":"/jw-mind/a.md","title":"a.md"}""")
    }
}
