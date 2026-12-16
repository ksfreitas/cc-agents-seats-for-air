package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The positive case (a key that exists) needs the platform's Registry keys, which a plain unit test does not
 * load, so only the missing-key behavior that the plugin relies on is checked here.
 */
class IdeRegistryAccessTest {

    @Test
    fun `a key that does not exist is reported as missing without throwing`() {
        assertFalse(IdeRegistryAccess.hasKey("cc.agents.seats.for.air.no.such.key"))
        assertTrue(IdeRegistryAccess.get("cc.agents.seats.for.air.no.such.key").isEmpty())
    }
}
