package app.randoread.auth

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import org.junit.Test

class LoginTokenTest {
    @Test fun `a bare token is the token`() {
        assertThat(LoginToken.parse("abc123")).isEqualTo("abc123")
    }

    @Test fun `the web login link gives its token`() {
        assertThat(LoginToken.parse("https://howapped.zapto.org/randoread/?token=abc123")).isEqualTo("abc123")
    }

    @Test fun `the app's own deep link gives its token`() {
        assertThat(LoginToken.parse("randoread://login?token=abc123")).isEqualTo("abc123")
    }

    @Test fun `surrounding whitespace from a paste is ignored`() {
        assertThat(LoginToken.parse("  abc123\n")).isEqualTo("abc123")
    }

    @Test fun `blank input is no token`() {
        assertThat(LoginToken.parse("   ")).isNull()
    }

    @Test fun `a link without a token is no token`() {
        assertThat(LoginToken.parse("https://howapped.zapto.org/randoread/")).isNull()
    }

    @Test fun `a token with spaces inside is not a token`() {
        assertThat(LoginToken.parse("not a token")).isNull()
    }
}

class SessionTest {
    private val expiry = Instant.parse("2027-01-12T00:00:00Z")

    @Test fun `valid until the server's expiry`() {
        assertThat(Session("t", expiry).isValid(Instant.parse("2027-01-11T23:59:59Z"))).isTrue()
    }

    @Test fun `invalid from the expiry on`() {
        assertThat(Session("t", expiry).isValid(expiry)).isFalse()
    }
}
