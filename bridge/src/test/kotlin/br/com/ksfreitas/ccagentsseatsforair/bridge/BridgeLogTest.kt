package br.com.ksfreitas.ccagentsseatsforair.bridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class BridgeLogTest {

    @Test
    fun lowerCaseAuthorizationBearerIsMasked() {
        val redacted = BridgeLog.redact("authorization: bearer abc.def-123")

        assertFalse(redacted.contains("abc.def-123"))
        assertEquals("authorization: bearer ***", redacted)
    }

    @Test
    fun bearerPrefixIsMatchedRegardlessOfCase() {
        val redacted = BridgeLog.redact("Authorization: BEARER abc.def-123")

        assertFalse(redacted.contains("abc.def-123"))
        assertEquals("Authorization: BEARER ***", redacted)
    }

    @Test
    fun sixtyFourHexCharacterTokenIsMasked() {
        val token = HEX_CHARS.repeat(4)
        assertEquals(64, token.length)

        assertEquals("token=***", BridgeLog.redact("token=$token"))
    }

    @Test
    fun sixtyThreeHexCharacterRunIsUnchanged() {
        val text = "token=" + HEX_CHARS.repeat(4).dropLast(1)
        assertEquals(63, text.length - "token=".length)

        assertEquals(text, BridgeLog.redact(text))
    }

    @Test
    fun sixtyFiveHexCharacterRunIsUnchanged() {
        val text = "token=" + HEX_CHARS.repeat(4) + "a"
        assertEquals(65, text.length - "token=".length)

        assertEquals(text, BridgeLog.redact(text))
    }

    private companion object {
        const val HEX_CHARS = "0123456789abcdef"
    }
}
