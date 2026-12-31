package com.trigco.nitrogen.core

import com.jcraft.jsch.KeyPairGenEdDSA
import com.jcraft.jsch.SignatureEdDSA
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin Ed25519 (RFC 8032) for JSch on Android.
 *
 * JSch's built-in Ed25519 needs Java 15+ (desktop) or
 * BouncyCastle (multi-MB); neither exists on Android, yet
 * ssh-ed25519 is the default host-key and user-key type on
 * modern OpenSSH and Dropbear. This implementation is
 * registered with JSch in place of both, so ed25519 host
 * keys verify and ed25519 private keys sign with no extra
 * dependency. Extended twisted-Edwards coordinates over
 * BigInteger; one sign/verify per connection, so the
 * constant-time/fancy-field tradeoffs of a hot path do not
 * apply — correctness is pinned by RFC 8032 test vectors
 * in SshTest.
 */
object Ed25519 {
    // BigInteger.TWO is API 33+; Md device is API 27.
    private val TWO: BigInteger = BigInteger.valueOf(2)
    private val P: BigInteger =
        BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(
            BigInteger(
                "27742317777372353535851937790883648493",
            ),
        )
    private val D: BigInteger = BigInteger(
        "37095705934669439343138083508754565189542113879843219016388785533085940283555",
    )
    private val I: BigInteger = TWO.modPow(
        P.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), P,
    )
    private val BY: BigInteger = BigInteger.valueOf(4)
        .multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
    private val BX: BigInteger = recoverX(BY, 0)

    private class Point(
        val x: BigInteger, val y: BigInteger,
        val z: BigInteger, val t: BigInteger,
    )

    private val BASE = Point(
        BX, BY, BigInteger.ONE, BX.multiply(BY).mod(P),
    )
    private val IDENTITY = Point(
        BigInteger.ZERO, BigInteger.ONE,
        BigInteger.ONE, BigInteger.ZERO,
    )

    private fun mod(v: BigInteger): BigInteger = v.mod(P)

    private fun add(p: Point, q: Point): Point {
        val a = mod(p.y.subtract(p.x).multiply(q.y.subtract(q.x)))
        val b = mod(p.y.add(p.x).multiply(q.y.add(q.x)))
        val c = mod(
            TWO.multiply(D).multiply(p.t).multiply(q.t),
        )
        val d = mod(TWO.multiply(p.z).multiply(q.z))
        val e = mod(b.subtract(a))
        val f = mod(d.subtract(c))
        val g = mod(d.add(c))
        val h = mod(b.add(a))
        return Point(
            mod(e.multiply(f)), mod(g.multiply(h)),
            mod(f.multiply(g)), mod(e.multiply(h)),
        )
    }

    private fun double(p: Point): Point {
        val a = mod(p.x.multiply(p.x))
        val b = mod(p.y.multiply(p.y))
        val c = mod(TWO.multiply(p.z).multiply(p.z))
        val d = mod(a.negate())
        val e = mod(
            p.x.add(p.y).multiply(p.x.add(p.y))
                .subtract(a).subtract(b),
        )
        val g = mod(d.add(b))
        val f = mod(g.subtract(c))
        val h = mod(d.subtract(b))
        return Point(
            mod(e.multiply(f)), mod(g.multiply(h)),
            mod(f.multiply(g)), mod(e.multiply(h)),
        )
    }

    private fun scalarmult(p: Point, e: BigInteger): Point {
        var result = IDENTITY
        var addend = p
        var k = e
        while (k.signum() > 0) {
            if (k.testBit(0)) result = add(result, addend)
            addend = double(addend)
            k = k.shiftRight(1)
        }
        return result
    }

    private fun recoverX(y: BigInteger, sign: Int): BigInteger {
        val yy = mod(y.multiply(y))
        val xx = mod(
            yy.subtract(BigInteger.ONE).multiply(
                mod(D.multiply(yy).add(BigInteger.ONE))
                    .modInverse(P),
            ),
        )
        var x = xx.modPow(
            P.add(BigInteger.valueOf(3))
                .divide(BigInteger.valueOf(8)), P,
        )
        if (mod(x.multiply(x).subtract(xx)).signum() != 0) {
            x = mod(x.multiply(I))
        }
        if (x.testBit(0).toInt() != sign) x = P.subtract(x)
        return x
    }

    private fun Boolean.toInt(): Int = if (this) 1 else 0

    private fun encodePoint(p: Point): ByteArray {
        val zInv = p.z.modInverse(P)
        val x = mod(p.x.multiply(zInv))
        val y = mod(p.y.multiply(zInv))
        val bytes = leBytes(y, 32)
        if (x.testBit(0)) {
            bytes[31] = (bytes[31].toInt() or 0x80).toByte()
        }
        return bytes
    }

    private fun decodePoint(bytes: ByteArray): Point? {
        if (bytes.size != 32) return null
        val sign = (bytes[31].toInt() ushr 7) and 1
        val masked = bytes.copyOf()
        masked[31] = (masked[31].toInt() and 0x7F).toByte()
        val y = leInt(masked)
        if (y >= P) return null
        val x = try {
            recoverX(y, sign)
        } catch (_: Exception) {
            return null
        }
        // Reject points not on the curve (small-order etc.
        // still fail the verification equation below).
        val xx = mod(x.multiply(x))
        val yy = mod(y.multiply(y))
        val lhs = mod(yy.subtract(xx))
        val rhs = mod(
            BigInteger.ONE.add(D.multiply(xx).multiply(yy)),
        )
        if (lhs != rhs) return null
        return Point(x, y, BigInteger.ONE, mod(x.multiply(y)))
    }

    private fun leBytes(v: BigInteger, size: Int): ByteArray {
        val out = ByteArray(size)
        var value = v
        for (i in 0 until size) {
            out[i] = value.and(BigInteger.valueOf(0xFF)).toByte()
            value = value.shiftRight(8)
        }
        return out
    }

    private fun leInt(bytes: ByteArray): BigInteger {
        var value = BigInteger.ZERO
        for (i in bytes.indices.reversed()) {
            value = value.shiftLeft(8)
                .add(BigInteger.valueOf(bytes[i].toLong() and 0xFF))
        }
        return value
    }

    private fun sha512(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-512")
        parts.forEach { digest.update(it) }
        return digest.digest()
    }

    private fun clamp(hash: ByteArray): BigInteger {
        val a = hash.copyOfRange(0, 32)
        a[0] = (a[0].toInt() and 0xF8).toByte()
        a[31] = (a[31].toInt() and 0x7F).toByte()
        a[31] = (a[31].toInt() or 0x40).toByte()
        return leInt(a)
    }

    /** Public key (32 bytes) for a 32-byte seed. */
    fun publicKey(seed: ByteArray): ByteArray {
        require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
        val a = clamp(sha512(seed))
        return encodePoint(scalarmult(BASE, a))
    }

    /** RFC 8032 signature (64 bytes) of [message]. */
    fun sign(seed: ByteArray, message: ByteArray): ByteArray {
        require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
        val hash = sha512(seed)
        val a = clamp(hash)
        val prefix = hash.copyOfRange(32, 64)
        val public = encodePoint(scalarmult(BASE, a))
        val r = leInt(sha512(prefix, message)).mod(L)
        val rEncoded = encodePoint(scalarmult(BASE, r))
        val k = leInt(sha512(rEncoded, public, message)).mod(L)
        val s = r.add(k.multiply(a)).mod(L)
        return rEncoded + leBytes(s, 32)
    }

    /** True when [signature] is valid for [publicKey]. */
    fun verify(
        publicKey: ByteArray,
        message: ByteArray,
        signature: ByteArray,
    ): Boolean {
        if (publicKey.size != 32 || signature.size != 64) {
            return false
        }
        val a = decodePoint(publicKey) ?: return false
        val rEncoded = signature.copyOfRange(0, 32)
        val r = decodePoint(rEncoded) ?: return false
        val s = leInt(signature.copyOfRange(32, 64))
        if (s >= L) return false
        val k = leInt(sha512(rEncoded, publicKey, message)).mod(L)
        val left = encodePoint(scalarmult(BASE, s))
        val right = encodePoint(add(r, scalarmult(a, k)))
        return MessageDigest.isEqual(left, right)
    }
}

/** JSch SignatureEdDSA backed by [Ed25519]; registered for
 *  "ssh-ed25519" so host-key verify + key auth work. */
class NitrogenSignatureEd25519 : SignatureEdDSA {
    private var publicKey: ByteArray? = null
    private var seed: ByteArray? = null
    private val buffer = ByteArrayOutputStream()

    override fun init() {
        buffer.reset()
    }

    override fun setPubKey(key: ByteArray) {
        publicKey = key.copyOf()
    }

    override fun setPrvKey(key: ByteArray) {
        // JSch hands the raw 32-byte seed (OpenSSH private
        // section stores seed||public; KeyPairEd25519 splits
        // it before calling here). Tolerate the 64-byte form.
        seed = if (key.size == 64) {
            key.copyOfRange(0, 32)
        } else {
            key.copyOf()
        }
        if (publicKey == null && seed!!.size == 32) {
            publicKey = Ed25519.publicKey(seed!!)
        }
    }

    override fun update(data: ByteArray) {
        buffer.write(data)
    }

    override fun sign(): ByteArray =
        Ed25519.sign(
            seed ?: throw IllegalStateException("no Ed25519 key"),
            buffer.toByteArray(),
        )

    override fun verify(signature: ByteArray): Boolean {
        // JSch may pass the SSH wire form (string algo +
        // string signature); unwrap when it is not raw 64.
        val raw = if (signature.size == 64) {
            signature
        } else {
            unwrapWire(signature) ?: return false
        }
        val pub = publicKey ?: return false
        return Ed25519.verify(pub, buffer.toByteArray(), raw)
    }

    private fun unwrapWire(data: ByteArray): ByteArray? {
        fun readString(offset: Int): Pair<ByteArray, Int>? {
            if (offset + 4 > data.size) return null
            val len = ((data[offset].toInt() and 0xFF) shl 24) or
                ((data[offset + 1].toInt() and 0xFF) shl 16) or
                ((data[offset + 2].toInt() and 0xFF) shl 8) or
                (data[offset + 3].toInt() and 0xFF)
            if (len < 0 || offset + 4 + len > data.size) return null
            return data.copyOfRange(
                offset + 4, offset + 4 + len,
            ) to offset + 4 + len
        }
        val (_, next) = readString(0) ?: return null
        val (sig, _) = readString(next) ?: return null
        return sig.takeIf { it.size == 64 }
    }
}

/** JSch KeyPairGenEdDSA backed by [Ed25519]; lets JSch load
 *  OpenSSH ed25519 identities (keypairgen_fromprivate). */
class NitrogenKeyPairGenEd25519 : KeyPairGenEdDSA {
    private var seed: ByteArray = ByteArray(32)
    private var public: ByteArray = ByteArray(32)

    override fun init(algo: String, size: Int) {
        SecureRandom().nextBytes(seed)
        public = Ed25519.publicKey(seed)
    }

    override fun init(algo: String, prv: ByteArray) {
        seed = if (prv.size == 64) {
            prv.copyOfRange(0, 32)
        } else {
            prv.copyOf()
        }
        public = Ed25519.publicKey(seed)
    }

    override fun getPub(): ByteArray = public.copyOf()
    override fun getPrv(): ByteArray = seed.copyOf()
}

/**
 * Pure-Kotlin X25519 (RFC 7748) for JSch on Android.
 *
 * mwiede JSch's jce.XDH is a stub that throws
 * UnsupportedOperationException("XDH requires Java11+")
 * outside a multi-release jar — Android dex ignores
 * META-INF/versions, so curve25519-sha256 (the first kex
 * we proposed) could never actually run on-device.
 * Registered as JSch config "xdh" in place of it.
 * Montgomery ladder over BigInteger; one kex per
 * connection. Pinned by RFC 7748 vectors in SshTest.
 */
object X25519 {
    private val P: BigInteger =
        BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24: BigInteger = BigInteger.valueOf(121665)

    private fun leInt(bytes: ByteArray): BigInteger {
        var value = BigInteger.ZERO
        for (i in bytes.indices.reversed()) {
            value = value.shiftLeft(8)
                .add(BigInteger.valueOf(bytes[i].toLong() and 0xFF))
        }
        return value
    }

    private fun leBytes(v: BigInteger): ByteArray {
        val out = ByteArray(32)
        var value = v.mod(P)
        for (i in 0 until 32) {
            out[i] = value.and(BigInteger.valueOf(0xFF)).toByte()
            value = value.shiftRight(8)
        }
        return out
    }

    /** X25519(scalar, u) per RFC 7748 section 5. */
    fun compute(scalar: ByteArray, u: ByteArray): ByteArray {
        require(scalar.size == 32 && u.size == 32) {
            "X25519 inputs must be 32 bytes"
        }
        val k = scalar.copyOf()
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = (k[31].toInt() and 127).toByte()
        k[31] = (k[31].toInt() or 64).toByte()
        val n = leInt(k)
        val maskedU = u.copyOf()
        maskedU[31] = (maskedU[31].toInt() and 127).toByte()
        val x1 = leInt(maskedU).mod(P)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0
        for (t in 254 downTo 0) {
            val bit = if (n.testBit(t)) 1 else 0
            swap = swap xor bit
            if (swap == 1) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = bit
            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)
            x3 = da.add(cb).mod(P).let { it.multiply(it).mod(P) }
            z3 = x1.multiply(
                da.subtract(cb).mod(P).let {
                    it.multiply(it).mod(P)
                },
            ).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(
                aa.add(A24.multiply(e)).mod(P),
            ).mod(P)
        }
        if (swap == 1) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }
        return leBytes(x2.multiply(z2.modInverse(P)).mod(P))
    }

    /** Public key for a 32-byte private scalar. */
    fun publicKey(private: ByteArray): ByteArray {
        val base = ByteArray(32)
        base[0] = 9
        return compute(private, base)
    }
}

/** JSch XDH backed by [X25519]; registered for "xdh". */
class NitrogenXdh : com.jcraft.jsch.XDH {
    private var private: ByteArray = ByteArray(32)
    private var public: ByteArray = ByteArray(32)

    override fun init(name: String, keyLen: Int) {
        SecureRandom().nextBytes(private)
        public = X25519.publicKey(private)
    }

    override fun getQ(): ByteArray = public.copyOf()

    override fun getSecret(peer: ByteArray): ByteArray =
        X25519.compute(private, peer)

    override fun validate(peer: ByteArray): Boolean {
        if (peer.size != 32) return false
        // Reject all-zero / small-order results: the shared
        // secret must not be the identity encoding.
        val secret = X25519.compute(private, peer)
        return secret.any { it != 0.toByte() }
    }
}
