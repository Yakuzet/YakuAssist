package com.yaku.assist.nlu

import org.json.JSONArray
import org.json.JSONObject

/**
 * Kullanıcının kendi komutları: "ışık tam açık" denince "beyaz modu aç" söylenmiş gibi davranılır.
 * Eşleşme gevşektir: tetik cümlesinin her kelimesi sırayla, ekli ya da biraz farklı haliyle geçmeli
 * ("ışığı tam açsana" → "ışık tam açık").
 */
data class Shortcut(val from: String, val to: String)

object Shortcuts {
    fun parse(json: String?): List<Shortcut> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val from = o.optString("from").trim(); val to = o.optString("to").trim()
            if (from.isEmpty() || to.isEmpty()) null else Shortcut(from, to)
        }
    }.getOrDefault(emptyList())

    fun toJson(list: List<Shortcut>): String =
        JSONArray(list.map { JSONObject().put("from", it.from).put("to", it.to) }).toString()

    /** Söylenen cümlede bir kısayol geçiyorsa o kısmı kısayolun karşılığıyla değiştirir; yoksa null. */
    fun apply(text: String, list: List<Shortcut>): String? {
        val words = text.trim().split(Regex("\\s+")).filter { Tr.tokens(it).isNotEmpty() }
        if (words.isEmpty()) return null
        val keys = words.map { Tr.tokens(it).joinToString("") }
        // En uzun tetik önce: "ışık tam açık", "ışık açık"tan önce denensin.
        for (s in list.sortedByDescending { Tr.tokens(it.from).size }) {
            val trig = Tr.tokens(s.from)
            if (trig.isEmpty()) continue
            val span = find(keys, trig) ?: continue
            return (words.subList(0, span.first) + s.to + words.subList(span.last + 1, words.size)).joinToString(" ")
        }
        return null
    }

    /** Tetik kelimelerinin sırayla (arada en çok bir başka kelimeyle) geçtiği aralık. */
    private fun find(keys: List<String>, trig: List<String>): IntRange? {
        for (start in keys.indices) {
            if (!like(keys[start], trig[0], strict = true)) continue
            var i = start; var ok = true
            for (t in trig.drop(1)) {
                var j = i + 1; var gap = 0
                while (j < keys.size && !like(keys[j], t) && gap < 1) { j++; gap++ }
                if (j >= keys.size || !like(keys[j], t)) { ok = false; break }
                i = j
            }
            if (ok) return start..i
        }
        return null
    }

    /** İki kelime aynı kökten mi: ekli hali ("ışığı" ~ "ışık"), küçük yazım farkı ya da ortak kök ("açsana" ~ "açık"). */
    fun like(a: String, b: String, strict: Boolean = false): Boolean {
        if (a == b) return true
        if (Match.word(a, b) >= 0.7 || Match.word(b, a) >= 0.7) return true
        val p = a.commonPrefixWith(b).length
        val short = minOf(a.length, b.length)
        if (strict) return p >= 3 && p >= short - 1
        return if (short <= 4) p >= 2 && p >= short - 2 else p >= 3 && p >= short - 3
    }
}
