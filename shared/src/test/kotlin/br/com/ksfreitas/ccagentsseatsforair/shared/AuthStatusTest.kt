package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant

class AuthStatusTest {

    private val now: Instant = Instant.parse("2026-12-13T12:00:00Z")

    @Test
    fun `exit zero with a logged in account is connected`() {
        val status = AuthStatus.parse(0, """{"authMethod":"claude.ai","loginExpiresAt":null}""", now)
        assertEquals(AuthState.CONNECTED, status.state)
        assertEquals("claude.ai", status.authMethod)
        assertNull(status.loginExpiresAt)
    }

    @Test
    fun `non zero exit is disconnected`() {
        assertEquals(AuthState.DISCONNECTED, AuthStatus.parse(1, "", now).state)
    }

    @Test
    fun `non zero exit still keeps the parsed fields`() {
        val status = AuthStatus.parse(1, """{"authMethod":"claude.ai","configDirectory":"/x"}""", now)
        assertEquals(AuthState.DISCONNECTED, status.state)
        assertEquals("claude.ai", status.authMethod)
        assertEquals("/x", status.configDirectory)
    }

    @Test
    fun `authMethod none is disconnected`() {
        assertEquals(AuthState.DISCONNECTED, AuthStatus.parse(0, """{"authMethod":"none"}""", now).state)
    }

    @Test
    fun `loggedIn false with exit 0 is disconnected`() {
        // The login is also expired, so DISCONNECTED here shows that loggedIn is checked before expiry.
        val status = AuthStatus.parse(
            0,
            """{"loggedIn":false,"authMethod":"claude.ai","loginExpiresAt":"2026-12-01T00:00:00Z"}""",
            now,
        )
        assertEquals(AuthState.DISCONNECTED, status.state)
    }

    @Test
    fun `ISO expiry in the past is expired`() {
        val status = AuthStatus.parse(
            0,
            """{"authMethod":"claude.ai","loginExpiresAt":"2026-12-01T00:00:00Z"}""",
            now,
        )
        assertEquals(AuthState.EXPIRED, status.state)
        assertEquals("2026-12-01T00:00:00Z", status.loginExpiresAt)
    }

    @Test
    fun `ISO expiry in the future is connected`() {
        val status = AuthStatus.parse(
            0,
            """{"authMethod":"claude.ai","loginExpiresAt":"2027-01-01T00:00:00Z"}""",
            now,
        )
        assertEquals(AuthState.CONNECTED, status.state)
    }

    @Test
    fun `epoch millis in the past is expired`() {
        // 1000000000000 ms is 2001-09-09T01:46:40Z, well before the test clock.
        val status = AuthStatus.parse(
            0,
            """{"authMethod":"claude.ai","loginExpiresAt":1000000000000}""",
            now,
        )
        assertEquals(AuthState.EXPIRED, status.state)
        assertEquals("1000000000000", status.loginExpiresAt)
    }

    @Test
    fun `invalid JSON with exit zero is unknown`() {
        assertEquals(AuthState.UNKNOWN, AuthStatus.parse(0, "not json", now).state)
    }

    @Test
    fun `configDirectory is captured`() {
        val status = AuthStatus.parse(
            0,
            """{"authMethod":"claude.ai","loginExpiresAt":null,"configDirectory":"C:/Users/me/.cc-agents-seats-for-air/profiles/ksfreitas-4f2a/claude"}""",
            now,
        )
        assertEquals("C:/Users/me/.cc-agents-seats-for-air/profiles/ksfreitas-4f2a/claude", status.configDirectory)
    }
}
