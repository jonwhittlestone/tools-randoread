package app.randoread.ui

import app.randoread.Fixtures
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

class AppModelTest {
    private val server = MockWebServer().apply { start() }
    private val now = Instant.parse("2026-12-23T10:00:00Z")
    private val store = MemoryStore()
    private val model = AppModel(
        api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { store.session?.token },
        store = store,
        clock = { now },
    )

    @After fun tearDown() = server.close()

    private fun respond(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun respondFixture(code: Int, name: String) = respond(code, Fixtures.read(name))
    private val state get() = model.state.value
    private val validSession = Session("tok", Instant.parse("2027-01-12T09:30:00Z"))

    // --- Starting and logging in --------------------------------------------

    @Test fun `without a session the app starts at login`() = runBlocking {
        model.start()
        assertThat(state.screen).isEqualTo(Screen.LOGIN)
    }

    @Test fun `an expired session starts at login and is forgotten`() = runBlocking {
        store.session = Session("tok", now)
        model.start()
        assertThat(state.screen).isEqualTo(Screen.LOGIN)
        assertThat(store.session).isNull()
    }

    @Test fun `a valid session opens Daily the first time`() = runBlocking {
        store.session = validSession
        respondFixture(200, "note.json")
        model.start()
        assertThat(state.screen).isEqualTo(Screen.READING)
        assertThat(state.section).isEqualTo(Section.DAILY)
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/daily")
    }

    @Test fun `the last section is remembered`() = runBlocking {
        store.session = validSession
        store.lastSection = "rando-clipped"
        respondFixture(200, "note.json")
        model.start()
        assertThat(state.section).isEqualTo(Section.RANDO_CLIPPED)
    }

    @Test fun `logging in with a link validates, stores the session and opens Daily`() = runBlocking {
        respondFixture(200, "auth-valid.json")
        respondFixture(200, "note.json")
        model.login("https://howapped.zapto.org/randoread/?token=tok")
        assertThat(store.session).isEqualTo(validSession)
        assertThat(state.screen).isEqualTo(Screen.READING)
    }

    @Test fun `logging in with nothing usable explains, without calling the server`() = runBlocking {
        model.login("   ")
        assertThat(state.loginError).isEqualTo("Paste the login link or token.")
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test fun `a rejected token explains`() = runBlocking {
        respondFixture(401, "auth-invalid.json")
        model.login("wrong")
        assertThat(state.screen).isEqualTo(Screen.LOGIN)
        assertThat(state.loginError).isEqualTo("That token isn't valid, or has expired.")
    }

    // --- Reading ----------------------------------------------------------

    private suspend fun loggedIn() {
        store.session = validSession
        respondFixture(200, "note.json")
        model.start()
        server.takeRequest()
    }

    @Test fun `a loaded note has its title and parsed blocks`() = runBlocking {
        loggedIn()
        assertThat(state.note?.title).isEqualTo("2026-12-23-W52-Wed.md")
        assertThat(state.blocks).isNotEmpty()
        assertThat(state.error).isNull()
    }

    @Test fun `Daily opens with every ## folded`() = runBlocking {
        loggedIn()
        assertThat(state.folding.anyExpanded(state.blocks, 2)).isFalse()
    }

    @Test fun `other sections open unfolded`() = runBlocking {
        loggedIn()
        respondFixture(200, "note.json")
        model.select(Section.RANDO)
        assertThat(state.folding.anyExpanded(state.blocks, 2)).isTrue()
        assertThat(store.lastSection).isEqualTo("rando")
    }

    @Test fun `the title toggles all sections, on Daily only`() = runBlocking {
        loggedIn()
        model.toggleAllFromTitle()
        assertThat(state.folding.anyExpanded(state.blocks, 2)).isTrue()
        respondFixture(200, "note.json")
        model.select(Section.CLIPPED)
        val before = state.folding
        model.toggleAllFromTitle()
        assertThat(state.folding).isEqualTo(before)
    }

    @Test fun `tapping a heading folds just that one`() = runBlocking {
        loggedIn()
        model.toggleFold(0)
        assertThat(state.folding.isFolded(0)).isFalse()
    }

    @Test fun `a server error is shown in place of the note`() = runBlocking {
        loggedIn()
        respondFixture(502, "error.json")
        model.select(Section.DAILY)
        assertThat(state.error).isEqualTo("failed to fetch today's daily note")
        assertThat(state.note).isNull()
    }

    @Test fun `no network is a readable error, not a crash`() = runBlocking {
        loggedIn()
        server.close()
        model.select(Section.RANDO)
        assertThat(state.error).isEqualTo("Couldn't reach randoread. Check the connection and try again.")
    }

    @Test fun `a 401 while reading logs out`() = runBlocking {
        loggedIn()
        respondFixture(401, "auth-invalid.json")
        model.select(Section.RANDO)
        assertThat(state.screen).isEqualTo(Screen.LOGIN)
        assertThat(state.loginError).isEqualTo("Your login has expired. Paste the new login link.")
        assertThat(store.session).isNull()
    }

    // --- Menu -------------------------------------------------------------

    @Test fun `menu shows the Dropbox status`() = runBlocking {
        loggedIn()
        respondFixture(200, "dropbox-status.json")
        model.refreshDropbox()
        assertThat(state.dropbox).isEqualTo("Dropbox: connected")
        assertThat(state.dropboxConnected).isTrue()
    }

    @Test fun `email sends the note on screen and reports`() = runBlocking {
        loggedIn()
        respondFixture(200, "email-sent.json")
        model.email()
        assertThat(server.takeRequest().body?.utf8())
            .isEqualTo("""{"path":"/jw-mind/periodic/daily/2026-12-23-W52-Wed.md","title":"2026-12-23-W52-Wed.md"}""")
        assertThat(state.emailStatus).isEqualTo("Sent!")
    }

    @Test fun `email failure shows the server's reason`() = runBlocking {
        loggedIn()
        respond(502, """{"error":"failed to fetch the note to email"}""")
        model.email()
        assertThat(state.emailStatus).isEqualTo("failed to fetch the note to email")
    }

    // --- Sharing a photo to randoread (05.12, D23, D25) ---------------------

    @Test fun `a share while reading Watching switches to Daily`() = runBlocking<Unit> {
        store.session = validSession
        store.lastSection = "watching"
        model.start()
        respondFixture(200, "note.json")
        model.shareArrived()
        assertThat(state.section).isEqualTo(Section.DAILY)
        assertThat(state.view).isEqualTo(View.NOTE)
        assertThat(server.takeRequest().url.encodedPath).isEqualTo("/randoread/api/daily")
    }

    @Test fun `a share before the app starts lands on Daily, not the last section`() = runBlocking<Unit> {
        store.session = validSession
        store.lastSection = "rando-clipped"
        model.shareArrived()
        assertThat(server.requestCount).isEqualTo(0)
        respondFixture(200, "note.json")
        model.start()
        assertThat(state.section).isEqualTo(Section.DAILY)
    }

    @Test fun `a share while logged out waits, then login lands on Daily`() = runBlocking<Unit> {
        store.lastSection = "rando-clipped"
        model.start()
        model.shareArrived()
        assertThat(state.screen).isEqualTo(Screen.LOGIN)
        assertThat(server.requestCount).isEqualTo(0)
        respondFixture(200, "auth-valid.json")
        respondFixture(200, "note.json")
        model.login("tok")
        assertThat(state.section).isEqualTo(Section.DAILY)
    }

    @Test fun `after a share has landed, a later start uses the last section again`() = runBlocking<Unit> {
        store.session = validSession
        model.shareArrived()
        respondFixture(200, "note.json")
        model.start()
        store.lastSection = "rando-clipped"
        respondFixture(200, "note.json")
        model.start()
        assertThat(state.section).isEqualTo(Section.RANDO_CLIPPED)
    }
}

/** Watching It Later is a section, but its view is the Watching model's, not a note (05.09.06, S3). */
class WatchingSectionTest {
    private val server = MockWebServer().apply { start() }
    private val store = MemoryStore().apply { session = Session("tok", Instant.parse("2027-01-12T09:30:00Z")) }
    private val model = AppModel(RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }, store, clock = { Instant.parse("2026-12-23T10:00:00Z") })

    @After fun tearDown() = server.close()

    @Test fun `choosing Watching fetches no note and is remembered`() = runBlocking {
        model.select(Section.WATCHING)
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(model.state.value.section).isEqualTo(Section.WATCHING)
        assertThat(model.state.value.loading).isFalse()
        assertThat(store.lastSection).isEqualTo("watching")
    }

    @Test fun `Watching is the fifth pill, after the note sections`() {
        assertThat(Section.entries.last()).isEqualTo(Section.WATCHING)
        assertThat(Section.WATCHING.label).isEqualTo("Watching it Later 👀")
        assertThat(Section.fromKey("watching")).isEqualTo(Section.WATCHING)
    }
}

class MemoryStore : Store {
    override var session: Session? = null
    override var lastSection: String? = null
}

class AfterApplyTest {
    private val server = MockWebServer().apply { start() }
    private val store = MemoryStore().apply { session = Session("tok", Instant.parse("2027-01-12T09:30:00Z")) }
    private val model = AppModel(RandoreadApi(server.url("/randoread/"), OkHttpClient()) { "tok" }, store)

    @After fun tearDown() = server.close()

    @Test fun `after an apply Daily reloads with only the changed section open, scrolled to`() = runBlocking {
        val html = "<h2>🙏Gratitudes</h2><p>g</p><h2>🗨 Log</h2><p>l</p>"
        server.enqueue(MockResponse.Builder().body("""{"title":"d.md","html":"$html","path":"/p"}""").build())
        model.reloadDailyRevealing("## 🗨 Log")
        val state = model.state.value
        assertThat(state.section).isEqualTo(Section.DAILY)
        assertThat(state.folding.isFolded(0)).isTrue()
        assertThat(state.folding.isFolded(2)).isFalse()
        assertThat(state.scrollTo).isEqualTo(2)
    }
}
