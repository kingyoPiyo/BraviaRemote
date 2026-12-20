package com.example.bravia

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AppInfo(val title: String, val uri: String)

data class RemoteKey(val name: String, val code: String)

/** Sony BRAVIA IP Control (IRCC / REST) クライアント。認証は PSK または PIN登録で得たクッキー。 */
class BraviaClient(
    private val host: String,
    private val psk: String?,
    private val cookie: String?
) {

    object Code {
        const val POWER = "AAAAAQAAAAEAAAAVAw=="
        const val INPUT = "AAAAAQAAAAEAAAAlAw=="
        const val MUTE = "AAAAAQAAAAEAAAAUAw=="
        const val VOL_UP = "AAAAAQAAAAEAAAASAw=="
        const val VOL_DOWN = "AAAAAQAAAAEAAAATAw=="
        const val CH_UP = "AAAAAQAAAAEAAAAQAw=="
        const val CH_DOWN = "AAAAAQAAAAEAAAARAw=="
        const val UP = "AAAAAQAAAAEAAAB0Aw=="
        const val DOWN = "AAAAAQAAAAEAAAB1Aw=="
        const val LEFT = "AAAAAQAAAAEAAAA0Aw=="
        const val RIGHT = "AAAAAQAAAAEAAAAzAw=="
        const val CONFIRM = "AAAAAQAAAAEAAABlAw=="
        const val HOME = "AAAAAQAAAAEAAABgAw=="
        const val DISPLAY = "AAAAAQAAAAEAAAA6Aw=="
        const val BACK = "AAAAAgAAAJcAAAAjAw=="
        const val OPTIONS = "AAAAAgAAAJcAAAA2Aw=="
        const val EPG = "AAAAAgAAAKQAAABbAw=="
        const val SUBTITLE = "AAAAAgAAAJcAAAAoAw=="
        const val DDATA = "AAAAAgAAAJcAAAAVAw=="
        const val DIGITAL = "AAAAAgAAAJcAAAAyAw=="
        const val BS = "AAAAAgAAAJcAAAAsAw=="
        const val CS = "AAAAAgAAAJcAAAArAw=="
        const val RED = "AAAAAgAAAJcAAAAlAw=="
        const val GREEN = "AAAAAgAAAJcAAAAmAw=="
        const val YELLOW = "AAAAAgAAAJcAAAAnAw=="
        const val BLUE = "AAAAAgAAAJcAAAAkAw=="
        const val PREV = "AAAAAgAAAJcAAAA8Aw=="
        const val NEXT = "AAAAAgAAAJcAAAA9Aw=="
        const val PIC_OFF = "AAAAAQAAAAEAAAA+Aw=="
        const val SYNC_MENU = "AAAAAgAAABoAAABYAw=="
        const val FAVORITES = "AAAAAgAAAHcAAAB2Aw=="
        const val AUDIO = "AAAAAQAAAAEAAAAXAw=="
        const val WIDE = "AAAAAgAAAKQAAAA9Aw=="
        const val SLEEP = "AAAAAQAAAAEAAAAvAw=="
        const val JUMP = "AAAAAQAAAAEAAAA7Aw=="
        const val PLAY = "AAAAAgAAAJcAAAAaAw=="
        const val PAUSE = "AAAAAgAAAJcAAAAZAw=="
        const val STOP = "AAAAAgAAAJcAAAAYAw=="
        const val REWIND = "AAAAAgAAAJcAAAAbAw=="
        const val FORWARD = "AAAAAgAAAJcAAAAcAw=="
        const val HDMI1 = "AAAAAgAAABoAAABaAw=="
        const val HDMI2 = "AAAAAgAAABoAAABbAw=="
        const val HDMI3 = "AAAAAgAAABoAAABcAw=="
        const val HDMI4 = "AAAAAgAAABoAAABdAw=="

        /** 数字キー 0-12 (10 は 0 と同じ。11,12 は Num11/Num12) */
        fun num(n: Int): String {
            val idx = if (n == 0) 9 else n - 1
            return "AAAAAQAAAAEAAAA" + ('A' + idx) + "Aw=="
        }
    }

    companion object {
        class HttpResp(val code: Int, val body: String, val setCookies: List<String>)

        private const val JSON = "application/json"

        fun httpPost(
            host: String, path: String, body: String, headers: Map<String, String>,
            connectMs: Int = 3000, readMs: Int = 5000
        ): HttpResp {
            val conn = URL("http://$host$path").openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = connectMs
                conn.readTimeout = readMs
                conn.doOutput = true
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                val cookies = conn.headerFields.entries
                    .filter { it.key != null && it.key.equals("Set-Cookie", ignoreCase = true) }
                    .flatMap { it.value }
                return HttpResp(code, text, cookies)
            } finally {
                conn.disconnect()
            }
        }

        private fun rpc(method: String, params: String) =
            """{"method":"$method","id":1,"params":$params,"version":"1.0"}"""

        private fun authCookie(r: HttpResp): String? = r.setCookies.firstNotNullOfOrNull { c ->
            c.split(";").map { it.trim() }.firstOrNull { it.startsWith("auth=") }?.removePrefix("auth=")
        }

        /** 認証不要の getInterfaceInformation でBRAVIAか判定し、機種名を返す。違えば null。 */
        fun infoBlocking(host: String, connectMs: Int = 3000): String? = try {
            val r = httpPost(host, "/sony/system", rpc("getInterfaceInformation", "[]"),
                mapOf("Content-Type" to JSON), connectMs, 1500)
            if (r.code != 200) null else {
                val o = JSONObject(r.body).getJSONArray("result").getJSONObject(0)
                val m = o.optString("modelName")
                if (m.isBlank()) "BRAVIA" else "BRAVIA $m"
            }
        } catch (_: Exception) {
            null
        }

        suspend fun info(host: String): String? = withContext(Dispatchers.IO) { infoBlocking(host) }

        private fun registerBody(clientId: String): String {
            val cid = "BraviaRemote:$clientId"
            return rpc(
                "actRegister",
                """[{"clientid":"$cid","nickname":"Bravia Remote"},[{"clientid":"$cid","value":"yes","function":"WOL"}]]"""
            )
        }

        /**
         * PIN登録の開始。TVがPINを表示した場合は null、PIN不要で即登録された場合はクッキーを返す。
         */
        suspend fun requestPin(host: String, clientId: String): Result<String?> = withContext(Dispatchers.IO) {
            runCatching {
                val r = httpPost(host, "/sony/accessControl", registerBody(clientId), mapOf("Content-Type" to JSON))
                when (r.code) {
                    401 -> null
                    in 200..299 -> authCookie(r)
                    else -> error("HTTP ${r.code}")
                }
            }
        }

        /** TVに表示されたPINを送って認証クッキーを得る。 */
        suspend fun confirmPin(host: String, clientId: String, pin: String): Result<String> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val basic = Base64.encodeToString(":$pin".toByteArray(), Base64.NO_WRAP)
                    val r = httpPost(
                        host, "/sony/accessControl", registerBody(clientId),
                        mapOf("Content-Type" to JSON, "Authorization" to "Basic $basic")
                    )
                    if (r.code != 200) error("HTTP ${r.code}")
                    authCookie(r) ?: error("認証クッキーを取得できませんでした")
                }
            }
    }

    private fun authHeaders(): Map<String, String> = buildMap {
        if (!psk.isNullOrBlank()) put("X-Auth-PSK", psk)
        if (!cookie.isNullOrBlank()) put("Cookie", "auth=$cookie")
    }

    private fun checked(r: HttpResp): String {
        if (r.code == 401 || r.code == 403) error("認証エラー: タップしてテレビを再登録してください")
        if (r.code !in 200..299) error("HTTP ${r.code}")
        return r.body
    }

    suspend fun sendIrcc(code: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val xml = """<?xml version="1.0"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:X_SendIRCC xmlns:u="urn:schemas-sony-com:service:IRCC:1"><IRCCCode>$code</IRCCCode></u:X_SendIRCC></s:Body></s:Envelope>"""
            val headers = authHeaders() + mapOf(
                "Content-Type" to "text/xml; charset=UTF-8",
                "SOAPACTION" to "\"urn:schemas-sony-com:service:IRCC:1#X_SendIRCC\""
            )
            checked(httpPost(host, "/sony/ircc", xml, headers))
            Unit
        }
    }

    private fun rest(service: String, method: String, params: String): JSONObject {
        val body = rpc(method, params)
        val o = JSONObject(checked(httpPost(host, "/sony/$service", body, authHeaders() + ("Content-Type" to JSON))))
        if (o.has("error")) error("TVエラー: ${o.getJSONArray("error")}")
        return o
    }

    suspend fun getPowerStatus(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            rest("system", "getPowerStatus", "[]").getJSONArray("result").getJSONObject(0).getString("status")
        }
    }

    /** テレビ本体を再起動する。 */
    suspend fun reboot(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            rest("system", "requestReboot", "[]")
            Unit
        }
    }

    /** TVにインストール済みのアプリ一覧(タイトルとURI)。 */
    suspend fun getApplicationList(): Result<List<AppInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = rest("appControl", "getApplicationList", "[]").getJSONArray("result").getJSONArray(0)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                AppInfo(o.getString("title"), o.getString("uri"))
            }
        }
    }

    /** このテレビが対応しているリモコンボタン(名前とIRCCコード)の一覧。 */
    suspend fun getRemoteKeys(): Result<List<RemoteKey>> = withContext(Dispatchers.IO) {
        runCatching {
            val arr = rest("system", "getRemoteControllerInfo", "[]").getJSONArray("result").getJSONArray(1)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                RemoteKey(o.getString("name"), o.getString("value"))
            }
        }
    }

    suspend fun launchApp(uri: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            rest("appControl", "setActiveApp", "[${JSONObject().put("uri", uri)}]")
            Unit
        }
    }

    /** 電源状態を取得してON/OFFを切り替える。失敗したらIRCCの電源キーにフォールバック。 */
    suspend fun togglePower(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val status = rest("system", "getPowerStatus", "[]")
                .getJSONArray("result").getJSONObject(0).getString("status")
            val turnOn = status != "active"
            rest("system", "setPowerStatus", """[{"status":$turnOn}]""")
            Unit
        }.recoverCatching {
            sendIrcc(Code.POWER).getOrThrow()
        }
    }
}
