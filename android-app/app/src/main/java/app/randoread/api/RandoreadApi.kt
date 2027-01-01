package app.randoread.api

import app.randoread.auth.Session
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** A rendered note: `{title, html, path}` from /api/daily, /api/rando, … */
@Serializable
data class Note(val title: String, val html: String, val path: String)

/** One row of the clippings list (`GET /api/clippings`). */
@Serializable
data class Clipping(val path: String, val title: String, val clippedAt: String)

/** oh-two's proposed entry: where it goes, what goes there, and its reply to show. */
@Serializable
data class Draft(val heading: String, val insertionMarkdown: String, val reply: String)

/** Today's note after an apply. */
@Serializable
data class Applied(val html: String, val raw: String, val path: String)

/** Watching It Later's view (`GET /api/watching`, design doc 05.09.06, D14). */
@Serializable
enum class WatchingState {
    @SerialName("staged") STAGED,
    @SerialName("fetching") FETCHING,
    @SerialName("caughtUp") CAUGHT_UP,
}

@Serializable
data class WatchingView(
    val title: String,
    val titleRight: String = "",
    val state: WatchingState,
    val record: WatchRecord? = null,
)

/** The staged video. Media URLs are relative and already carry `?token=`; [hlsURL] is empty without a stream. */
@Serializable
data class WatchRecord(
    val videoID: String,
    val title: String,
    val youtubeURL: String = "",
    val downloadedAt: String = "",
    val uploadedAt: String = "",
    val playlistRank: Int = 0,
    val emoji: String = "",
    val dailyLimitReached: Boolean = false,
    val videoURL: String,
    val thumbnailURL: String,
    val hlsURL: String = "",
    /** Saved play position in seconds, 0 for none (05.16.02, D52). */
    val resumeAt: Int = 0,
)

/** Progress of a Next or stage job (`GET /api/watching/next/status`). */
@Serializable
data class NextStatus(
    val running: Boolean = false,
    val done: Boolean = false,
    val noneLeft: Boolean = false,
    val bytesTransferred: Long = 0,
    val totalBytes: Long = 0,
    val percent: Double = 0.0,
    val error: String = "",
)

/** A previously tagged video (`GET /api/watching/history`), most recently tagged first. */
@Serializable
data class HistoryVideo(
    val videoID: String,
    val title: String,
    val youtubeURL: String = "",
    val downloadedAt: String = "",
    val uploadedAt: String = "",
    val emoji: String = "",
    val categorizedAt: String = "",
)

/** A "## vault references" entry, or a link-search hit: a vault note's title and path. */
@Serializable
data class NoteRef(val title: String, val path: String)

/** The staged video's own note (`/api/watching/note`); [exists] is false until the first save. */
@Serializable
data class WatchNote(
    val html: String,
    val raw: String,
    val path: String,
    val exists: Boolean = false,
    val references: List<NoteRef> = emptyList(),
)

/** A related vault note, shown and edited in place of the video's own (`…/related-preview`, `…/related-save`). */
@Serializable
data class RelatedNote(val html: String, val raw: String, val path: String, val title: String = "")

/** A photo to attach at apply time. */
class Upload(val name: String, val mime: String, val bytes: ByteArray)

/** The server answered with an error status; [message] is its `{"error": …}` text when there is one. */
open class ApiException(val status: Int, message: String) : IOException(message)

/** oh-two is already drafting as many entries as it allows (HTTP 429, design doc 05.08.04). */
class Busy(message: String) : ApiException(429, message)

/** The token is missing, wrong or expired: the app goes back to the login screen. */
class Unauthorized : ApiException(401, "not logged in")

/**
 * The randoread web API (design doc 05.09.04, D1). [baseUrl] is the app's root,
 * e.g. `https://howapped.zapto.org/randoread/`; every endpoint resolves relative
 * to it, as `<base href>` does for the web app.
 */
class RandoreadApi(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val token: () -> String?,
) {
    // coerceInputValues: Go encodes an empty slice as null, so null takes a field's default (e.g. references = []).
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Serializable private class AuthReply(val valid: Boolean = false, val expiresAt: String? = null)
    @Serializable private class DropboxStatus(val connected: Boolean = false)
    @Serializable private class ErrorReply(val error: String? = null)
    @Serializable private class EmailRequest(val path: String, val title: String)
    @Serializable private class ClippingsReply(val clippings: List<Clipping> = emptyList())
    @Serializable private class JournalStatus(val available: Boolean = false)
    @Serializable private class DraftRequest(val userText: String, val nowIso: String)
    @Serializable private class EmojiRequest(val videoID: String, val emoji: String)
    @Serializable private class PositionRequest(val videoID: String, val seconds: Long)
    @Serializable private class HistoryReply(val videos: List<HistoryVideo> = emptyList())
    @Serializable private class ContentRequest(val content: String)
    @Serializable private class CheckboxRequest(val index: Int, val checked: Boolean)
    @Serializable private class DailyCheckboxRequest(val path: String, val index: Int, val checked: Boolean, val key: String)
    @Serializable private class PathRequest(val path: String)
    @Serializable private class RelatedSaveRequest(val path: String, val content: String)
    @Serializable private class SearchReply(val results: List<NoteRef> = emptyList())

    /** Checks [candidate] with the server (`GET /api/auth`): a session, or null if it's not valid. */
    suspend fun validate(candidate: String): Session? {
        val url = url("api/auth").newBuilder().addQueryParameter("token", candidate).build()
        return call(Request.Builder().url(url).build(), authed = false) { response ->
            if (response.code == 401) return@call null
            val reply = json.decodeFromString<AuthReply>(ok(response))
            if (!reply.valid || reply.expiresAt == null) null
            else Session(candidate, Instant.parse(reply.expiresAt))
        }
    }

    suspend fun note(section: Section): Note = get(section.endpoint) { json.decodeFromString(it) }

    suspend fun dropboxConnected(): Boolean = get("api/dropbox/status") { json.decodeFromString<DropboxStatus>(it).connected }

    suspend fun dropboxDisconnect() = post("api/dropbox/disconnect", "".toRequestBody(null))

    /** Opened in the browser: Dropbox's OAuth pages can't run inside the app (a browser navigation can't send headers, hence `?token=`). */
    fun dropboxAuthUrl(): HttpUrl = url("api/dropbox/auth").newBuilder().addQueryParameter("token", token()).build()

    /** Emails the note on screen; the server re-fetches it by [path] rather than trusting client HTML. */
    suspend fun email(path: String, title: String) =
        post("api/email", json.encodeToString(EmailRequest.serializer(), EmailRequest(path, title)).toRequestBody(JSON))

    suspend fun clippings(): List<Clipping> = get("api/clippings") { json.decodeFromString<ClippingsReply>(it).clippings }

    suspend fun sendToRemarkable(path: String, title: String) =
        post("api/clippings/send-to-remarkable", json.encodeToString(EmailRequest.serializer(), EmailRequest(path, title)).toRequestBody(JSON))

    suspend fun journalAvailable(): Boolean = get("api/journal/status") { json.decodeFromString<JournalStatus>(it).available }

    /** [nowIso] is the phone's local time with its UTC offset: the server picks today's note from it. */
    suspend fun journalDraft(userText: String, nowIso: String): Draft {
        val body = json.encodeToString(DraftRequest.serializer(), DraftRequest(userText, nowIso)).toRequestBody(JSON)
        return call(Request.Builder().url(url("api/journal/draft")).post(body).build()) { json.decodeFromString(ok(it)) }
    }

    /** Writes the draft into today's note; the photo, if any, is uploaded only now. */
    /** [applyID]: one per draft, so a retry is written only once (design doc 05.13). */
    suspend fun journalApply(heading: String, insertionMarkdown: String, nowIso: String, image: Upload?, applyID: String): Applied {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("heading", heading)
            .addFormDataPart("insertionMarkdown", insertionMarkdown)
            .addFormDataPart("nowIso", nowIso)
            .addFormDataPart("applyID", applyID)
            .apply { image?.let { addFormDataPart("image", it.name, it.bytes.toRequestBody(it.mime.toMediaType())) } }
            .build()
        return call(Request.Builder().url(url("api/journal/apply")).post(form).build(), slow = true) { json.decodeFromString(ok(it)) }
    }

    /** [skipStaleCheck] right after staging from history: that video is already tagged and would otherwise be replaced at once. */
    suspend fun watching(skipStaleCheck: Boolean = false): WatchingView =
        get(if (skipStaleCheck) "api/watching?skipStaleCheck=1" else "api/watching") { json.decodeFromString(it) }

    suspend fun setEmoji(videoID: String, emoji: String) =
        post("api/watching/emoji", json.encodeToString(EmojiRequest.serializer(), EmojiRequest(videoID, emoji)).toRequestBody(JSON))

    /** Saves where [videoID] got to (05.16.02, D50). */
    suspend fun savePosition(videoID: String, seconds: Long) =
        post("api/watching/position", json.encodeToString(PositionRequest.serializer(), PositionRequest(videoID, seconds)).toRequestBody(JSON))

    /** Starts fetching the next video; follow it with [nextStatus]. */
    suspend fun next() = post("api/watching/next", "".toRequestBody(null))

    suspend fun nextStatus(): NextStatus = get("api/watching/next/status") { json.decodeFromString(it) }

    suspend fun history(): List<HistoryVideo> = get("api/watching/history") { json.decodeFromString<HistoryReply>(it).videos }

    /** Re-stages an older video; follow it with [nextStatus], as for [next]. */
    suspend fun stage(videoID: String) {
        val stageUrl = url("api/watching/stage/").newBuilder().addPathSegment(videoID).build()
        call(Request.Builder().url(stageUrl).post("".toRequestBody(null)).build()) { ok(it) }
    }

    // --- The Watching notes pane (design doc 05.09.06, S3 commit 5) ---------

    suspend fun watchingNote(): WatchNote = get("api/watching/note") { json.decodeFromString(it) }

    suspend fun saveWatchingNote(content: String): WatchNote =
        postFor("api/watching/note", json.encodeToString(ContentRequest.serializer(), ContentRequest(content)))

    /** Ticks table-cell box number [index] (as `data-checkbox-index`) in the saved note. */
    suspend fun setNoteCheckbox(index: Int, checked: Boolean): WatchNote =
        postFor("api/watching/note/checkbox", json.encodeToString(CheckboxRequest.serializer(), CheckboxRequest(index, checked)))

    /** Ticks task [index] (as `data-task-index`, with its `data-task-key`) in today's Daily note at [path] (05.18). 409: the note changed. */
    suspend fun setDailyCheckbox(path: String, index: Int, checked: Boolean, key: String): Note =
        postFor("api/daily/checkbox", json.encodeToString(DailyCheckboxRequest.serializer(), DailyCheckboxRequest(path, index, checked, key)))

    suspend fun searchNotes(query: String): List<NoteRef> {
        val searchUrl = url("api/watching/note/search").newBuilder().addQueryParameter("q", query).build()
        return call(Request.Builder().url(searchUrl).build()) { json.decodeFromString<SearchReply>(ok(it)).results }
    }

    suspend fun addRelated(path: String): WatchNote =
        postFor("api/watching/note/related", json.encodeToString(PathRequest.serializer(), PathRequest(path)))

    suspend fun relatedPreview(path: String): RelatedNote {
        val previewUrl = url("api/watching/note/related-preview").newBuilder().addQueryParameter("path", path).build()
        return call(Request.Builder().url(previewUrl).build()) { json.decodeFromString(ok(it)) }
    }

    suspend fun saveRelated(path: String, content: String): RelatedNote =
        postFor("api/watching/note/related-save", json.encodeToString(RelatedSaveRequest.serializer(), RelatedSaveRequest(path, content)))

    private suspend inline fun <reified T> postFor(path: String, body: String): T =
        call(Request.Builder().url(url(path)).post(body.toRequestBody(JSON)).build()) { json.decodeFromString<T>(ok(it)) }

    fun url(relative: String): HttpUrl = baseUrl.resolve(relative) ?: error("bad path $relative")

    private suspend fun <T> get(path: String, decode: (String) -> T): T =
        call(Request.Builder().url(url(path)).build()) { decode(ok(it)) }

    private suspend fun post(path: String, body: RequestBody) {
        call(Request.Builder().url(url(path)).post(body).build()) { ok(it) }
    }

    /** For apply: a large photo goes phone → server → Dropbox before the reply, which can take past the default 10 s (05.13). */
    private val slowClient by lazy {
        client.newBuilder().readTimeout(SLOW_TIMEOUT_S, TimeUnit.SECONDS).writeTimeout(SLOW_TIMEOUT_S, TimeUnit.SECONDS).build()
    }

    private suspend fun <T> call(request: Request, authed: Boolean = true, slow: Boolean = false, handle: (Response) -> T): T =
        withContext(Dispatchers.IO) {
            val withToken = if (authed) request.newBuilder().header(TOKEN_HEADER, token().orEmpty()).build() else request
            try {
                (if (slow) slowClient else client).newCall(withToken).execute().use(handle)
            } catch (e: SerializationException) {
                // Every caller handles IOException; an uncaught decode error would crash the app.
                throw IOException("Unexpected reply from randoread", e)
            }
        }

    /** The body of a 2xx response; otherwise the matching exception. */
    private fun ok(response: Response): String {
        val body = response.body.string()
        if (response.isSuccessful) return body
        if (response.code == 401) throw Unauthorized()
        val message = runCatching { json.decodeFromString<ErrorReply>(body).error }.getOrNull() ?: "HTTP ${response.code}"
        if (response.code == 429) throw Busy(message)
        throw ApiException(response.code, message)
    }

    companion object {
        const val TOKEN_HEADER = "X-Auth-Token"
        const val SLOW_TIMEOUT_S = 60L
        private val JSON = "application/json".toMediaType()
    }
}
