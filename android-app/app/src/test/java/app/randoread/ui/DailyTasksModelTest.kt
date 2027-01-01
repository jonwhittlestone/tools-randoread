package app.randoread.ui

import app.randoread.api.RandoreadApi
import app.randoread.api.Section
import app.randoread.auth.Session
import app.randoread.render.Block.ListItem
import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test

/** Ticking a Daily checklist item from the app (design doc 05.18, D59–D61). Synthetic notes only. */
class DailyTasksModelTest {
    private val server = MockWebServer().apply { start() }
    private val store = MemoryStore().apply { session = Session("tok", Instant.parse("2027-01-12T09:30:00Z")) }
    private val model = AppModel(
        api = RandoreadApi(server.url("/randoread/"), OkHttpClient()) { store.session?.token },
        store = store,
        clock = { Instant.parse("2026-12-23T10:00:00Z") },
    )

    @After fun tearDown() = server.close()

    private val path = "/jw-mind/periodic/daily/2026-12-23-W52-Wed.md"
    private fun note(firstChecked: Boolean) = """{"title":"2026-12-23-W52-Wed.md","path":"$path","html":"<ul>\n<li><input ${if (firstChecked) """checked=\"\" """ else ""}disabled=\"\" type=\"checkbox\" data-task-index=\"0\" data-task-key=\"aaaa1111\"> Potatoes</li>\n<li><input disabled=\"\" type=\"checkbox\" data-task-index=\"1\" data-task-key=\"bbbb2222\"> Onion</li>\n</ul>\n<p>plain</p>\n"}"""
    private fun respond(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private val state get() = model.state.value
    private fun item(i: Int) = state.blocks[i] as ListItem

    private suspend fun openDaily() {
        respond(200, note(firstChecked = false))
        model.select(Section.DAILY)
        server.takeRequest(2, TimeUnit.SECONDS)
    }

    @Test fun `a tick posts the item and shows it ticked`() = runBlocking {
        openDaily()
        respond(200, note(firstChecked = true))
        model.tickTask(0, checked = true)
        val r = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertThat(r.url.encodedPath).isEqualTo("/randoread/api/daily/checkbox")
        assertThat(r.body?.utf8()).isEqualTo("""{"path":"$path","index":0,"checked":true,"key":"aaaa1111"}""")
        assertThat(state.notice).isNull()
        assertThat(item(0).checked).isTrue()
    }

    @Test fun `a failed save flips it back and says so`() = runBlocking {
        openDaily()
        respond(502, """{"error":"failed to save today's daily note"}""")
        model.tickTask(0, checked = true)
        assertThat(item(0).checked).isFalse()
        assertThat(state.notice).contains("Couldn't save")
    }

    @Test fun `a 409 reloads Daily`() = runBlocking {
        openDaily()
        respond(409, """{"error":"the note changed; reload it"}""")
        respond(200, note(firstChecked = false))
        model.tickTask(0, checked = true)
        server.takeRequest(2, TimeUnit.SECONDS)
        assertThat(server.takeRequest(2, TimeUnit.SECONDS)!!.url.encodedPath).isEqualTo("/randoread/api/daily")
        assertThat(item(0).checked).isFalse()
        assertThat(state.notice).contains("changed")
    }

    @Test fun `a block that isn't a task sends nothing`() = runBlocking {
        openDaily()
        model.tickTask(2, checked = true)
        assertThat(server.takeRequest(300, TimeUnit.MILLISECONDS)).isNull()
    }
}
