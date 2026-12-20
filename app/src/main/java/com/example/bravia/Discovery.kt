package com.example.bravia

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

data class Found(val host: String, val name: String)

/** 同一ネットワーク上のBRAVIAを SSDP と サブネットスキャン(/24)の両方で探す。 */
object Discovery {

    suspend fun discover(ctx: Context): List<Found> = withContext(Dispatchers.IO) {
        val results = ConcurrentHashMap<String, String>()
        coroutineScope {
            launch { runCatching { ssdp(ctx, results) } }
            launch { runCatching { subnetScan(ctx, results) } }
        }
        results.map { Found(it.key, it.value) }.sortedBy { it.host }
    }

    private fun ssdp(ctx: Context, results: ConcurrentHashMap<String, String>) {
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("bravia-ssdp").apply { setReferenceCounted(false); acquire() }
        val hosts = mutableSetOf<String>()
        try {
            DatagramSocket().use { sock ->
                sock.soTimeout = 500
                val msg = ("M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\n" +
                    "ST: urn:schemas-sony-com:service:IRCC:1\r\n\r\n").toByteArray()
                val addr = InetAddress.getByName("239.255.255.250")
                repeat(2) { sock.send(DatagramPacket(msg, msg.size, addr, 1900)) }
                val end = System.currentTimeMillis() + 3000
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        sock.receive(p)
                        p.address.hostAddress?.let { hosts.add(it) }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        } finally {
            lock.release()
        }
        hosts.forEach { h -> results.putIfAbsent(h, BraviaClient.infoBlocking(h, 1000) ?: "BRAVIA") }
    }

    private suspend fun subnetScan(ctx: Context, results: ConcurrentHashMap<String, String>) = coroutineScope {
        val base = subnetBase(ctx) ?: return@coroutineScope
        val sem = Semaphore(48)
        (1..254).map { i ->
            async {
                sem.withPermit {
                    val h = "$base.$i"
                    BraviaClient.infoBlocking(h, 400)?.let { results[h] = it }
                }
            }
        }.awaitAll()
        Unit
    }

    private fun subnetBase(ctx: Context): String? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val lp = cm.getLinkProperties(cm.activeNetwork ?: return null) ?: return null
        val a = lp.linkAddresses.map { it.address }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress } ?: return null
        return a.hostAddress?.substringBeforeLast('.')
    }
}
