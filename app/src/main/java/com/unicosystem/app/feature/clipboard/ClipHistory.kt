package com.unicosystem.app.feature.clipboard

import com.unicosystem.app.core.Prefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last clips copied on this device or that went through UniCosystem, newest first. Each device
 * keeps its own list; the Clipboard page asks every linked device for theirs and shows them all
 * together (see [ClipboardPage][com.unicosystem.app.ui.pages.ClipboardPage]).
 */
object ClipHistory {
    /** [device]: where it was copied. [source]: "Copied here", "Sent", "From Galaxy Tab"... */
    class Item(val text: String, val source: String, val time: Long, val device: String = "") {
        fun toJson(): JSONObject = JSONObject().put("t", text).put("s", source).put("w", time).put("d", device)
        companion object {
            fun of(o: JSONObject) = Item(o.optString("t"), o.optString("s"), o.optLong("w"), o.optString("d"))
        }
    }

    private const val KEY = "clip_history"
    const val MAX = 40
    private const val MAX_CHARS = 4000

    @Synchronized
    fun all(): List<Item> = try {
        val a = JSONArray(Prefs.str(KEY, "[]"))
        (0 until a.length()).map { Item.of(a.getJSONObject(it)) }.filter { it.text.isNotEmpty() }
    } catch (_: Throwable) { emptyList() }

    @Synchronized
    fun add(text: String, source: String, device: String = Prefs.deviceName) {
        if (!Prefs.bool("clip_history_on", true) || text.isBlank()) return
        val t = if (text.length > MAX_CHARS) text.substring(0, MAX_CHARS) else text
        val list = all().filter { it.text != t }.toMutableList()
        list.add(0, Item(t, source, System.currentTimeMillis(), device))
        save(list)
    }

    @Synchronized
    fun remove(text: String, time: Long) = save(all().filterNot { it.text == text && it.time == time })

    private fun save(list: List<Item>) {
        val a = JSONArray()
        for (i in list.take(MAX)) a.put(i.toJson())
        Prefs.set(KEY, a.toString())
    }

    fun toJson(): JSONArray = JSONArray().also { a -> all().forEach { a.put(it.toJson()) } }

    @Synchronized
    fun clear() = Prefs.set(KEY, "[]")
}
