package com.example.awgwarp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** История сгенерированных WARP-аккаунтов (JSON в SharedPreferences). */
object ConfigStore {

    private const val PREFS = "awg_warp_prefs"
    private const val KEY = "history"
    private const val MAX_ITEMS = 20

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): MutableList<WarpAccount> {
        val raw = prefs(ctx).getString(KEY, null) ?: return mutableListOf()
        val list = mutableListOf<WarpAccount>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    WarpAccount(
                        privateKeyB64 = o.getString("priv"),
                        publicKeyB64 = o.getString("pub"),
                        addressV4 = o.getString("v4"),
                        addressV6 = o.getString("v6"),
                        serverPublicKeyB64 = o.getString("server_pub"),
                        endpointHost = o.getString("host"),
                        ports = o.getJSONArray("ports").let { a ->
                            (0 until a.length()).map { a.getInt(it) }
                        },
                        clientId = o.optString("client_id", ""),
                        token = o.optString("token", ""),
                        license = o.optString("license", ""),
                        createdAt = o.getLong("ts")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun add(ctx: Context, acc: WarpAccount) {
        val list = load(ctx)
        list.add(0, acc)
        while (list.size > MAX_ITEMS) list.removeAt(list.size - 1)
        save(ctx, list)
    }

    fun delete(ctx: Context, createdAt: Long) {
        val list = load(ctx).filterNot { it.createdAt == createdAt }
        save(ctx, list)
    }

    private fun save(ctx: Context, list: List<WarpAccount>) {
        val arr = JSONArray()
        for (a in list) {
            arr.put(JSONObject().apply {
                put("priv", a.privateKeyB64)
                put("pub", a.publicKeyB64)
                put("v4", a.addressV4)
                put("v6", a.addressV6)
                put("server_pub", a.serverPublicKeyB64)
                put("host", a.endpointHost)
                put("ports", JSONArray(a.ports))
                put("client_id", a.clientId)
                put("token", a.token)
                put("license", a.license)
                put("ts", a.createdAt)
            })
        }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }
}
