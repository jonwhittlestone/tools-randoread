package app.randoread

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import app.randoread.api.RandoreadApi
import app.randoread.ui.App
import app.randoread.ui.AppModel
import app.randoread.ui.ImagePick
import app.randoread.ui.Journal
import app.randoread.ui.Watching
import app.randoread.ui.imageItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.randoread.ui.Screen
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

class MainActivity : ComponentActivity() {
    private lateinit var model: AppModel
    private lateinit var journal: Journal

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val store = PrefsStore(this)
        val client = (application as RandoreadApp).httpClient
        val api = RandoreadApi(BASE_URL.toHttpUrl(), client) { store.session?.token }
        model = AppModel(api, store)
        journal = Journal(api, onUnauthorized = { model.logout("Your login has expired. Paste the new login link.") })
        val watching = Watching(api, onUnauthorized = { model.logout("Your login has expired. Paste the new login link.") })
        setContent { App(model, journal, watching) }
        // A recreated activity (e.g. rotation) gets its first intent again: take a share only once.
        val share = if (savedInstanceState == null) sharedPhoto(intent) else null
        lifecycleScope.launch {
            if (share != null) model.shareArrived()
            val link = intent?.dataString
            if (link != null && link.startsWith("randoread://login")) model.login(link) else model.start()
        }
        share?.let(::attach)
    }

    /** `make login-phone` (or tapping a randoread://login link) while the app is open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedPhoto(intent)?.let { share ->
            lifecycleScope.launch { model.shareArrived() }
            attach(share)
            return
        }
        val link = intent.dataString ?: return
        if (link.startsWith("randoread://login")) lifecycleScope.launch { model.login(link) }
    }

    /** One photo shared to randoread (design doc 05.12): its content URI and the type the sender gave. */
    private class SharedPhoto(val uri: Uri, val type: String?)

    private fun sharedPhoto(intent: Intent?): SharedPhoto? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return null
        return SharedPhoto(uri, intent.type)
    }

    /** Read now, while the sender's read grant holds; attached like 📎 (20 MB limit), with the caption box asked for. */
    private fun attach(share: SharedPhoto) = lifecycleScope.launch {
        val picked = withContext(Dispatchers.IO) {
            val item = contentResolver.imageItem(share.uri)
            val typed = if (item.mime == null) ImagePick.Item(share.type, item.name, item.size, item.read) else item
            runCatching { ImagePick.first(listOf(typed)) }.getOrElse { ImagePick.Picked.Refused(UNREADABLE) }
        }
        journal.attachShared(picked ?: ImagePick.Picked.Refused(UNREADABLE))
    }

    /** Back from the browser after Connect Dropbox: show the new status. */
    override fun onResume() {
        super.onResume()
        if (model.state.value.screen == Screen.READING) lifecycleScope.launch { model.refreshDropbox() }
    }

    companion object {
        const val BASE_URL = "https://howapped.zapto.org/randoread/"
        const val UNREADABLE = "That shared photo couldn't be read."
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
