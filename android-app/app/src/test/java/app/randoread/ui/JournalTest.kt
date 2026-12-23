package app.randoread.ui

import app.randoread.Fixtures
import app.randoread.api.RandoreadApi
import app.randoread.api.Upload
import com.google.common.truth.Truth.assertThat
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

/** The oh-two bar's behaviour, as static/journal.js (design doc 05.09.06, S2 commit 3, D10). */
class JournalTest {
    private val server = MockWebServer().apply { start() }
    private val slept = mutableListOf<Long>()
    private var statusDuringSleep = mutableListOf<String>()
    private var unauthorized = false
    // The app retries dropped connections itself, so OkHttp must not retry them silently first.
    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
    private val now = OffsetDateTime.parse("2026-12-23T08:30:05+01:00")
    private lateinit var journal: Journal
    private var ids = 0

    init {
        journal = Journal(
            api = RandoreadApi(server.url("/randoread/"), client) { "tok" },
            clock = { now },
            sleep = { ms -> slept += ms; statusDuringSleep += journal.state.value.status },
            onUnauthorized = { unauthorized = true },
            newApplyID = { "draft-${++ids}" },
        )
    }

    @After fun tearDown() = server.close()

    private fun respond(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun dropConnection() = server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
    private val state get() = journal.state.value

    private suspend fun ready(text: String = "grateful for tea") {
        respond(200, Fixtures.read("journal-status.json"))
        journal.refreshAvailability()
        server.takeRequest()
        journal.edit(text)
    }

    @Test fun `local time is sent with its UTC offset, as the web's localIso`() {
        assertThat(Journal.localIso(now)).isEqualTo("2026-12-23T08:30:05+01:00")
        assertThat(Journal.localIso(OffsetDateTime.parse("2026-06-01T23:59:59Z"))).isEqualTo("2026-06-01T23:59:59+00:00")
    }

    @Test fun `unreachable oh-two disables the bar with the web's message`() = runBlocking {
        respond(200, """{"available":false}""")
        journal.refreshAvailability()
        assertThat(state.available).isFalse()
        assertThat(state.unavailableMessage).isEqualTo("oh-two isn’t reachable — doylestone02 may be off the Tailscale network.")
    }

    @Test fun `a failed status check counts as unavailable`() = runBlocking {
        respond(500, "{}")
        journal.refreshAvailability()
        assertThat(state.available).isFalse()
    }

    @Test fun `send drafts the text with local time, clears the input and opens the confirm`() = runBlocking {
        ready()
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        assertThat(server.takeRequest().body?.utf8()).isEqualTo("""{"userText":"grateful for tea","nowIso":"2026-12-23T08:30:05+01:00"}""")
        assertThat(state.text).isEmpty()
        assertThat(state.pending?.draft?.reply).isEqualTo("Added to Gratitudes. Lovely.")
        assertThat(state.sending).isFalse()
    }

    @Test fun `blank text or an unavailable bar sends nothing`() = runBlocking {
        ready(text = "   ")
        journal.send()
        assertThat(server.requestCount).isEqualTo(1) // just the status check
    }

    @Test fun `send while a draft is in flight is ignored`() = runBlocking {
        ready()
        // Press Enter again while the first draft is waiting to retry.
        journal = Journal(
            api = RandoreadApi(server.url("/randoread/"), client) { "tok" },
            clock = { now },
            sleep = { journal.send() },
        )
        respond(200, Fixtures.read("journal-status.json"))
        journal.refreshAvailability()
        journal.edit("once")
        dropConnection()
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        // status, status, the dropped draft and its retry: no second draft.
        assertThat(server.requestCount).isEqualTo(4)
        assertThat(state.pending).isNotNull()
    }

    @Test fun `busy oh-two shows the server's words and keeps the text`() = runBlocking {
        ready()
        respond(429, Fixtures.read("journal-busy.json"))
        journal.send()
        assertThat(state.status).isEqualTo("oh-two is busy, try again in a moment")
        assertThat(state.text).isEqualTo("grateful for tea")
        assertThat(state.pending).isNull()
    }

    @Test fun `a dropped connection retries after 0_5, 1_5 and 3 seconds, saying so`() = runBlocking {
        ready()
        repeat(2) { dropConnection() }
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        assertThat(slept).containsExactly(500L, 1500L).inOrder()
        assertThat(statusDuringSleep).containsExactly(
            "Connection hiccup, retrying… (1/3)",
            "Connection hiccup, retrying… (2/3)",
        ).inOrder()
        assertThat(state.pending).isNotNull()
    }

    @Test fun `giving up after three retries says oh-two couldn't be reached`() = runBlocking {
        ready()
        repeat(4) { dropConnection() }
        journal.send()
        assertThat(slept).containsExactly(500L, 1500L, 3000L).inOrder()
        assertThat(state.status).isEqualTo("Failed to reach oh-two.")
    }

    @Test fun `an attached photo travels with the draft and is cleared from the bar`() = runBlocking {
        ready()
        journal.attach(Upload("tree.jpg", "image/jpeg", byteArrayOf(1)))
        assertThat(state.placeholder).isEqualTo(Journal.CAPTION_PLACEHOLDER)
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        assertThat(state.image).isNull()
        assertThat(state.placeholder).isEqualTo(Journal.DEFAULT_PLACEHOLDER)
        assertThat(state.pending?.image?.name).isEqualTo("tree.jpg")
    }

    @Test fun `cancel closes the confirm without writing`() = runBlocking {
        ready()
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        journal.cancel()
        assertThat(state.pending).isNull()
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test fun `OK applies with the draft's own time and photo, and returns the heading`() = runBlocking {
        ready()
        journal.attach(Upload("tree.jpg", "image/jpeg", byteArrayOf(1)))
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        respond(200, Fixtures.read("journal-apply.json"))
        val heading = journal.confirm()
        assertThat(heading).isEqualTo("## 🙏Gratitudes")
        assertThat(state.pending).isNull()
        server.takeRequest() // the draft (ready() already took the status check)
        val body = server.takeRequest().body!!.utf8()
        assertThat(body).contains("name=\"nowIso\"\r\n\r\n2026-12-23T08:30:05+01:00\r\n")
        assertThat(body).contains("filename=\"tree.jpg\"")
    }

    @Test fun `a failed apply keeps the confirm open with the reason`() = runBlocking {
        ready()
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        respond(422, """{"error":"heading no longer found in today's note — try again"}""")
        assertThat(journal.confirm()).isNull()
        assertThat(state.pending?.message).isEqualTo("heading no longer found in today's note — try again")
        assertThat(state.applying).isFalse()
    }

    @Test fun `a 401 hands back to login`() = runBlocking {
        ready()
        respond(401, Fixtures.read("auth-invalid.json"))
        journal.send()
        assertThat(unauthorized).isTrue()
    }

    // --- A photo shared to randoread (05.12, D23) ---------------------------

    private val photo = Upload("cat.jpg", "image/jpeg", byteArrayOf(1, 2, 3))

    @Test fun `a shared photo is attached, the typed text kept, and the caption asked for`() {
        journal.edit("half a thought")
        journal.attachShared(ImagePick.Picked.Image(photo))
        assertThat(state.image).isEqualTo(photo)
        assertThat(state.text).isEqualTo("half a thought")
        assertThat(state.placeholder).isEqualTo(Journal.CAPTION_PLACEHOLDER)
        assertThat(state.focusCaption).isEqualTo(1)
    }

    @Test fun `each share asks for the caption again`() {
        journal.attachShared(ImagePick.Picked.Image(photo))
        journal.attachShared(ImagePick.Picked.Image(photo))
        assertThat(state.focusCaption).isEqualTo(2)
    }

    @Test fun `a refused share says why and asks for nothing`() {
        journal.attachShared(ImagePick.Picked.Refused(ImagePick.TOO_LARGE))
        assertThat(state.image).isNull()
        assertThat(state.status).isEqualTo(ImagePick.TOO_LARGE)
        assertThat(state.focusCaption).isEqualTo(0)
    }

    // --- One applyID per draft (05.13) ----------------------------------------

    private fun applyIDOf(body: String) = Regex("name=\"applyID\"\r\n\r\n([^\r]*)\r\n").find(body)?.groupValues?.get(1)

    @Test fun `a retried apply sends the same applyID`() = runBlocking<Unit> {
        ready()
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        dropConnection()
        respond(200, Fixtures.read("journal-apply.json"))
        assertThat(journal.confirm()).isNotNull()
        server.takeRequest() // the draft
        val first = applyIDOf(server.takeRequest().body!!.utf8())
        val retry = applyIDOf(server.takeRequest().body!!.utf8())
        assertThat(first).isEqualTo("draft-1")
        assertThat(retry).isEqualTo("draft-1")
    }

    @Test fun `OK again after a failure reuses the applyID, and the next draft gets a new one`() = runBlocking<Unit> {
        ready()
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        respond(502, """{"error":"failed to save today's daily note"}""")
        assertThat(journal.confirm()).isNull()
        respond(200, Fixtures.read("journal-apply.json"))
        assertThat(journal.confirm()).isNotNull()
        journal.edit("another")
        respond(200, Fixtures.read("journal-draft.json"))
        journal.send()
        respond(200, Fixtures.read("journal-apply.json"))
        journal.confirm()
        server.takeRequest() // the first draft
        assertThat(applyIDOf(server.takeRequest().body!!.utf8())).isEqualTo("draft-1")
        assertThat(applyIDOf(server.takeRequest().body!!.utf8())).isEqualTo("draft-1")
        server.takeRequest() // the second draft
        assertThat(applyIDOf(server.takeRequest().body!!.utf8())).isEqualTo("draft-2")
    }
}
