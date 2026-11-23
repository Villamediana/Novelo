package com.villamediana.novelo.social

import com.villamediana.novelo.sync.SyncCrypto
import com.villamediana.novelo.sync.SyncCrypto.Companion.b64u
import com.villamediana.novelo.sync.SyncCrypto.Companion.unb64u
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The locks between friends (1.84), all made on the phones (the server only carries what comes out):
 *
 * - Each phone has a key pair (ECDH P-256) for its friends.
 * - An invite link carries a code (the server's) and a secret (16 bytes, only in the link, after the #).
 *   The inviter's card (name and public key) goes to the server sealed with a key made from the secret;
 *   the one who accepts sends theirs the same way. A card says its own public key: the server can't swap
 *   a key for its own without making a card, which takes the secret.
 * - The two then share a key: HKDF(ECDH ‖ secret, salt = the code, "novelo-friend-pair-v1"). With it each
 *   one's card is kept up to date (a new name) and the key of something shared is handed over.
 * - Something shared has its own key (32 bytes, made by the one who shares it): every change, and where
 *   each one is writing, is sealed with it (AAD = the doc's id and what it is).
 */
object FriendCrypto {
    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private const val IV = 12

    /** What a phone says of itself to a friend. */
    @Serializable
    data class Card(val name: String, val pub: String, val hue: Int = 0)

    /** A key pair for friends: the public part raw (65 bytes, base64url), the private one as PKCS#8. */
    class Pair(val pub: String, val private: ByteArray)

    fun newPair(): Pair {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
        return Pair(b64u(raw(kp.public as ECPublicKey)), kp.private.encoded)
    }

    fun newSecret(): ByteArray = ByteArray(16).also(random::nextBytes)

    fun newDocKey(): ByteArray = ByteArray(32).also(random::nextBytes)

    /** A new doc's id (as the server takes it: 24 base64url letters). */
    fun newDocId(): String = b64u(ByteArray(18).also(random::nextBytes))

    /** A phone's own site in a doc (where its ids come from). */
    fun newSite(): String = b64u(ByteArray(6).also(random::nextBytes))

    private fun inviteKey(secret: ByteArray): ByteArray = SyncCrypto.hkdf(secret, "novelo-friend-v1".toByteArray(), "invite".toByteArray(), 32)

    /** [card] sealed with the invite's secret (both ends know it; the server never does). */
    fun sealInviteCard(secret: ByteArray, card: Card): String = b64u(gcm(true, inviteKey(secret), json.encodeToString(Card.serializer(), card).toByteArray(), CARD_AAD))

    fun openInviteCard(secret: ByteArray, sealed: String): Card = json.decodeFromString(Card.serializer(), String(gcm(false, inviteKey(secret), unb64u(sealed), CARD_AAD)))

    /** The key two friends share (each one from their own private key and the other's public one). */
    fun pairKey(private: ByteArray, theirPub: String, secret: ByteArray, code: String): ByteArray {
        val shared = KeyAgreement.getInstance("ECDH").apply {
            init(privateKey(private))
            doPhase(publicKey(unb64u(theirPub)), true)
        }.generateSecret()
        return SyncCrypto.hkdf(shared + secret, code.toByteArray(), "novelo-friend-pair-v1".toByteArray(), 32)
    }

    /** A card kept up to date (a new name): sealed with the pair's key ("2:" tells it apart from the invite's). */
    fun sealCard(pair: ByteArray, card: Card): String = "2" + b64u(gcm(true, pair, json.encodeToString(Card.serializer(), card).toByteArray(), CARD_AAD))

    /** A friend's card, whichever key it is in. */
    fun openCard(pair: ByteArray?, secret: ByteArray, sealed: String): Card =
        if (sealed.startsWith("2") && pair != null) runCatching { json.decodeFromString(Card.serializer(), String(gcm(false, pair, unb64u(sealed.substring(1)), CARD_AAD))) }.getOrNull()
            ?: openInviteCard(secret, sealed)
        else openInviteCard(secret, sealed)

    /** A doc's key for a friend (with the key the owner and that friend share). */
    fun wrapDocKey(pair: ByteArray, doc: String, key: ByteArray): String = b64u(gcm(true, pair, key, "novelo-doc-key\n$doc".toByteArray()))

    fun unwrapDocKey(pair: ByteArray, doc: String, wrapped: String): ByteArray = gcm(false, pair, unb64u(wrapped), "novelo-doc-key\n$doc".toByteArray())

    /** A change (or where someone is) of doc [doc], sealed: standard base64, as the server takes it. */
    fun seal(key: ByteArray, doc: String, what: String, plain: ByteArray): String = Base64.getEncoder().encodeToString(gcm(true, key, plain, "novelo-doc\n$doc\n$what".toByteArray()))

    fun open(key: ByteArray, doc: String, what: String, sealed: String): ByteArray = gcm(false, key, Base64.getDecoder().decode(sealed), "novelo-doc\n$doc\n$what".toByteArray())

    private val CARD_AAD = "novelo-card".toByteArray()

    private fun gcm(encrypt: Boolean, key: ByteArray, input: ByteArray, aad: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        return if (encrypt) {
            val iv = ByteArray(IV).also(random::nextBytes)
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            c.updateAAD(aad)
            iv + c.doFinal(input)
        } else {
            require(input.size > IV + 16) { "curto demais" }
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, input, 0, IV))
            c.updateAAD(aad)
            c.doFinal(input, IV, input.size - IV)
        }
    }

    // ------------------------------------------------------------------ P-256

    private val P256: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    }

    private fun privateKey(pkcs8: ByteArray): PrivateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(pkcs8))

    fun publicKey(raw: ByteArray): ECPublicKey {
        require(raw.size == 65 && raw[0] == 4.toByte()) { "P-256 raw key: 65 bytes" }
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), P256)) as ECPublicKey
    }

    private fun raw(key: ECPublicKey): ByteArray {
        fun fixed(n: BigInteger) = n.toByteArray().let { b -> if (b.size == 32) b else if (b.size > 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b }
        return byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)
    }
}
