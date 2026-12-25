package com.therafsh.dlauncher

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The phone has closed the connection with this alert of TLS. */
class TlsAlert(val code: Int) : IOException("TLS alert $code")

/** Who dLauncher is to the phone's adb: a key and its certificate. The key itself may stay locked away in the phone. */
class AdbIdentity(val certificate: ByteArray, val modulus: BigInteger, val exponent: BigInteger, val sign: (ByteArray) -> ByteArray)

/** What TLS 1.3 and the pairing both make their keys with. */
internal object Hkdf {
    fun mac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

    fun extract(salt: ByteArray, key: ByteArray) = mac(if (salt.isEmpty()) ByteArray(32) else salt, key)

    fun expand(key: ByteArray, info: ByteArray, size: Int): ByteArray {
        var out = ByteArray(0)
        var last = ByteArray(0)
        var i = 1
        while (out.size < size) {
            last = mac(key, last + info + byteArrayOf(i++.toByte()))
            out += last
        }
        return out.copyOf(size)
    }
}

/**
 * The client's side of TLS 1.3, as much of it as the phone's own adb speaks: one cipher (AES-128-GCM), one curve (P-256),
 * and a certificate on both sides. It is here because the pairing mixes the secret of the connection into the code
 * ([export]), and Android gives that secret to no app.
 *
 * The certificate of the other side is not checked, and adb on a computer does not check it either: during the pairing the
 * code proves who is there, and later nothing secret is said. Only connections within the phone are made ([AdbLink]).
 */
class AdbTls(input: InputStream, private val output: OutputStream, private val me: AdbIdentity) {
    private class Keys(secret: ByteArray) {
        private val key = SecretKeySpec(label(secret, "key", ByteArray(0), 16), "AES")
        private val iv = label(secret, "iv", ByteArray(0), 12)
        private var count = 0L

        fun run(mode: Int, head: ByteArray, data: ByteArray): ByteArray {
            val nonce = iv.copyOf()
            for (i in 0 until 8) nonce[11 - i] = (nonce[11 - i].toInt() xor (count ushr 8 * i).toInt()).toByte()
            count++
            return Cipher.getInstance("AES/GCM/NoPadding").run {
                init(mode, key, GCMParameterSpec(128, nonce))
                updateAAD(head)
                doFinal(data)
            }
        }
    }

    private val input = DataInputStream(input)
    private var reads: Keys? = null
    private var writes: Keys? = null
    private val transcript = MessageDigest.getInstance("SHA-256")
    private var hello = ByteArray(0)
    private var data = ByteArray(0)
    private lateinit var exporter: ByteArray

    // ---- records ----------------------------------------------------------------------------------------------

    private fun record(): Pair<Int, ByteArray> {
        while (true) {
            val head = ByteArray(5).also { input.readFully(it) }
            val size = (head[3].toInt() and 255 shl 8) or (head[4].toInt() and 255)
            if (size > 16640) throw IOException("record of $size bytes")
            val body = ByteArray(size).also { input.readFully(it) }
            val k = reads
            var type = head[0].toInt()
            var plain = body
            if (type == 20) continue
            if (k != null && type == 23) {
                val open = k.run(Cipher.DECRYPT_MODE, head, body)
                val end = open.indexOfLast { it.toInt() != 0 }
                if (end < 0) throw IOException("empty record")
                type = open[end].toInt()
                plain = open.copyOf(end)
            } else if (k != null && type != 21) throw IOException("record in the clear")
            if (type == 21) throw TlsAlert(if (plain.size > 1) plain[1].toInt() and 255 else -1)
            return type to plain
        }
    }

    private fun send(type: Int, body: ByteArray) {
        val k = writes
        val out = if (k == null) byteArrayOf(type.toByte(), 3, 3) + short(body.size) + body else {
            val head = byteArrayOf(23, 3, 3) + short(body.size + 17)
            head + k.run(Cipher.ENCRYPT_MODE, head, body + type.toByte())
        }
        output.write(out)
        output.flush()
    }

    /** The next message of the handshake: its type and its body. */
    private fun message(expected: Int): ByteArray {
        while (hello.size < 4 || hello.size < 4 + size3(hello, 1)) {
            val (type, body) = record()
            if (type != 22) throw IOException("record $type in the handshake")
            hello += body
        }
        val m = hello.copyOf(4 + size3(hello, 1))
        hello = hello.copyOfRange(m.size, hello.size)
        if (m[0].toInt() != expected) throw IOException("message ${m[0]} instead of $expected")
        // the check in the last message is over everything before it
        if (expected != FINISHED) transcript.update(m)
        last = m
        return m.copyOfRange(4, m.size)
    }

    private var last = ByteArray(0)

    private fun tell(type: Int, body: ByteArray) {
        val m = byteArrayOf(type.toByte()) + size3(body.size) + body
        transcript.update(m)
        send(22, m)
    }

    private fun sofar() = (transcript.clone() as MessageDigest).digest()

    // ---- handshake --------------------------------------------------------------------------------------------

    fun handshake() {
        val pair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        val point = (pair.public as ECPublicKey).w.let { byteArrayOf(4) + fixed(it.affineX) + fixed(it.affineY) }
        val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val extensions = extension(43, byteArrayOf(2, 3, 4)) +
            extension(10, byteArrayOf(0, 2, 0, 0x17)) +
            extension(13, byteArrayOf(0, 6, 8, 4, 4, 3, 4, 1)) +
            extension(51, short(point.size + 4) + byteArrayOf(0, 0x17) + short(point.size) + point)
        tell(1, byteArrayOf(3, 3) + random + byteArrayOf(0, 0, 2, 0x13, 1, 1, 0) + short(extensions.size) + extensions)

        val shared = KeyAgreement.getInstance("ECDH").run {
            init(pair.private)
            doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(share(message(2)), curve)), true)
            generateSecret()
        }
        val none = MessageDigest.getInstance("SHA-256").digest()
        val early = Hkdf.extract(ByteArray(0), ByteArray(32))
        val hand = Hkdf.extract(label(early, "derived", none, 32), shared)
        val mine = label(hand, "c hs traffic", sofar(), 32)
        val theirs = label(hand, "s hs traffic", sofar(), 32)
        reads = Keys(theirs)

        message(8)
        // the phone asks for our certificate, always
        val asked = message(13)
        val context = asked.copyOf(1 + (asked[0].toInt() and 255))
        message(11)
        message(15)
        val before = sofar()
        val finished = message(FINISHED)
        if (!MessageDigest.isEqual(finished, Hkdf.mac(label(theirs, "finished", ByteArray(0), 32), before))) throw IOException("wrong end of the handshake")
        transcript.update(last)

        val master = Hkdf.extract(label(hand, "derived", none, 32), ByteArray(32))
        val done = sofar()
        exporter = label(master, "exp master", done, 32)

        writes = Keys(mine)
        val cert = size3(me.certificate.size) + me.certificate + byteArrayOf(0, 0)
        tell(11, context + size3(cert.size) + cert)
        val signature = me.sign(ByteArray(64) { 32 } + "TLS 1.3, client CertificateVerify".toByteArray() + 0 + sofar())
        tell(15, byteArrayOf(8, 4) + short(signature.size) + signature)
        tell(FINISHED, Hkdf.mac(label(mine, "finished", ByteArray(0), 32), sofar()))
        reads = Keys(label(master, "s ap traffic", done, 32))
        writes = Keys(label(master, "c ap traffic", done, 32))
    }

    /** The key of the other side, from its first message. */
    private fun share(m: ByteArray): ECPoint {
        if (m.copyOfRange(2, 34).contentEquals(RETRY)) throw IOException("the phone wants another curve")
        var at = 35 + (m[34].toInt() and 255)
        if (m[at].toInt() != 0x13 || m[at + 1].toInt() != 1) throw IOException("another cipher")
        at += 5
        while (at < m.size) {
            val size = size2(m, at + 2)
            if (size2(m, at) == 51) {
                if (size != 69 || size2(m, at + 4) != 0x17 || m[at + 8].toInt() != 4) throw IOException("another curve")
                return ECPoint(BigInteger(1, m.copyOfRange(at + 9, at + 41)), BigInteger(1, m.copyOfRange(at + 41, at + 73)))
            }
            at += 4 + size
        }
        throw IOException("no key")
    }

    // ---- afterwards -------------------------------------------------------------------------------------------

    /** A secret that only the two ends of this connection know. */
    fun export(name: String, size: Int): ByteArray {
        val none = MessageDigest.getInstance("SHA-256").digest()
        return label(label(exporter, name, none, 32), "exporter", none, size)
    }

    fun write(bytes: ByteArray) {
        var at = 0
        while (at < bytes.size) {
            val end = minOf(bytes.size, at + 16384)
            send(23, bytes.copyOfRange(at, end))
            at = end
        }
    }

    fun read(size: Int): ByteArray {
        val out = ByteArrayOutputStream()
        while (out.size() < size) {
            while (data.isEmpty()) {
                val (type, body) = record()
                // tickets for a next time, which are not used
                if (type == 22 && body.isNotEmpty() && body[0].toInt() == 4) continue
                if (type != 23) throw IOException("record $type")
                data = body
            }
            val n = minOf(size - out.size(), data.size)
            out.write(data, 0, n)
            data = data.copyOfRange(n, data.size)
        }
        return out.toByteArray()
    }

    private companion object {
        const val FINISHED = 20

        /** The random number that says "try again". */
        val RETRY = BigInteger("cf21ad74e59a6111be1d8c021e65b891c2a211167abb8c5e079e09e2c8a8339c", 16).toByteArray().takeLast(32).toByteArray()

        val curve: ECParameterSpec = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }

        fun label(secret: ByteArray, name: String, context: ByteArray, size: Int): ByteArray {
            val full = "tls13 $name".toByteArray()
            return Hkdf.expand(secret, short(size) + full.size.toByte() + full + context.size.toByte() + context, size)
        }

        fun extension(type: Int, body: ByteArray) = short(type) + short(body.size) + body
        fun short(n: Int) = byteArrayOf((n shr 8).toByte(), n.toByte())
        fun size3(n: Int) = byteArrayOf((n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        fun size2(b: ByteArray, at: Int) = (b[at].toInt() and 255 shl 8) or (b[at + 1].toInt() and 255)
        fun size3(b: ByteArray, at: Int) = (b[at].toInt() and 255 shl 16) or size2(b, at + 1)
        fun fixed(n: BigInteger) = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
    }
}
