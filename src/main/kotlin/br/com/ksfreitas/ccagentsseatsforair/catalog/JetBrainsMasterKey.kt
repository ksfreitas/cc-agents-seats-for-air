package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.bouncycastle.bcpg.ArmoredInputStream
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import java.io.ByteArrayInputStream

/**
 * The JetBrains downloads master public key, the root of trust for the official ACP registry bundle.
 *
 * It is a public key (certification only, no user id) that JetBrains publishes inside the IDE itself, as the
 * JETBRAINS_DOWNLOADS_PGP_MASTER_PUBLIC_KEY constant of com.jetbrains.infra.pgpVerifier.JetBrainsPgpConstants.
 * The signing subkeys shipped in the registry bundle are trusted only when this key certified them.
 */
object JetBrainsMasterKey {
    /** SHA-1 fingerprint of the master key, uppercase hex. */
    const val FINGERPRINT: String = "B46DC71E03FEEB7F89D1F2491F7A8F87B9D8F501"

    // ASCII-armored public key; base64 has no dollar sign, so the raw string needs no escaping.
    const val ARMORED: String = """-----BEGIN PGP PUBLIC KEY BLOCK-----

mQGNBGBP58sBDADYRZmxLOkqrz0QZ/yESRpv7IeHGLqDE1a8QfFtFb14MJCLSAAS
3nMD6Szi9mEjEqYdJURRcMjbUBhePgbhzGa3FYkjAB8lj6IKbu+ogCwVm1S8+caZ
C6HNP1CIefa1wQgi/6FNWEBKbKefUr/DoG1fBAWUvTPC2BjiYOHDaU1xFWwhF3Np
p0gEoK2KNgGgy/aSCi9Rb1M1ynPF7CcY8vKpAo6YfJpoNnput3t5FoF0uPnIac0F
gikw6Iz8knUoYeqW2MTKNBxgQrtS+Ji1J0EgzT2Nq1SBMPfmq4/h1+XOQweWY/NR
GNQTzcR3v+FkLkqCIaywcWUMXkhFXB8U3TdPa4bCEbFlP/AUkEw0X/obxm0isshU
w7MRMPoBXR3FkEApkxB+bFptY3ZbBYhu5PCf4FWBE8+FkYEJ31IS+nABC2u9Jcav
o5TqVd0y4e8VZ2qz18ez3j2G+nVthHz2OZ3AdEmq60K6iD57RY0H8zQK7xeEe3Ye
VoRmpZdS8Eyk2aEAEQEAAQ==
=MhMZ
-----END PGP PUBLIC KEY BLOCK-----"""

    /** Parses [ARMORED] and returns the master key ring; fails when the constant is damaged. */
    fun ring(): PGPPublicKeyRing {
        val rings = PGPPublicKeyRingCollection(
            ArmoredInputStream(ByteArrayInputStream(ARMORED.toByteArray(Charsets.US_ASCII))),
            BcKeyFingerprintCalculator(),
        )
        val ring = rings.keyRings.next()
        val fingerprint = ring.publicKey.fingerprint.joinToString("") { "%02X".format(it) }
        check(fingerprint == FINGERPRINT) { "The embedded master key does not match its expected fingerprint." }
        return ring
    }
}