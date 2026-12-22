package com.pixmickey.phone.network

import org.json.JSONObject
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Pairing and encryption. See "Pairing" in protocol/PROTOCOL.md; the Mac side is Pairing.swift.
 */

interface PairingStore {
    val phoneId: String
    fun secret(macId: String): ByteArray?
    fun save(macId: String, secret: ByteArray)
    fun clear()
}

private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

/** HKDF-SHA256, one 32-byte block. */
internal fun hkdf(ikm: ByteArray, salt: ByteArray, info: String): ByteArray =
    hmac(hmac(salt, ikm), info.toByteArray() + byteArrayOf(1))

private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

private fun b64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)
private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

/** AES-GCM with one key per direction and a counter nonce, so replayed or reordered frames fail. */
class SecureChannel(secret: ByteArray, macNonce: ByteArray, phoneNonce: ByteArray) {
    private val sendKey = SecretKeySpec(hkdf(secret, macNonce + phoneNonce, "mickey p2m"), "AES")
    private val receiveKey = SecretKeySpec(hkdf(secret, macNonce + phoneNonce, "mickey m2p"), "AES")
    private var sent = 0L
    private var received = 0L

    private fun cipher(mode: Int, key: SecretKeySpec, counter: Long): Cipher {
        val nonce = java.nio.ByteBuffer.allocate(12).putInt(0).putLong(counter).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, nonce)) }
    }

    @Synchronized
    fun seal(text: String): String =
        b64(cipher(Cipher.ENCRYPT_MODE, sendKey, sent++).doFinal(text.toByteArray()))

    @Synchronized
    fun open(frame: String): String {
        val plain = cipher(Cipher.DECRYPT_MODE, receiveKey, received).doFinal(unb64(frame))
        received++
        return String(plain)
    }
}

private object P256 {
    val params: ECParameterSpec = AlgorithmParameters.getInstance("EC").run {
        init(ECGenParameterSpec("secp256r1"))
        getParameterSpec(ECParameterSpec::class.java)
    }

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private fun fixed(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return ByteArray(32).also {
            val n = minOf(32, bytes.size)
            System.arraycopy(bytes, bytes.size - n, it, 32 - n, n)
        }
    }

    /** 0x04 || x || y */
    fun encode(key: ECPublicKey): ByteArray = byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)

    fun decode(data: ByteArray): ECPublicKey {
        require(data.size == 65 && data[0] == 4.toByte()) { "bad public key" }
        val x = BigInteger(1, data.copyOfRange(1, 33))
        val y = BigInteger(1, data.copyOfRange(33, 65))
        val p = (params.curve.field as ECFieldFp).p
        // Reject points that are not on the curve.
        val right = x.pow(3).add(params.curve.a.multiply(x)).add(params.curve.b).mod(p)
        require(x < p && y < p && y.multiply(y).mod(p) == right) { "bad public key" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params)) as ECPublicKey
    }
}

/** The phone's side of one connection. Nothing from a Mac is obeyed until this says Authenticated. */
class PhoneHandshake(
    private val store: PairingStore,
    private val nonce: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) },
    private val keyPair: KeyPair = P256.newKeyPair()
) {
    sealed class Step {
        /** Send and keep waiting. */
        data class Send(val frames: List<String>) : Step()
        /** New Mac: ask the user to type this code. */
        data class ShowCode(val code: String) : Step()
        data class Authenticated(val frames: List<String>) : Step()
    }

    private var macId = ""
    private var macNonce = ByteArray(0)
    private var commitment = ByteArray(0)
    private var pendingSecret: ByteArray? = null
    var pendingCode: String? = null
        private set
    var channel: SecureChannel? = null
        private set

    /** Throws on anything unexpected; the caller then closes the connection. */
    fun receive(frame: String): Step {
        channel?.let {
            // While waiting for the user, the Mac has nothing to say yet.
            check(pendingCode == null) { "not approved" }
            check(it.open(frame) == AUTH) { "bad auth" }
            return Step.Authenticated(listOf(it.seal(AUTH)))
        }
        val message = JSONObject(frame)
        return when (message.getString("type")) {
            "hello" -> {
                check(macId.isEmpty() && message.getInt("v") == 2) { "bad hello" }
                macId = message.getString("mac_id")
                require(macId.length in 1..64) { "bad mac id" }
                macNonce = unb64(message.getString("nonce"))
                commitment = unb64(message.getString("commit"))
                val secret = store.secret(macId).takeUnless { message.getBoolean("want_pair") }
                val reply = JSONObject()
                    .put("type", "hello_ack")
                    .put("phone_id", store.phoneId)
                    .put("nonce", b64(nonce))
                    .put("known", secret != null)
                if (secret != null) {
                    channel = SecureChannel(secret, macNonce, nonce)
                } else {
                    reply.put("pub", b64(P256.encode(keyPair.public as ECPublicKey)))
                }
                Step.Send(listOf(reply.toString()))
            }
            "pair_reveal" -> {
                check(macId.isNotEmpty()) { "no hello" }
                val macPublic = unb64(message.getString("pub"))
                // The Mac committed to its key before seeing ours, so nobody can steer the code.
                check(MessageDigest.isEqual(sha256(macPublic + macNonce), commitment)) { "bad commitment" }
                val shared = KeyAgreement.getInstance("ECDH").run {
                    init(keyPair.private)
                    doPhase(P256.decode(macPublic), true)
                    generateSecret()
                }
                val secret = hkdf(shared, "mickey-pair".toByteArray(), "secret")
                pendingSecret = secret
                channel = SecureChannel(secret, macNonce, nonce)
                val code = code(macPublic, P256.encode(keyPair.public as ECPublicKey), macNonce, nonce)
                pendingCode = code
                Step.ShowCode(code)
            }
            else -> error("not authenticated")
        }
    }

    /** The user typed `code`. Returns the frame that finishes pairing, or null if it is not this Mac's code. */
    fun approve(code: String): String? {
        val secret = pendingSecret ?: return null
        if (code != pendingCode) return null
        store.save(macId, secret)
        pendingSecret = null
        pendingCode = null
        return channel?.seal(AUTH)
    }

    companion object {
        private const val AUTH = "{\"type\":\"auth\"}"

        internal fun code(macPublic: ByteArray, phonePublic: ByteArray, macNonce: ByteArray, phoneNonce: ByteArray): String {
            val digest = sha256(macPublic + phonePublic + macNonce + phoneNonce)
            val number = java.nio.ByteBuffer.wrap(digest, 0, 4).int.toLong() and 0xffffffffL
            return (number % 10000).toString().padStart(4, '0')
        }
    }
}
