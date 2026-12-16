package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JetBrainsMasterKeyTest {
    @Test
    fun armoredBlockLooksLikeAPublicKey() {
        assertTrue(JetBrainsMasterKey.ARMORED.startsWith("-----BEGIN PGP PUBLIC KEY BLOCK-----"))
        assertTrue(JetBrainsMasterKey.ARMORED.endsWith("-----END PGP PUBLIC KEY BLOCK-----"))
        assertFalse(JetBrainsMasterKey.ARMORED.contains("PRIVATE"))
    }

    @Test
    fun ringParsesAndFingerprintMatches() {
        val ring = JetBrainsMasterKey.ring()
        val master = ring.publicKey
        assertTrue(master.isMasterKey)
        val fingerprint = master.fingerprint.joinToString("") { "%02X".format(it) }
        assertEquals(JetBrainsMasterKey.FINGERPRINT, fingerprint)
        assertEquals(JetBrainsMasterKey.FINGERPRINT, JetBrainsMasterKey.FINGERPRINT.uppercase())
        assertEquals(0x1F7A8F87B9D8F501L, master.keyID)
    }
}
