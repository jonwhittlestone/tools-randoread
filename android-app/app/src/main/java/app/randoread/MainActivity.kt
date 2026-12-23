package app.randoread

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import app.randoread.api.RandoreadApi
import app.randoread.ui.App
import app.randoread.ui.AppModel
import app.randoread.ui.Journal
import app.randoread.ui.Watching
import app.randoread.ui.Screen
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

class MainActivity : ComponentActivity() {
    private lateinit var model: AppModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val store = PrefsStore(this)
        val client = (application as RandoreadApp).httpClient
        val api = RandoreadApi(BASE_URL.toHttpUrl(), client) { store.session?.token }
        model = AppModel(api, store)
        val journal = Journal(api, onUnauthorized = { model.logout("Your login has expired. Paste the new login link.") })
        val watching = Watching(api, onUnauthorized = { model.logout("Your login has expired. Paste the new login link.") })
        setContent { App(model, journal, watching) }
        lifecycleScope.launch {
            val link = intent?.dataString
            if (link != null && link.startsWith("randoread://login")) model.login(link) else model.start()
        }
    }

    /** `make login-phone` (or tapping a randoread://login link) while the app is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val link = intent.dataString ?: return
        if (link.startsWith("randoread://login")) lifecycleScope.launch { model.login(link) }
    }

    /** Back from the browser after Connect Dropbox: show the new status. */
    override fun onResume() {
        super.onResume()
        if (model.state.value.screen == Screen.READING) lifecycleScope.launch { model.refreshDropbox() }
    }

    companion object {
        const val BASE_URL = "https://howapped.zapto.org/randoread/"
    }
}

/** One OkHttp client for the API and for images (Coil), so they share connections. */
class RandoreadApp : android.app.Application(), coil3.SingletonImageLoader.Factory {
    val httpClient: OkHttpClient by lazy { OkHttpClient() }

    override fun newImageLoader(context: coil3.PlatformContext): coil3.ImageLoader =
        coil3.ImageLoader.Builder(context)
            .components { add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { httpClient })) }
            .build()
}
