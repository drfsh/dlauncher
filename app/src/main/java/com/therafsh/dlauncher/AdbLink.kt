package com.therafsh.dlauncher

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The six digits were not those that the phone shows. */
class WrongCode : IOException("wrong code")

/** The phone does not know dLauncher's key, or not any more. */
class NotPaired : IOException("not paired")

/**
 * Talks to the adb of this very phone, the way a computer does with "adb pair" and "adb shell" over Wi-Fi. Never to another
 * device: the address is always the phone itself.
 */
object AdbLink {
    private const val HERE = "127.0.0.1"

    private fun socket(port: Int) = Socket().apply {
        soTimeout = 8000
        tcpNoDelay = true
        connect(InetSocketAddress(HERE, port), 3000)
    }

    // ---- pairing ----------------------------------------------------------------------------------------------

    /** Makes the phone know our key from now on. [code] is what it shows under "Pair device with pairing code". */
    fun pair(port: Int, code: String, me: AdbIdentity, name: String) = socket(port).use { s ->
        val tls = AdbTls(s.getInputStream(), s.getOutputStream(), me)
        tls.handshake()
        val spake = Spake2(code.toByteArray() + tls.export("adb-label\u0000", 64))
        tls.write(packet(0, spake.message))
        val key = spake.key(answer(tls, 0))
        val aes = SecretKeySpec(Hkdf.expand(Hkdf.extract(ByteArray(0), key), "adb pairing_auth aes-128-gcm key".toByteArray(), 16), "AES")
        fun crypt(mode: Int, data: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, aes, GCMParameterSpec(128, ByteArray(12)))
            doFinal(data)
        }
        // type 0, a public key, in a field of fixed size
        tls.write(packet(1, crypt(Cipher.ENCRYPT_MODE, (byteArrayOf(0) + publicKey(me, name)).copyOf(8192))))
        // with another code the phone cannot read this, and hangs up
        try {
            crypt(Cipher.DECRYPT_MODE, answer(tls, 1))
        } catch (e: AEADBadTagException) {
            throw WrongCode()
        } catch (e: java.io.EOFException) {
            throw WrongCode()
        } catch (e: TlsAlert) {
            throw WrongCode()
        }
    }

    private fun packet(type: Int, body: ByteArray) = ByteBuffer.allocate(6 + body.size).put(1).put(type.toByte()).putInt(body.size).put(body).array()

    private fun answer(tls: AdbTls, type: Int): ByteArray {
        val head = ByteBuffer.wrap(tls.read(6))
        if (head.get().toInt() != 1 || head.get().toInt() != type) throw IOException("unknown answer")
        val size = head.getInt()
        if (size !in 1..16384) throw IOException("answer of $size bytes")
        return tls.read(size)
    }

    /** The form in which adb keeps keys: the number, and two more made from it for quick arithmetic, lowest byte first. */
    private fun publicKey(me: AdbIdentity, name: String): ByteArray {
        val word = BigInteger.ONE.shiftLeft(32)
        val b = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(64)
        b.putInt(word.subtract(me.modulus.modInverse(word)).toInt())
        b.put(little(me.modulus, 256))
        b.put(little(BigInteger.ONE.shiftLeft(4096).mod(me.modulus), 256))
        b.putInt(me.exponent.toInt())
        return Base64.getEncoder().encode(b.array()) + " $name\u0000".toByteArray()
    }

    // ---- commands ---------------------------------------------------------------------------------------------

    private class Packet(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private const val CNXN = 0x4e584e43
    private const val STLS = 0x534c5453
    private const val OPEN = 0x4e45504f
    private const val OKAY = 0x59414b4f
    private const val WRTE = 0x45545257
    private const val CLSE = 0x45534c43

    private fun pack(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) =
        ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(arg0).putInt(arg1).putInt(data.size).putInt(data.sumOf { it.toInt() and 255 }).putInt(command.inv())
            .put(data).array()

    private fun unpack(read: (Int) -> ByteArray): Packet {
        val h = ByteBuffer.wrap(read(24)).order(ByteOrder.LITTLE_ENDIAN)
        val command = h.getInt()
        val arg0 = h.getInt()
        val arg1 = h.getInt()
        val size = h.getInt()
        h.getInt()
        if (h.getInt() != command.inv() || size !in 0..(1 shl 20)) throw IOException("not adb")
        return Packet(command, arg0, arg1, if (size == 0) ByteArray(0) else read(size))
    }

    /** Runs [command] as adb's shell and gives back what it says. */
    fun shell(port: Int, command: String, me: AdbIdentity): String = socket(port).use { s ->
        val input = java.io.DataInputStream(s.getInputStream())
        val hello = pack(CNXN, 0x01000001, 65536, "host::".toByteArray())
        s.getOutputStream().write(hello)
        // without the encryption the phone would let nobody in who has only been paired
        if (unpack { n -> ByteArray(n).also { input.readFully(it) } }.command != STLS) throw IOException("no TLS")
        s.getOutputStream().write(pack(STLS, 0x01000000, 0))
        val tls = AdbTls(input, s.getOutputStream(), me)
        tls.handshake()
        try {
            if (unpack(tls::read).command != CNXN) throw IOException("no connection")
        } catch (e: TlsAlert) {
            throw NotPaired()
        } catch (e: java.io.EOFException) {
            throw NotPaired()
        }
        tls.write(pack(OPEN, 1, 0, "shell:$command\u0000".toByteArray()))
        val out = ByteArrayOutputStream()
        while (true) {
            val p = unpack(tls::read)
            when (p.command) {
                WRTE -> {
                    out.write(p.data)
                    tls.write(pack(OKAY, 1, p.arg0))
                }
                CLSE -> break
            }
        }
        out.toString("UTF-8")
    }

    internal fun little(n: BigInteger, size: Int): ByteArray {
        val b = n.toByteArray()
        return ByteArray(size) { if (it < b.size) b[b.size - 1 - it] else 0 }
    }
}

/**
 * Two sides that know the same short code agree on a strong key, and who listens or guesses learns nothing of the code.
 * This is SPAKE2 on edwards25519 the way BoringSSL does it (spake25519.cc), which is not quite that of the standard.
 */
internal class Spake2(password: ByteArray) {
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private val hash = MessageDigest.getInstance("SHA-512").digest(password)

    /** A multiple of eight: BoringSSL adds the order of the group, which changes nothing else, until it is one. */
    private val scalar = big(hash).mod(ORDER).let { s -> (0 until 8).map { s + ORDER * BigInteger.valueOf(it.toLong()) }.first { it.toInt() and 7 == 0 } }
    private val secret = big(ByteArray(64).also { SecureRandom().nextBytes(it) }).mod(ORDER).shiftLeft(3)

    /** What the other side has to get. */
    val message = encode(add(times(BASE, secret), times(M, scalar)))

    /** The key, from what the other side has sent. */
    fun key(theirs: ByteArray): ByteArray {
        if (theirs.size != 32) throw IOException("message of ${theirs.size} bytes")
        val mask = times(N, scalar)
        val shared = encode(times(add(decode(theirs), Point((P - mask.x).mod(P), mask.y, mask.z, (P - mask.t).mod(P))), secret))
        val sha = MessageDigest.getInstance("SHA-512")
        for (part in listOf("adb pair client\u0000".toByteArray(), "adb pair server\u0000".toByteArray(), message, theirs, shared, hash)) {
            sha.update(AdbLink.little(BigInteger.valueOf(part.size.toLong()), 8))
            sha.update(part)
        }
        return sha.digest()
    }

    private companion object {
        val P: BigInteger = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
        val ORDER: BigInteger = BigInteger.ONE.shiftLeft(252) + BigInteger("27742317777372353535851937790883648493")
        val D: BigInteger = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
        val BASE = decode(hex("5866666666666666666666666666666666666666666666666666666666666666"))
        val M = decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))
        val N = decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))

        fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        fun big(little: ByteArray) = BigInteger(1, little.reversedArray())

        fun add(a: Point, b: Point): Point {
            val s = ((a.y - a.x) * (b.y - b.x)).mod(P)
            val u = ((a.y + a.x) * (b.y + b.x)).mod(P)
            val v = (a.t * b.t * D).shiftLeft(1).mod(P)
            val w = (a.z * b.z).shiftLeft(1).mod(P)
            val e = u - s
            val f = w - v
            val g = w + v
            val h = u + s
            return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
        }

        fun times(p: Point, n: BigInteger): Point {
            var r = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
            for (i in n.bitLength() - 1 downTo 0) {
                r = add(r, r)
                if (n.testBit(i)) r = add(r, p)
            }
            return r
        }

        fun encode(p: Point): ByteArray {
            val i = p.z.modInverse(P)
            val out = AdbLink.little((p.y * i).mod(P), 32)
            if ((p.x * i).mod(P).testBit(0)) out[31] = (out[31].toInt() or 128).toByte()
            return out
        }

        fun decode(b: ByteArray): Point {
            val y = big(b).clearBit(255)
            val yy = (y * y).mod(P)
            val square = ((yy - BigInteger.ONE) * (D * yy + BigInteger.ONE).modInverse(P)).mod(P)
            var x = square.modPow((P + BigInteger.valueOf(3)).shiftRight(3), P)
            if ((x * x).mod(P) != square) x = (x * BigInteger.TWO.modPow((P - BigInteger.ONE).shiftRight(2), P)).mod(P)
            if ((x * x).mod(P) != square) throw IOException("not a point")
            if (x.testBit(0) != (b[31].toInt() and 128 != 0)) x = (P - x).mod(P)
            return Point(x, y, BigInteger.ONE, (x * y).mod(P))
        }
    }
}
