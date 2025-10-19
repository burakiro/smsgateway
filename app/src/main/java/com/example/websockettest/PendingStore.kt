package com.example.websockettest

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

object PendingStore {
    private const val PREF = "pending_store"
    private const val KEY = "map"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** number(normalized) -> objectId */
    fun put(ctx: Context, number: String, objectId: String) {
        val n = PhoneUtil.normalize(number)
        val map = getAll(ctx)
        map.put(n, objectId)
        prefs(ctx).edit().putString(KEY, map.toString()).apply()
    }

    fun take(ctx: Context, number: String): String? {
        val n = PhoneUtil.normalize(number)
        val map = getAll(ctx)
        val objId = map.optString(n, null)
        if (objId != null) {
            map.remove(n)
            prefs(ctx).edit().putString(KEY, map.toString()).apply()
        }
        return objId
    }

    fun peek(ctx: Context, number: String): String? {
        val n = PhoneUtil.normalize(number)
        val map = getAll(ctx)
        return map.optString(n, null)
    }

    /** Kaydı sil (peek sonrası manuel temizlik için) */
    fun remove(ctx: Context, number: String) {
        val n = PhoneUtil.normalize(number)
        val map = getAll(ctx)
        map.remove(n)
        prefs(ctx).edit().putString(KEY, map.toString()).apply()
    }

    private fun getAll(ctx: Context): JSONObject {
        val raw = prefs(ctx).getString(KEY, "{}") ?: "{}"
        return try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    }
}
