package com.unicosystem.app.feature.shortcuts

import kotlin.math.pow

/**
 * How much each thing is used, fading with time (a use a week ago counts half). Pure Kotlin, saved
 * as a short text ("id=score:time;…"), unit-tested.
 */
class UsageScores(private val halfLifeMs: Long = 7L * 24 * 3600_000) {
    private class E(var score: Double, var at: Long)
    private val map = LinkedHashMap<String, E>()

    private fun now(e: E, t: Long): Double = if (t <= e.at) e.score else e.score * 0.5.pow((t - e.at).toDouble() / halfLifeMs)

    fun bump(id: String, t: Long) {
        if (id.isEmpty() || id.contains('=') || id.contains(';')) return
        val e = map[id]
        if (e == null) map[id] = E(1.0, t) else { e.score = now(e, t) + 1.0; e.at = t }
        // forget the long tail
        if (map.size > 120) {
            val drop = map.entries.sortedBy { now(it.value, t) }.take(map.size - 100).map { it.key }
            for (k in drop) map.remove(k)
        }
    }

    fun score(id: String, t: Long): Double = map[id]?.let { now(it, t) } ?: 0.0

    /** The [n] most used, best first, skipping those [keep] rejects (deleted shortcuts, unpaired devices). */
    fun top(n: Int, t: Long, keep: (String) -> Boolean = { true }): List<String> =
        map.entries.map { it.key to now(it.value, t) }.filter { it.second >= 0.05 && keep(it.first) }
            .sortedByDescending { it.second }.take(n).map { it.first }

    fun clear() = map.clear()

    fun serialize(): String = map.entries.joinToString(";") { "${it.key}=${"%.4f".format(java.util.Locale.US, it.value.score)}:${it.value.at}" }

    companion object {
        fun parse(s: String, halfLifeMs: Long = 7L * 24 * 3600_000): UsageScores {
            val u = UsageScores(halfLifeMs)
            for (part in s.split(';')) {
                val k = part.substringBefore('=', "")
                val v = part.substringAfter('=', "")
                val score = v.substringBefore(':').toDoubleOrNull() ?: continue
                val at = v.substringAfter(':').toLongOrNull() ?: continue
                if (k.isNotEmpty()) u.map[k] = E(score, at)
            }
            return u
        }
    }
}
