package com.unicosystem.app.feature.clipboard

import com.unicosystem.app.core.Prefs
import org.json.JSONArray
import org.json.JSONObject

/** The last clips that went through UniCosystem (sent or received), newest first. Stays on this device. */
object ClipHistory {
    class Item(val text: String, val source: String, val time: Long)

    private const val KEY = "clip_history"
    private const val MAX = 40
    private const val MAX_CHARS = 4000

    @Synchronized
    fun all(): List<Item> = try {
        val a = JSONArray(Prefs.str(KEY, "[]"))
        (0 until a.length()).map { val o = a.getJSONObject(it); Item(o.getString("t"), o.optString("s"), o.optLong("w")) }
    } catch (_: Throwable) { emptyList() }

    @Synchronized
    fun add(text: String, source: String) {
        if (!Prefs.bool("clip_history_on", true) || text.isBlank()) return
        val t = if (text.length > MAX_CHARS) text.substring(0, MAX_CHARS) else text
        val list = all().filter { it.text != t }.toMutableList()
        list.add(0, Item(t, source, System.currentTimeMillis()))
        val a = JSONArray()
        for (i in list.take(MAX)) a.put(JSONObject().put("t", i.text).put("s", i.source).put("w", i.time))
        Prefs.set(KEY, a.toString())
    }

    @Synchronized
    fun clear() = Prefs.set(KEY, "[]")
}
