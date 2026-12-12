package com.yaku.assist.nlu

import org.json.JSONObject

/** Kod değiştirmeden düzenlenebilen dil ayarları: assets/lexicon.json (varsayılan) ve
 *  telefonda Android/data/com.yaku.assist/files/lexicon.json (varsa onun üstüne yazılır).
 *  Cihaz ve komut adları burada değil, uygulamaların kendi `describe` cevabındadır. */
data class Lexicon(
    /** Komutları ayıran bağlaçlar: "sonra", "ardından", "ve". */
    val connectors: Set<String>,
    /** Anlamı olmayan dolgu kelimeleri: "lütfen", "da", "moda". */
    val fillers: Set<String>,
    /** Fiil eşanlamlıları: uygulama "aç" dediyse "yak" da kabul edilir. */
    val verbSynonyms: Map<String, List<String>>,
    /** Konuşma tanımanın sık yaptığı hatalar: "net flix" → "netflix". Katlanmış biçimde uygulanır. */
    val replacements: Map<String, String>,
    /** Seçenek eşanlamlıları: uygulamada "dim" adlı bir mod varsa "loş", "kısık" da onu seçer.
     *  Seçenek adıyla eşleşir; uygulamada o ad yoksa etkisi olmaz. */
    val valueSynonyms: Map<String, List<String>> = emptyMap(),
) {
    val foldedValueSynonyms: Map<String, List<String>> =
        valueSynonyms.entries.associate { (k, v) -> Tr.fold(k) to v.map { Tr.fold(it) } }

    val foldedConnectors = connectors.map { Tr.fold(it) }.toSet()
    val foldedFillers = fillers.map { Tr.fold(it) }.toSet()
    val foldedSynonyms: Map<String, List<String>> =
        verbSynonyms.entries.associate { (k, v) -> Tr.fold(k) to v.map { Tr.fold(it) } }

    fun applyReplacements(folded: String): String {
        var s = " $folded "
        for ((from, to) in replacements) {
            s = s.replace(" ${Tr.fold(from)} ", " ${Tr.fold(to)} ")
        }
        return s.trim()
    }

    /** override içindeki listeler varsayılana eklenir, eşlemeler üstüne yazılır. */
    fun merge(o: Lexicon) = Lexicon(
        connectors + o.connectors,
        fillers + o.fillers,
        verbSynonyms + o.verbSynonyms,
        replacements + o.replacements,
        valueSynonyms + o.valueSynonyms,
    )

    companion object {
        val EMPTY = Lexicon(emptySet(), emptySet(), emptyMap(), emptyMap())

        fun parse(text: String): Lexicon {
            val o = JSONObject(text)
            fun set(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
            fun lists(key: String) = o.optJSONObject(key)?.let { s ->
                s.keys().asSequence().associateWith { k ->
                    val a = s.getJSONArray(k); (0 until a.length()).map { a.getString(it) }
                }
            } ?: emptyMap()
            val syn = lists("verbSynonyms")
            val rep = o.optJSONObject("replacements")?.let { r ->
                r.keys().asSequence().associateWith { r.getString(it) }
            } ?: emptyMap()
            return Lexicon(set("connectors"), set("fillers"), syn, rep, lists("valueSynonyms"))
        }
    }
}
