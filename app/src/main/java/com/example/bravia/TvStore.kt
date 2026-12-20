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

    /** PIN登録時にTVへ伝えるクライアントID(端末ごとに固定)。 */
    fun clientId(): String =
        p.getString("cid", null) ?: UUID.randomUUID().toString().also { p.edit().putString("cid", it).apply() }
}
