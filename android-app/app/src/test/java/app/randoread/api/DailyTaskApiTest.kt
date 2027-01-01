package app.randoread.api

import app.randoread.Fixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test

/** Ticking a Daily checklist item (design doc 05.18, D59–D61). */
class DailyTaskApiTest {
    private val server = MockWebServer().apply { start() }
    private val api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }

    @After fun tearDown() = server.close()

    @Test fun `a tick posts the path, number, state and key, and returns the note`() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Fixtures.read("note.json")).build())
        val note = api.setDailyCheckbox("/jw-mind/periodic/daily/d.md", 3, checked = true, key = "abcd1234")
        val r = server.takeRequest()
        assertThat(r.method).isEqualTo("POST")
        assertThat(r.url.encodedPath).isEqualTo("/randoread/api/daily/checkbox")
        assertThat(r.headers["X-Auth-Token"]).isEqualTo("tok")
        assertThat(r.body?.utf8()).isEqualTo("""{"path":"/jw-mind/periodic/daily/d.md","index":3,"checked":true,"key":"abcd1234"}""")
        assertThat(note.title).isEqualTo("2026-12-23-W52-Wed.md")
    }

    @Test fun `a changed note comes back as a 409`() {
        server.enqueue(MockResponse.Builder().code(409).body("""{"error":"the note changed; reload it"}""").build())
        val e = assertThrows(ApiException::class.java) { runBlocking { api.setDailyCheckbox("/p", 0, true, "k") } }
        assertThat(e.status).isEqualTo(409)
    }
}
