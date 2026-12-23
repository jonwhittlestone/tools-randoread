package app.randoread.ui

import app.randoread.Fixtures
import app.randoread.api.Clipping
import app.randoread.api.RandoreadApi
import app.randoread.api.Section
import app.randoread.auth.Session
import com.google.common.truth.Truth.assertThat
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

/** The Clippings breadcrumb → list → Send to RM2 (design doc 05.09.06, S2 commit 2). */
class ClippingsModelTest {
    private val server = MockWebServer().apply { start() }
    private val store = MemoryStore().apply { session = Session("tok", Instant.parse("2027-01-12T09:30:00Z")) }
    private val slept = mutableListOf<Long>()
    private var labelsDuringSleep: Map<String, String> = emptyMap()
    private lateinit var model: AppModel

    init {
        model = AppModel(
            api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" },
            store = store,
            clock = { Instant.parse("2026-12-23T10:00:00Z") },
            sleep = { ms -> slept += ms; labelsDuringSleep = model.state.value.rm2 },
        )
    }

    @After fun tearDown() = server.close()

    private fun respond(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private val state get() = model.state.value
    private val clippedNote = """{"title":"Clippings / synthetic-newer","html":"<p>x</p>","path":"/jw-mind/Clippings/synthetic-newer.md"}"""
    private val newer = Clipping("/jw-mind/Clippings/synthetic-newer.md", "synthetic-newer", "2026-12-19 06:11")

    private suspend fun onClipped() {
        respond(200, clippedNote)
        model.select(Section.CLIPPED)
    }

    @Test fun `clipped titles offer the Clippings breadcrumb, Daily does not`() = runBlocking {
        onClipped()
        assertThat(state.clippingsBreadcrumb).isTrue()
        respond(200, Fixtures.read("note.json"))
        model.select(Section.DAILY)
        assertThat(state.clippingsBreadcrumb).isFalse()
    }

    @Test fun `the breadcrumb opens the clippings list`() = runBlocking {
        onClipped()
        respond(200, Fixtures.read("clippings.json"))
        model.openClippings()
        assertThat(state.view).isEqualTo(View.CLIPPINGS)
        assertThat(state.clippings.map { it.title }).containsExactly("synthetic-newer", "synthetic-older").inOrder()
        server.takeRequest()
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/clippings")
    }

    @Test fun `a failed list shows the server's error`() = runBlocking {
        onClipped()
        respond(502, """{"error":"failed to list clippings"}""")
        model.openClippings()
        assertThat(state.error).isEqualTo("failed to list clippings")
    }

    @Test fun `an empty list says so, as on the web`() = runBlocking {
        onClipped()
        respond(200, """{"clippings":[]}""")
        model.openClippings()
        assertThat(state.error).isEqualTo("No clippings in the last 3 months.")
    }

    @Test fun `choosing a section leaves the list`() = runBlocking {
        onClipped()
        respond(200, Fixtures.read("clippings.json"))
        model.openClippings()
        respond(200, Fixtures.read("note.json"))
        model.select(Section.DAILY)
        assertThat(state.view).isEqualTo(View.NOTE)
    }

    @Test fun `Send to RM2 shows Sending, then Sent, then resets after 3 seconds`() = runBlocking {
        onClipped()
        respond(200, Fixtures.read("rm2-sent.json"))
        model.sendToRemarkable(newer)
        assertThat(labelsDuringSleep[newer.path]).isEqualTo("Sent ✓")
        assertThat(slept).containsExactly(3000L)
        assertThat(state.rm2Label(newer)).isEqualTo("Send to RM2")
    }

    @Test fun `Send to RM2 failure shows the reason, then resets`() = runBlocking {
        onClipped()
        respond(502, """{"error":"failed to deliver epub to reMarkable: timeout"}""")
        model.sendToRemarkable(newer)
        assertThat(labelsDuringSleep[newer.path]).isEqualTo("failed to deliver epub to reMarkable: timeout")
        assertThat(state.rm2Label(newer)).isEqualTo("Send to RM2")
    }

    @Test fun `a row that is sending can't be sent again`() = runBlocking {
        onClipped()
        respond(200, Fixtures.read("rm2-sent.json"))
        model = AppModel(
            api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" },
            store = store,
            sleep = { model.sendToRemarkable(newer) }, // a second tap while "Sent ✓" shows
        )
        model.sendToRemarkable(newer)
        server.takeRequest()
        assertThat(server.requestCount).isEqualTo(2) // onClipped + one send
    }
}
