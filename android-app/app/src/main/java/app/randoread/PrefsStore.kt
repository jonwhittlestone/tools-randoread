package app.randoread

import android.content.Context
import app.randoread.auth.Session
import app.randoread.ui.Store
import java.time.Instant

/** [Store] in the app's private SharedPreferences (design doc D7): only this app can read the token. */
class PrefsStore(context: Context) : Store {
    private val prefs = context.getSharedPreferences("randoread", Context.MODE_PRIVATE)

    override var session: Session?
        get() {
            val token = prefs.getString("token", null) ?: return null
            val expiresAt = prefs.getString("expiresAt", null) ?: return null
            return Session(token, Instant.parse(expiresAt))
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("token").remove("expiresAt")
                else putString("token", value.token).putString("expiresAt", value.expiresAt.toString())
            }.apply()
        }

    override var lastSection: String?
        get() = prefs.getString("lastSection", null)
        set(value) = prefs.edit().putString("lastSection", value).apply()
}
