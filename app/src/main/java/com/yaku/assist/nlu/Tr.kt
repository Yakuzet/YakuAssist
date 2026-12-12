package com.yaku.assist.nlu

import java.util.Locale

/** Türkçe metin yardımcıları. Eşleştirme hep "katlanmış" (ç→c, ğ→g, ı→i, ö→o, ş→s, ü→u) biçimde yapılır,
 *  böylece konuşma tanımanın harf hataları ve yazım farkları eşleşmeyi bozmaz. */
object Tr {
    val LOCALE: Locale = Locale.forLanguageTag("tr-TR")
    private val SPLIT = Regex("[^a-z0-9:]+")

    fun lower(s: String): String = s.lowercase(LOCALE)

    fun fold(s: String): String {
        val sb = StringBuilder(s.length)
        // Bazı tanıyıcılar "ö"yü "o" + ayrı iki nokta (U+0308) diye yazar: önce birleştir, kalan işaretleri at.
        for (c in lower(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC))) {
            // "İ" küçültülünce kalan birleşik nokta (i + U+0307) gibi işaretler kelimeyi bölmesin.
            if (c in '\u0300'..'\u036F') continue
            sb.append(
                when (c) {
                    'ç' -> 'c'; 'ğ' -> 'g'; 'ı' -> 'i'; 'ö' -> 'o'; 'ş' -> 's'; 'ü' -> 'u'
                    'â' -> 'a'; 'î' -> 'i'; 'û' -> 'u'
                    else -> c
                }
            )
        }
        return sb.toString()
    }

    /** Katlanmış kelimeler. Kesme işareti kelimeyi bölmez: "9'a" → "9a", "youtube'u" → "youtubeu". */
    fun tokens(s: String): List<String> =
        fold(s).replace("'", "").replace("’", "").split(SPLIT).filter { it.isNotEmpty() }

    /** Konuşma tanıma modelinin sözlüğü için: Türkçe harfler korunur. */
    fun rawWords(s: String): List<String> =
        lower(s).replace("'", " ").replace("’", " ").split(Regex("[^a-zçğıöşüâîû]+")).filter { it.isNotEmpty() }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}

/** Kelime eşleştirme. Dönen değer 0 (eşleşmedi) ile 1 (birebir) arasında bir kalite puanı. */
object Match {
    private const val NOUN_SUFFIX_MAX = 5
    private val VERB_SUFFIXES = setOf("", "in", "un", "yin", "yun", "sana", "sene", "ver", "iver", "uver", "yiver", "yuver")
    private val SOFT = mapOf('k' to 'g', 't' to 'd', 'p' to 'b', 'c' to 'c')

    /** Ünsüz yumuşaması: "ışık" → "ışığı" (katlanmış: isik → isig+i). */
    private fun variants(name: String): List<String> {
        val last = name.last()
        val soft = SOFT[last]
        return if (soft != null && soft != last && name.length >= 3) listOf(name, name.dropLast(1) + soft) else listOf(name)
    }

    /** token ve name katlanmış tek kelime. verb=true iken yalnızca emir ekleri kabul edilir ("aç", "açın"). */
    fun word(token: String, name: String, verb: Boolean = false): Double {
        if (name.isEmpty() || token.isEmpty()) return 0.0
        for (v in variants(name)) {
            if (token == v) return 1.0
            if (token.length > v.length && token.startsWith(v)) {
                val rest = token.substring(v.length)
                if (verb) {
                    if (rest in VERB_SUFFIXES) return 0.95
                } else if (v.length >= 3 && rest.length <= NOUN_SUFFIX_MAX && rest.all { it.isLetter() }) {
                    return 0.9
                }
            }
        }
        val n = name.length
        if (n >= 5) {
            val maxD = if (n >= 9) 2 else 1
            if (Tr.levenshtein(token, name) <= maxD) return 0.75
            if (!verb && token.length > n && token.length - n <= NOUN_SUFFIX_MAX &&
                Tr.levenshtein(token.substring(0, n), name) <= maxD
            ) return 0.7
        }
        return 0.0
    }

    /** Çok kelimeli ad: "prime video", "sessize al". Son kelimeye ek gelebilir, öncekiler tam eşleşmeli. */
    fun phraseAt(tokens: List<String>, start: Int, words: List<String>, verb: Boolean): Double {
        if (words.isEmpty() || start + words.size > tokens.size) return 0.0
        var q = 1.0
        for (k in words.indices) {
            val last = k == words.size - 1
            val s = if (last) word(tokens[start + k], words[k], verb) else word(tokens[start + k], words[k], verb = true)
            if (s <= 0.0) return 0.0
            q = minOf(q, s)
        }
        return q
    }

    data class Hit(val quality: Double, val start: Int, val len: Int)

    /** tokens[from, to) içinde, used olmayan yerlerde, adlardan en iyi eşleşeni bulur. */
    fun best(
        tokens: List<String>, from: Int, to: Int, used: BooleanArray,
        names: List<List<String>>, verb: Boolean,
    ): Hit? {
        var best: Hit? = null
        for (words in names) {
            if (words.isEmpty()) continue
            for (i in from..to - words.size) {
                if ((i until i + words.size).any { used[it] }) continue
                val q = phraseAt(tokens.subList(0, to), i, words, verb)
                if (q > 0 && (best == null || q > best.quality || (q == best.quality && words.size > best.len))) {
                    best = Hit(q, i, words.size)
                }
            }
        }
        return best
    }
}
