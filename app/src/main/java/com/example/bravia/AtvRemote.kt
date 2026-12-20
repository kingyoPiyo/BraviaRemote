package com.example.bravia

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Google TV / Android TV リモコンプロトコル v2 (ポート6467でペアリング、6466で操作)。
 * 本物のキー長押し(START_LONG/END_LONG)を送るために使う。
 */

/** 最小限の Protobuf エンコード/デコード。 */
object Pb {
    class Field(val num: Int, val varint: Long?, val bytes: ByteArray?)

    fun varint(value: Long): ByteArray {
        var v = value
        val out = ByteArrayOutputStream()
        while (true) {
            val b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.write(b)
                break
            } else {
                out.write(b or 0x80)
            }
        }
        return out.toByteArray()
    }

    fun vi(field: Int, v: Number): ByteArray = varint((field shl 3).toLong()) + varint(v.toLong())
    fun bytes(field: Int, b: ByteArray): ByteArray =
        varint(((field shl 3) or 2).toLong()) + varint(b.size.toLong()) + b
    fun str(field: Int, s: String): ByteArray = bytes(field, s.toByteArray(Charsets.UTF_8))
    fun frame(msg: ByteArray): ByteArray = varint(msg.size.toLong()) + msg

    fun parse(data: ByteArray): List<Field> {
        val res = mutableListOf<Field>()
        var i = 0
        fun readVarint(): Long {
            var shift = 0
            var r = 0L
            while (true) {
                val b = data[i++].toInt() and 0xFF
                r = r or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            return r
        }
        while (i < data.size) {
            val tag = readVarint().toInt()
            val num = tag ushr 3
            when (tag and 7) {
                0 -> res.add(Field(num, readVarint(), null))
                2 -> {
                    val len = readVarint().toInt()
                    res.add(Field(num, null, data.copyOfRange(i, i + len)))
                    i += len
                }
                1 -> i += 8
                5 -> i += 4
                else -> return res
            }
        }
        return res
    }

    fun readFrame(inp: InputStream): ByteArray? {
        var len = 0
        var shift = 0
        while (true) {
            val b = inp.read()
            if (b < 0) return null
            len = len or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = inp.read(buf, off, len - off)
            if (n < 0) return null
            off += n
        }
        return buf
    }
}

@SuppressLint("TrustAllX509TrustManager", "CustomX509TrustManager")
object AtvTls {
    private lateinit var appContext: Context
    private var cached: Pair<PrivateKey, X509Certificate>? = null

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
    }

    // ---- 最小限のDERエンコード(自己署名証明書の生成用) ----
    private fun der(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lenBytes = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte())
        }
        return byteArrayOf(tag.toByte()) + lenBytes + content
    }

    private fun seq(vararg parts: ByteArray): ByteArray =
        der(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })

    private fun createSelfSigned(kp: KeyPair): X509Certificate {
        val sha256Rsa = seq(
            der(0x06, byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)),
            der(0x05, ByteArray(0))
        )
        val name = seq(
            der(0x31, seq(der(0x06, byteArrayOf(0x55, 0x04, 0x03)), der(0x0C, "BraviaRemote".toByteArray())))
        )
        val validity = seq(
            der(0x17, "200101000000Z".toByteArray()),
            der(0x18, "20991231235959Z".toByteArray())
        )
        val tbs = seq(
            der(0xA0, der(0x02, byteArrayOf(0x02))), // version v3
            der(0x02, byteArrayOf(0x01)),            // serial
            sha256Rsa, name, validity, name,
            kp.public.encoded
        )
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(kp.private)
            update(tbs)
            sign()
        }
        val cert = seq(tbs, sha256Rsa, der(0x03, byteArrayOf(0x00) + sig))
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(cert)) as X509Certificate
    }

    /** 端末固有のクライアント鍵と自己署名証明書(初回のみ生成して保存)。 */
    @Synchronized
    private fun credentials(): Pair<PrivateKey, X509Certificate> {
        cached?.let { return it }
        val prefs = appContext.getSharedPreferences("bravia_atv", Context.MODE_PRIVATE)
        val k = prefs.getString("key", null)
        val c = prefs.getString("cert", null)
        if (k != null && c != null) {
            try {
                val priv = KeyFactory.getInstance("RSA")
                    .generatePrivate(PKCS8EncodedKeySpec(Base64.decode(k, Base64.NO_WRAP)))
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(Base64.decode(c, Base64.NO_WRAP))) as X509Certificate
                return (priv to cert).also { cached = it }
            } catch (_: Exception) {
                // 壊れていたら作り直す
            }
        }
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = createSelfSigned(kp)
        prefs.edit()
            .putString("key", Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP))
            .putString("cert", Base64.encodeToString(cert.encoded, Base64.NO_WRAP))
            .apply()
        return (kp.private to cert).also { cached = it }
    }

    fun clientCert(): X509Certificate = credentials().second

    fun connect(host: String, port: Int, soTimeoutMs: Int): SSLSocket {
        val (priv, cert) = credentials()
        val pw = "bravia".toCharArray()
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry("client", priv, pw, arrayOf<Certificate>(cert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, pw)

        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        val ctx = SSLContext.getInstance("TLSv1.2")
        ctx.init(kmf.keyManagers, arrayOf<TrustManager>(trustAll), null)
        val sock = ctx.socketFactory.createSocket() as SSLSocket
        sock.connect(InetSocketAddress(host, port), 5000)
        sock.soTimeout = soTimeoutMs
        sock.startHandshake()
        return sock
    }

    private fun bigBytes(n: BigInteger): ByteArray {
        var h = n.toString(16)
        if (h.length % 2 == 1) h = "0$h"
        return ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun modulusAndExponent(cert: X509Certificate): Pair<ByteArray, ByteArray> {
        val k = cert.publicKey as RSAPublicKey
        return bigBytes(k.modulus) to bigBytes(k.publicExponent)
    }
}

/** ペアリング(TVに表示される6桁コードを入力して証明書を登録する)。 */
class AtvPairing(private val host: String) {
    private var socket: SSLSocket? = null
    private var serverCert: X509Certificate? = null

    private fun msg(inner: ByteArray): ByteArray = Pb.vi(1, 2) + Pb.vi(2, 200) + inner
    private val encoding: ByteArray get() = Pb.vi(1, 3) + Pb.vi(2, 6) // 16進数・6桁

    private fun exchange(s: SSLSocket, m: ByteArray, expectField: Int): List<Pb.Field> {
        s.outputStream.write(Pb.frame(m))
        s.outputStream.flush()
        val raw = Pb.readFrame(s.inputStream) ?: throw IOException("テレビから切断されました")
        val f = Pb.parse(raw)
        val status = f.firstOrNull { it.num == 2 }?.varint
        if (status != 200L) throw IOException("テレビがエラーを返しました(status=$status)")
        if (f.none { it.num == expectField }) throw IOException("想定外の応答です")
        return f
    }

    /** 接続してペアリングを開始する。成功するとTV画面にコードが表示される。 */
    suspend fun start(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            close()
            val s = AtvTls.connect(host, 6467, 15000)
            socket = s
            serverCert = s.session.peerCertificates[0] as X509Certificate
            exchange(
                s, msg(Pb.bytes(10, Pb.str(1, "androidtvremote2") + Pb.str(2, "BraviaRemote"))), 11
            )
            exchange(s, msg(Pb.bytes(20, Pb.bytes(1, encoding) + Pb.vi(3, 1))), 20)
            exchange(s, msg(Pb.bytes(30, Pb.bytes(1, encoding) + Pb.vi(2, 1))), 31)
            Unit
        }
    }

    /** TVに表示されたコードで確定する。 */
    suspend fun finish(code: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val s = socket ?: throw IOException("接続されていません")
            val sc = serverCert ?: throw IOException("接続されていません")
            val c = code.trim().uppercase()
            if (c.length != 6 || !c.all { it.isDigit() || it in 'A'..'F' }) throw IOException("コードは6桁の英数字(0-9,A-F)です")

            val (cm, ce) = AtvTls.modulusAndExponent(AtvTls.clientCert())
            val (sm, se) = AtvTls.modulusAndExponent(sc)
            val nonce = ByteArray(2) { c.substring(2 + it * 2, 4 + it * 2).toInt(16).toByte() }
            val md = MessageDigest.getInstance("SHA-256")
            md.update(cm); md.update(ce); md.update(sm); md.update(se); md.update(nonce)
            val digest = md.digest()
            if ((digest[0].toInt() and 0xFF) != c.substring(0, 2).toInt(16)) throw IOException("コードが違います")

            exchange(s, msg(Pb.bytes(40, Pb.bytes(1, digest))), 41)
            close()
        }
    }

    fun close() {
        runCatching { socket?.close() }
        socket = null
    }
}

/** 操作用の常駐接続。TVからのpingに応答しつつ、キー(長押し)を送る。 */
class AtvSession private constructor(private val socket: SSLSocket) {
    @Volatile
    var closed = false
        private set

    @Volatile
    private var ready = false
    private val latch = CountDownLatch(1)
    private val out = socket.outputStream

    private val deviceInfo: ByteArray =
        Pb.str(1, "BraviaRemote") + Pb.str(2, "BraviaRemote") + Pb.vi(3, 1) + Pb.str(4, "1") +
            Pb.str(5, "com.example.bravia") + Pb.str(6, "1.0.0")

    private fun send(m: ByteArray) {
        synchronized(out) {
            out.write(Pb.frame(m))
            out.flush()
        }
    }

    private fun readerLoop() {
        try {
            val inp = socket.inputStream
            while (true) {
                val raw = Pb.readFrame(inp) ?: break
                var stop = false
                for (f in Pb.parse(raw)) {
                    when (f.num) {
                        1 -> send(Pb.bytes(1, Pb.vi(1, 622) + Pb.bytes(2, deviceInfo)))
                        2 -> {
                            send(Pb.bytes(2, Pb.vi(1, 622)))
                            ready = true
                            latch.countDown()
                        }
                        8 -> {
                            val v = f.bytes?.let { b -> Pb.parse(b).firstOrNull { it.num == 1 }?.varint } ?: 0L
                            send(Pb.bytes(9, Pb.vi(1, v)))
                        }
                        3 -> stop = true
                    }
                }
                if (stop) break
            }
        } catch (_: Exception) {
        } finally {
            closed = true
            latch.countDown()
            runCatching { socket.close() }
        }
    }

    fun awaitReady(ms: Long): Boolean {
        latch.await(ms, TimeUnit.MILLISECONDS)
        return ready && !closed
    }

    /** direction: 1=START_LONG, 2=END_LONG, 3=SHORT */
    fun key(keyCode: Int, direction: Int) {
        send(Pb.bytes(10, Pb.vi(1, keyCode) + Pb.vi(2, direction)))
    }

    fun close() {
        closed = true
        runCatching { socket.close() }
    }

    companion object {
        fun connect(host: String): AtvSession {
            val s = AtvSession(AtvTls.connect(host, 6466, 0))
            Thread { s.readerLoop() }.apply { isDaemon = true; start() }
            return s
        }
    }
}

object AtvRemote {
    const val KEY_DPAD_CENTER = 23
    private const val START_LONG = 1
    private const val END_LONG = 2

    private val sessions = ConcurrentHashMap<String, AtvSession>()

    private fun obtain(host: String): AtvSession {
        sessions[host]?.let { if (!it.closed) return it }
        val s = AtvSession.connect(host)
        sessions[host] = s
        return s
    }

    /** 先に接続しておいて、長押し時の遅延を減らす。 */
    suspend fun prepare(host: String) {
        withContext(Dispatchers.IO) { runCatching { obtain(host).awaitReady(5000) } }
    }

    /** キーを実際に押し続ける(長押し)。 */
    suspend fun longPress(host: String, keyCode: Int, holdMs: Long = 600): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                var lastError: Throwable? = null
                for (attempt in 0..1) {
                    try {
                        val s = obtain(host)
                        if (!s.awaitReady(5000)) {
                            sessions.remove(host)?.close()
                            throw IOException("テレビに接続できません(ペアリングを確認してください)")
                        }
                        s.key(keyCode, START_LONG)
                        delay(holdMs)
                        s.key(keyCode, END_LONG)
                        return@runCatching
                    } catch (e: IOException) {
                        sessions.remove(host)?.close()
                        lastError = e
                    }
                }
                throw lastError ?: IOException("送信に失敗しました")
            }
        }
}
