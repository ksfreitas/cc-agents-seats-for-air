package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.bouncycastle.bcpg.ArmoredInputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.openpgp.PGPObjectFactory
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.Instant

/**
 * Checks the signature of the official ACP registry bundle the way JetBrains Air does.
 *
 * The bundle carries `registry.json`, a detached OpenPGP signature `registry.json.asc` and `keys.gpg`, which holds
 * the JetBrains downloads master key together with its subkeys (preceded by a plain-text listing of them). The only
 * root of trust is the master key embedded in the plugin: a subkey found in `keys.gpg` is trusted only when its
 * binding signature verifies with that master key, so a key that is merely present in the bundle is never trusted.
 *
 * The check is pure (no network, no disk) and fails closed: any parse error, missing piece or mismatch is `false`.
 */
object SignedRegistryVerifier {
    private val STRONG_HASHES = setOf(
        HashAlgorithmTags.SHA224,
        HashAlgorithmTags.SHA256,
        HashAlgorithmTags.SHA384,
        HashAlgorithmTags.SHA512,
    )

    private val verifierProvider = BcPGPContentVerifierBuilderProvider()
    private val fingerprintCalculator = BcKeyFingerprintCalculator()

    /**
     * @param registryJson the exact bytes of `registry.json`
     * @param signatureAsc the bytes of `registry.json.asc`, an armored or binary detached signature
     * @param keysGpg the bytes of `keys.gpg`
     * @param master the trusted master key ring, normally [JetBrainsMasterKey.ring]
     * @param now the moment used to reject expired keys and signatures
     */
    fun verify(
        registryJson: ByteArray,
        signatureAsc: ByteArray,
        keysGpg: ByteArray,
        master: PGPPublicKeyRing,
        now: Instant = Instant.now(),
    ): Boolean = try {
        verifyBundle(registryJson, signatureAsc, keysGpg, master, now.toEpochMilli())
    } catch (_: Exception) {
        // Fail closed on any parse or cryptographic problem.
        false
    } catch (_: LinkageError) {
        // A BouncyCastle class missing or clashing at runtime must not look like a valid bundle.
        false
    }

    private fun verifyBundle(
        registryJson: ByteArray,
        signatureAsc: ByteArray,
        keysGpg: ByteArray,
        master: PGPPublicKeyRing,
        nowMillis: Long,
    ): Boolean {
        val masterKey = master.publicKey
        if (!masterKey.isMasterKey) return false

        val bundleRing = findBundleRing(keysGpg, masterKey) ?: return false
        // A revoked master key trusts nothing.
        if (bundleRing.publicKey.signatures.asSequence().any { it.signatureType == PGPSignature.KEY_REVOCATION }) {
            return false
        }

        for (signature in readSignatures(signatureAsc)) {
            if (signature.signatureType != PGPSignature.BINARY_DOCUMENT) continue
            if (signature.hashAlgorithm !in STRONG_HASHES) continue
            for (key in bundleRing.publicKeys) {
                if (key.isMasterKey || key.keyID != signature.keyID) continue
                val keyExpiry = trustedSigningKeyExpiry(masterKey, key, nowMillis) ?: continue
                if (dataSignatureValid(signature, key, registryJson, keyExpiry, nowMillis)) return true
            }
        }
        return false
    }

    /** The ring of `keys.gpg` whose primary key is the trusted master key; the master itself comes from [masterKey]. */
    private fun findBundleRing(keysGpg: ByteArray, masterKey: PGPPublicKey): PGPPublicKeyRing? {
        if (keysGpg.isEmpty()) return null
        val rings = PGPPublicKeyRingCollection(decoderStream(keysGpg), fingerprintCalculator)
        for (ring in rings) {
            val primary = ring.publicKey
            if (primary.isMasterKey && primary.fingerprint.contentEquals(masterKey.fingerprint)) return ring
        }
        return null
    }

    private fun readSignatures(signatureAsc: ByteArray): List<PGPSignature> {
        if (signatureAsc.isEmpty()) return emptyList()
        val first = PGPObjectFactory(decoderStream(signatureAsc), fingerprintCalculator).nextObject()
        return if (first is PGPSignatureList) first.toList() else emptyList()
    }

    /**
     * Returns when [key] stops being valid (epoch millis, [Long.MAX_VALUE] for never), or null when it is not a
     * trusted signing subkey right now: its newest binding signature must verify with [masterKey], allow signing
     * and carry a valid cross-certification by the subkey itself, and the subkey must be neither revoked nor expired.
     */
    private fun trustedSigningKeyExpiry(masterKey: PGPPublicKey, key: PGPPublicKey, nowMillis: Long): Long? {
        var newest: PGPSignature? = null
        for (signature in key.signatures) {
            when (signature.signatureType) {
                PGPSignature.SUBKEY_REVOCATION -> return null
                PGPSignature.SUBKEY_BINDING -> {
                    val current = newest
                    val newer = current == null || signature.creationTime.after(current.creationTime)
                    if (newer && bindingValid(masterKey, key, signature)) newest = signature
                }
            }
        }
        val binding = newest ?: return null
        val hashed = binding.hashedSubPackets ?: return null
        if ((hashed.keyFlags and KeyFlags.SIGN_DATA) == 0) return null
        if (!crossCertified(masterKey, key, binding)) return null

        val validSeconds = hashed.keyExpirationTime
        val expiry = if (validSeconds > 0) key.creationTime.time + validSeconds * 1000 else Long.MAX_VALUE
        return if (nowMillis < expiry) expiry else null
    }

    private fun bindingValid(masterKey: PGPPublicKey, key: PGPPublicKey, binding: PGPSignature): Boolean {
        if (binding.hashAlgorithm !in STRONG_HASHES) return false
        binding.init(verifierProvider, masterKey)
        return binding.verifyCertification(masterKey, key)
    }

    /** A signing subkey proves it belongs to the master with an embedded primary key binding signature. */
    private fun crossCertified(masterKey: PGPPublicKey, key: PGPPublicKey, binding: PGPSignature): Boolean {
        val embedded = buildList {
            binding.hashedSubPackets?.embeddedSignatures?.let { addAll(it) }
            binding.unhashedSubPackets?.embeddedSignatures?.let { addAll(it) }
        }
        return embedded.any { cross ->
            if (cross.signatureType != PGPSignature.PRIMARYKEY_BINDING || cross.hashAlgorithm !in STRONG_HASHES) {
                false
            } else {
                cross.init(verifierProvider, key)
                cross.verifyCertification(masterKey, key)
            }
        }
    }

    private fun dataSignatureValid(
        signature: PGPSignature,
        key: PGPPublicKey,
        registryJson: ByteArray,
        keyExpiry: Long,
        nowMillis: Long,
    ): Boolean {
        val createdAt = signature.creationTime.time
        if (createdAt < key.creationTime.time || createdAt > keyExpiry) return false
        val validSeconds = signature.hashedSubPackets?.signatureExpirationTime ?: 0L
        if (validSeconds > 0 && createdAt + validSeconds * 1000 < nowMillis) return false

        signature.init(verifierProvider, key)
        signature.update(registryJson)
        return signature.verify()
    }

    /** Binary OpenPGP data starts with a byte whose high bit is set; anything else is armored text. */
    private fun decoderStream(data: ByteArray): InputStream {
        val raw = ByteArrayInputStream(data)
        return if ((data[0].toInt() and 0x80) != 0) raw else ArmoredInputStream(raw)
    }
}
