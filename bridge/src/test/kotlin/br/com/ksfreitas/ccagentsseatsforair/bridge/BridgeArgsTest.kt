package br.com.ksfreitas.ccagentsseatsforair.bridge

import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BridgeArgsTest {

    @Test
    fun parsesAllFlags() {
        val args = BridgeArgs.parse(arrayOf("--profile", "work", "--locale", "pt-BR", "--home", "some-home"))

        assertEquals(BridgeArgs("work", "pt-BR", Path.of("some-home")), args)
    }

    @Test
    fun localeDefaultsToEnglishAndHomeToNull() {
        val args = BridgeArgs.parse(arrayOf("--profile", "default"))

        assertEquals("default", args.profile)
        assertEquals("en", args.locale)
        assertNull(args.home)
    }

    @Test
    fun missingProfileThrows() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            BridgeArgs.parse(arrayOf("--locale", "pt-BR"))
        }

        assertTrue(error.message!!.contains("--profile"))
    }

    @Test
    fun unknownFlagThrows() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            BridgeArgs.parse(arrayOf("--profile", "work", "--verbose"))
        }

        assertTrue(error.message!!.contains("--verbose"))
    }

    @Test
    fun flagWithoutValueThrows() {
        assertThrows(IllegalArgumentException::class.java) {
            BridgeArgs.parse(arrayOf("--profile", "work", "--locale"))
        }
    }

    @Test
    fun legacyFlagAfterProfileIsTrueWithoutConsumingAValue() {
        val args = BridgeArgs.parse(arrayOf("--profile", "p", "--legacy"))

        assertTrue(args.legacy)
        assertEquals("p", args.profile)
    }

    @Test
    fun legacyFlagBeforeOtherFlagsKeepsReadingTheirValues() {
        val args = BridgeArgs.parse(arrayOf("--legacy", "--profile", "p", "--locale", "pt-BR"))

        assertTrue(args.legacy)
        assertEquals("p", args.profile)
        assertEquals("pt-BR", args.locale)
    }

    @Test
    fun legacyDefaultsToFalseWithoutTheFlag() {
        val args = BridgeArgs.parse(arrayOf("--profile", "p"))

        assertFalse(args.legacy)
    }
}
