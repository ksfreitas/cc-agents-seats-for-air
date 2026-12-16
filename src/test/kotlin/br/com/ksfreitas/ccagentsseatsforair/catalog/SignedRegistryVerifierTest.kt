package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags
import org.bouncycastle.bcpg.PublicSubkeyPacket
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.crypto.generators.RSAKeyPairGenerator
import org.bouncycastle.crypto.params.RSAKeyGenerationParameters
import org.bouncycastle.openpgp.PGPKeyPair
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureGenerator
import org.bouncycastle.openpgp.PGPSignatureSubpacketGenerator
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPKeyPair
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.SecureRandom
import java.time.Instant
import java.util.Date

class SignedRegistryVerifierTest {
    private val registry = """{"version":"1.0.0","agents":[{"id":"sample"}]}""".toByteArray(Charsets.UTF_8)

    @Test
    fun validBundleIsAccepted() {
        assertTrue(verify(registry, sign(registry, subKey), keysGpg(masterKey, subKey), ringOf(masterKey)))
    }

    @Test
    fun binaryEncodedSignatureAndKeysAreAccepted() {
        val signature = signBinary(registry, subKey)
        val keys = keysGpg(masterKey, subKey, armored = false)
        assertTrue(verify(registry, signature, keys, ringOf(masterKey)))
    }

    @Test
    fun tamperedRegistryIsRejected() {
        val tampered = registry.copyOf()
        tampered[tampered.size - 2] = (tampered[tampered.size - 2].toInt() xor 1).toByte()
        assertFalse(verify(tampered, sign(registry, subKey), keysGpg(masterKey, subKey), ringOf(masterKey)))
    }

    @Test
    fun emptyRegistryIsRejected() {
        assertFalse(verify(ByteArray(0), sign(registry, subKey), keysGpg(masterKey, subKey), ringOf(masterKey)))
    }

    @Test
    fun bundleCertifiedByAnotherMasterIsRejected() {
        // The whole bundle is consistent, but its master is not the trusted one.
        val signature = sign(registry, otherSubKey)
        val keys = keysGpg(otherMasterKey, otherSubKey)
        assertFalse(verify(registry, signature, keys, ringOf(masterKey)))
    }

    @Test
    fun subkeyBoundByAnotherMasterUnderTheTrustedPrimaryIsRejected() {
        // The primary key packet is the trusted one, but the binding signature comes from a different master.
        val keys = keysGpg(masterKey, subKey, binder = otherMasterKey)
        assertFalse(verify(registry, sign(registry, subKey), keys, ringOf(masterKey)))
    }

    @Test
    fun subkeyFromAnUnrelatedRingIsRejected() {
        // The trusted master is grafted onto a subkey that another ring certified.
        val foreignSub = subkeyWithBinding(otherMasterKey, otherSubKey)
        val ring = PGPPublicKeyRing(listOf(masterKey.publicKey, foreignSub))
        val keys = armor(ring.encoded)
        assertFalse(verify(registry, sign(registry, otherSubKey), keys, ringOf(masterKey)))
    }

    @Test
    fun subkeyWithoutBindingSignatureIsRejected() {
        val ring = PGPPublicKeyRing(listOf(masterKey.publicKey, asSubkey(subKey)))
        assertFalse(verify(registry, sign(registry, subKey), armor(ring.encoded), ringOf(masterKey)))
    }

    @Test
    fun signatureFromAKeyOutsideTheBundleIsRejected() {
        assertFalse(verify(registry, sign(registry, otherSubKey), keysGpg(masterKey, subKey), ringOf(masterKey)))
    }

    @Test
    fun signatureMadeByTheMasterItselfIsRejected() {
        assertFalse(verify(registry, sign(registry, masterKey), keysGpg(masterKey, subKey), ringOf(masterKey)))
    }

    @Test
    fun subkeyWithoutSigningFlagIsRejected() {
        val keys = keysGpg(masterKey, subKey, flags = KeyFlags.ENCRYPT_COMMS)
        assertFalse(verify(registry, sign(registry, subKey), keys, ringOf(masterKey)))
    }

    @Test
    fun subkeyWithoutCrossCertificationIsRejected() {
        val keys = keysGpg(masterKey, subKey, crossCertify = false)
        assertFalse(verify(registry, sign(registry, subKey), keys, ringOf(masterKey)))
    }

    @Test
    fun revokedSubkeyIsRejected() {
        val keys = keysGpg(masterKey, subKey, revoke = true)
        assertFalse(verify(registry, sign(registry, subKey), keys, ringOf(masterKey)))
    }

    @Test
    fun expiredSubkeyIsRejectedButValidBeforeExpiry() {
        val keys = keysGpg(masterKey, subKey, validSeconds = 7 * DAY_SECONDS)
        val signature = sign(registry, subKey)
        assertTrue(verify(registry, signature, keys, ringOf(masterKey)))
        assertFalse(verify(registry, signature, keys, ringOf(masterKey), Instant.now().plusSeconds(30 * DAY_SECONDS)))
    }

    @Test
    fun missingOrCorruptSignatureIsRejected() {
        val keys = keysGpg(masterKey, subKey)
        val master = ringOf(masterKey)
        val signature = sign(registry, subKey)
        assertFalse(verify(registry, ByteArray(0), keys, master))
        assertFalse(verify(registry, "not a signature".toByteArray(), keys, master))
        assertFalse(verify(registry, signature.copyOf(signature.size / 2), keys, master))
        val flipped = signature.copyOf()
        flipped[flipped.size / 2] = (flipped[flipped.size / 2].toInt() xor 0x04).toByte()
        assertFalse(verify(registry, flipped, keys, master))
    }

    @Test
    fun garbageKeysAreRejected() {
        val signature = sign(registry, subKey)
        val master = ringOf(masterKey)
        assertFalse(verify(registry, signature, ByteArray(0), master))
        assertFalse(verify(registry, signature, "just some text, no key".toByteArray(), master))
        assertFalse(verify(registry, signature, ByteArray(512) { (it * 31).toByte() }, master))
        assertFalse(verify(registry, signature, keysGpg(masterKey, subKey).copyOf(300), master))
    }

    // --- helpers ---

    private fun verify(
        json: ByteArray,
        signature: ByteArray,
        keys: ByteArray,
        master: PGPPublicKeyRing,
        now: Instant = Instant.now(),
    ): Boolean = SignedRegistryVerifier.verify(json, signature, keys, master, now)

    private fun ringOf(master: PGPKeyPair) = PGPPublicKeyRing(listOf(master.publicKey))

    /** The subkey packet form of [pair]'s public key, which the key pair itself exposes as a primary key. */
    private fun asSubkey(pair: PGPKeyPair): PGPPublicKey {
        val packet = pair.publicKey.publicKeyPacket
        return PGPPublicKey(PublicSubkeyPacket(packet.algorithm, packet.time, packet.key), BcKeyFingerprintCalculator())
    }

    private fun signerBuilder() = BcPGPContentSignerBuilder(PublicKeyAlgorithmTags.RSA_GENERAL, HashAlgorithmTags.SHA256)

    /** The subkey of [sub] with a binding signature made by [binder], plus the subkey's own cross-certification. */
    private fun subkeyWithBinding(
        binder: PGPKeyPair,
        sub: PGPKeyPair,
        flags: Int = KeyFlags.SIGN_DATA,
        validSeconds: Long = 0,
        crossCertify: Boolean = true,
        revoke: Boolean = false,
    ): PGPPublicKey {
        var subkey = asSubkey(sub)

        val hashed = PGPSignatureSubpacketGenerator()
        hashed.setKeyFlags(false, flags)
        if (validSeconds > 0) hashed.setKeyExpirationTime(false, validSeconds)

        val unhashed = PGPSignatureSubpacketGenerator()
        if (crossCertify) {
            val cross = PGPSignatureGenerator(signerBuilder())
            cross.init(PGPSignature.PRIMARYKEY_BINDING, sub.privateKey)
            unhashed.addEmbeddedSignature(false, cross.generateCertification(binder.publicKey, subkey))
        }

        val binding = PGPSignatureGenerator(signerBuilder())
        binding.init(PGPSignature.SUBKEY_BINDING, binder.privateKey)
        binding.setHashedSubpackets(hashed.generate())
        binding.setUnhashedSubpackets(unhashed.generate())
        subkey = PGPPublicKey.addCertification(subkey, binding.generateCertification(binder.publicKey, subkey))

        if (revoke) {
            val revocation = PGPSignatureGenerator(signerBuilder())
            revocation.init(PGPSignature.SUBKEY_REVOCATION, binder.privateKey)
            subkey = PGPPublicKey.addCertification(subkey, revocation.generateCertification(binder.publicKey, subkey))
        }
        return subkey
    }

    /** A `keys.gpg` shaped like the real one: a plain-text listing followed by the armored master key ring. */
    private fun keysGpg(
        master: PGPKeyPair,
        sub: PGPKeyPair,
        binder: PGPKeyPair = master,
        flags: Int = KeyFlags.SIGN_DATA,
        validSeconds: Long = 0,
        crossCertify: Boolean = true,
        revoke: Boolean = false,
        armored: Boolean = true,
    ): ByteArray {
        val subkey = subkeyWithBinding(binder, sub, flags, validSeconds, crossCertify, revoke)
        val encoded = PGPPublicKeyRing(listOf(master.publicKey, subkey)).encoded
        return if (armored) armor(encoded) else encoded
    }

    private fun armor(encoded: ByteArray, listing: String = "pub   rsa2048/0xTEST 2021-03-15 [C]\n\n"): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(listing.toByteArray(Charsets.US_ASCII))
        ArmoredOutputStream(out).use { it.write(encoded) }
        return out.toByteArray()
    }

    private fun signDetached(data: ByteArray, signer: PGPKeyPair): PGPSignature {
        val generator = PGPSignatureGenerator(signerBuilder())
        generator.init(PGPSignature.BINARY_DOCUMENT, signer.privateKey)
        generator.update(data)
        return generator.generate()
    }

    private fun sign(data: ByteArray, signer: PGPKeyPair): ByteArray {
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { signDetached(data, signer).encode(it) }
        return out.toByteArray()
    }

    private fun signBinary(data: ByteArray, signer: PGPKeyPair): ByteArray = signDetached(data, signer).encoded

    private companion object {
        const val DAY_SECONDS = 86_400L

        // RSA 2048 keeps generation fast; the keys are generated once for the whole class.
        val masterKey: PGPKeyPair by lazy { newKeyPair() }
        val subKey: PGPKeyPair by lazy { newKeyPair() }
        val otherMasterKey: PGPKeyPair by lazy { newKeyPair() }
        val otherSubKey: PGPKeyPair by lazy { newKeyPair() }

        fun newKeyPair(): PGPKeyPair {
            val generator = RSAKeyPairGenerator()
            generator.init(RSAKeyGenerationParameters(BigInteger.valueOf(0x10001), SecureRandom(), 2048, 12))
            // Created one day in the past, so signatures made now fall inside the key's lifetime.
            val created = Date(System.currentTimeMillis() - DAY_SECONDS * 1000)
            return BcPGPKeyPair(PublicKeyAlgorithmTags.RSA_GENERAL, generator.generateKeyPair(), created)
        }
    }
}
