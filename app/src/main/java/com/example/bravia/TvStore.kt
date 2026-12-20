package com.example.bravia

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Tv(
    val id: String,
    val name: String,
    val host: String,
    val psk: String?,
    val cookie: String?
)

/** 登録済みTVの保存。 */
class TvStore(ctx: Context) {
    private val p = ctx.getSharedPreferences("bravia_tvs", Context.MODE_PRIVATE)

    fun load(): List<Tv> = runCatching {
        val arr = JSONArray(p.getString("tvs", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Tv(
                o.getString("id"), o.getString("name"), o.getString("host"),
                o.optString("psk").ifBlank { null }, o.optString("cookie").ifBlank { null }
            )
        }
    }.getOrDefault(emptyList())

    fun save(list: List<Tv>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id); put("name", it.name); put("host", it.host)
                put("psk", it.psk ?: ""); put("cookie", it.cookie ?: "")
            })
        }
        p.edit().putString("tvs", arr.toString()).apply()
    }

    fun selectedId(): String? = p.getString("selected", null)
    fun select(id: String?) { p.edit().putString("selected", id).apply() }

    /** OKボタン長押しに割り当てたキー(未設定ならオプション)。 */
    fun okLongCode(): String = p.getString("ok_long_code", null) ?: BraviaClient.Code.OPTIONS
    fun okLongName(): String = p.getString("ok_long_name", null) ?: "Options"
    fun setOkLong(name: String, code: String) {
        p.edit().putString("ok_long_code", code).putString("ok_long_name", name).apply()
    }
    fun resetOkLong() {
        p.edit().remove("ok_long_code").remove("ok_long_name").apply()
    }

    /** Google TV リモコン連携(長押し用)のペアリング済みホスト。 */
    fun isAtvPaired(host: String): Boolean = p.getStringSet("atv_paired", emptySet())?.contains(host) == true
    fun setAtvPaired(host: String, paired: Boolean) {
        val set = (p.getStringSet("atv_paired", emptySet()) ?: emptySet()).toMutableSet()
        if (paired) set.add(host) else set.remove(host)
        p.edit().putStringSet("atv_paired", set).apply()
    }

    /** PIN登録時にTVへ伝えるクライアントID(端末ごとに固定)。 */
    fun clientId(): String =
        p.getString("cid", null) ?: UUID.randomUUID().toString().also { p.edit().putString("cid", it).apply() }
}
