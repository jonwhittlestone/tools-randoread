package app.randoread.auth

import java.net.URI
import java.time.Instant

/**
 * Turns what the user pastes (or what a deep link carries) into a token:
 * a bare token, the web login link `…/randoread/?token=…`, or the app's own
 * `randoread://login?token=…`.
 */
object LoginToken {
    fun parse(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        if (text.contains("://")) return tokenParam(text)
        return text.takeUnless { it.any(Char::isWhitespace) }
    }

    private fun tokenParam(link: String): String? {
        val query = runCatching { URI(link).rawQuery }.getOrNull() ?: return null
        return query.split('&')
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == "token" }
            ?.let { java.net.URLDecoder.decode(it[1], "UTF-8") }
            ?.ifBlank { null }
    }
}

/** A validated token and the expiry the server gave for it (`GET /api/auth`). */
data class Session(val token: String, val expiresAt: Instant) {
    fun isValid(now: Instant): Boolean = now.isBefore(expiresAt)
}
