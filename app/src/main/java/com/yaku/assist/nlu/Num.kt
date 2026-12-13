package com.yaku.assist.nlu

/** Türkçe sayı, saat ve gün okuma. Konuşma tanıma sayıları kelimeyle yazar ("dokuza"), bazen rakamla ("9a"). */
object Num {
    val UNITS = linkedMapOf(
        "sifir" to 0, "bir" to 1, "iki" to 2, "uc" to 3, "dort" to 4, "bes" to 5,
        "alti" to 6, "yedi" to 7, "sekiz" to 8, "dokuz" to 9,
    )
    val TENS = linkedMapOf(
        "on" to 10, "yirmi" to 20, "otuz" to 30, "kirk" to 40, "elli" to 50,
        "altmis" to 60, "yetmis" to 70, "seksen" to 80, "doksan" to 90,
    )
    private const val HUNDRED = "yuz"
    private val SUFFIXES = setOf(
        "", "a", "e", "ya", "ye", "da", "de", "ta", "te", "dan", "den", "tan", "ten",
        "i", "u", "yi", "yu", "inci", "nci", "uncu", "ncu", "inde", "unda",
    )
    private val DIGITS = Regex("^(\\d{1,4})([a-z]{0,5})$")
    private val CLOCK = Regex("^(\\d{1,2}):(\\d{2})$")

    data class N(val value: Int, val start: Int, val len: Int)

    private fun soft(w: String): String = when (w.last()) {
        't' -> w.dropLast(1) + "d"; 'k' -> w.dropLast(1) + "g"; 'c' -> w; else -> w
    }

    /** Tek kelimelik sayı: değer ve ek almış mı. */
    private fun single(tok: String): Pair<Int, Boolean>? {
        if (tok == "yuzde") return null  // "yüzde elli": yüzde sayı değil, oran işareti
        DIGITS.matchEntire(tok)?.let { m ->
            val suf = m.groupValues[2]
            if (suf in SUFFIXES) return m.groupValues[1].toInt() to suf.isNotEmpty()
        }
        val table = UNITS + TENS + mapOf(HUNDRED to 100)
        for ((w, v) in table) {
            if (tok == w) return v to false
            for (stem in setOf(w, soft(w))) {
                if (tok.length > stem.length && tok.startsWith(stem)) {
                    val rest = tok.substring(stem.length)
                    if (rest in SUFFIXES) {
                        // "on" + "u" ("onu" = onu) ve "bir" + "i" ("biri") sayı değil, zamir.
                        if ((w == "on" || w == "bir") && rest in setOf("u", "i", "yu", "yi")) continue
                        return v to true
                    }
                }
            }
        }
        return null
    }

    fun at(tokens: List<String>, i: Int): N? {
        if (i !in tokens.indices) return null
        val (v, suffixed) = single(tokens[i]) ?: return null
        if (!suffixed && i + 1 < tokens.size) {
            val next = single(tokens[i + 1])
            if (next != null) {
                val (nv, nsuf) = next
                if (v == 100 && nv < 100) {
                    // "yüz yirmi beş"
                    val more = if (!nsuf && nv in TENS.values) at(tokens, i + 1) else null
                    return if (more != null) N(100 + more.value, i, 1 + more.len) else N(100 + nv, i, 2)
                }
                if (v in TENS.values && nv in 1..9) return N(v + nv, i, 2)
                if (v in 2..9 && nv == 100) {
                    val rest = if (!nsuf) at(tokens, i + 2) else null
                    return if (rest != null && rest.value < 100) N(v * 100 + rest.value, i, 2 + rest.len) else N(v * 100, i, 2)
                }
            }
        }
        return N(v, i, 1)
    }

    /** Kullanılmamış ilk sayı. */
    fun first(tokens: List<String>, from: Int, to: Int, used: BooleanArray): N? {
        var i = from
        while (i < to) {
            if (!used[i]) {
                val n = at(tokens.subList(0, to), i)
                if (n != null && (i until i + n.len).none { used[it] }) return n
            }
            i++
        }
        return null
    }

    data class Clock(val hour: Int, val minute: Int, val start: Int, val end: Int)

    private fun isMinute(t: String) = t.startsWith("dakika") || t == "dk"
    private fun isHour(t: String) = t.startsWith("saat")
    private fun isSecond(t: String) = t.startsWith("saniye") || t == "sn"
    private fun isRelativeMark(t: String) = t.startsWith("sonra") || t.startsWith("icinde") || t.startsWith("icerisinde")
    private fun isDuration(t: String) = Regex("(lik|luk)$").containsMatchIn(t)

    fun relative(tokens: List<String>, from: Int, to: Int, used: BooleanArray): Pair<Int, IntRange>? {
        var i = from
        while (i < to) {
            if (used[i]) { i++; continue }
            var total = 0
            var j = i
            var found = false
            while (j < to && !used[j]) {
                val half = tokens[j].startsWith("yarim")
                val n = if (half) null else at(tokens.subList(0, to), j)
                if (!half && n == null) break
                var k = if (half) j + 1 else j + n!!.len
                var halfMore = false
                if (k < to && tokens[k].startsWith("bucuk")) { halfMore = true; k++ }
                if (k >= to) break
                val unit = tokens[k]
                val seconds = when {
                    isSecond(unit) -> if (half) 30 else n!!.value
                    isMinute(unit) -> if (half) 30 else n!!.value * 60 + if (halfMore) 30 else 0
                    isHour(unit) -> if (half) 1800 else n!!.value * 3600 + if (halfMore) 1800 else 0
                    else -> break
                }
                total += seconds
                found = true
                j = k + 1
                if (isDuration(unit)) return total.takeIf { it > 0 }?.let { (it + 59) / 60 to (i until j) }
            }
            if (found && j < to && isRelativeMark(tokens[j]) && total > 0) return (total + 59) / 60 to (i..j)
            i++
        }
        return null
    }

    fun time(tokens: List<String>, from: Int, to: Int, used: BooleanArray, now: java.time.LocalTime = java.time.LocalTime.now()): Clock? {
        relative(tokens, from, to, used)?.let { (minutes, span) ->
            val t = now.withSecond(0).withNano(0).plusMinutes(minutes.toLong())
            return Clock(t.hour, t.minute, span.first, span.last + 1)
        }
        for (i in from until to) {
            if (used[i]) continue
            CLOCK.matchEntire(tokens[i])?.let { m ->
                val h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
                if (h in 0..23 && mm in 0..59) return Clock(h, mm, i, i + 1)
            }
        }
        var i = from
        while (i < to) {
            if (used[i]) { i++; continue }
            val h = at(tokens.subList(0, to), i)
            if (h != null && h.value in 0..24) {
                var end = i + h.len
                var minute = 0
                if (end < to && tokens[end].startsWith("bucuk")) {
                    minute = 30; end++
                } else if (end < to && !used[end]) {
                    val m = at(tokens.subList(0, to), end)
                    if (m != null && m.value in 1..59 && (h.len == 1 || m.value >= 10)) {
                        minute = m.value; end += m.len
                    }
                }
                var hour = h.value % 24
                val before = (from until i).map { tokens[it] }
                val pm = before.any { it.startsWith("aksam") || it.startsWith("ogleden") }
                val night = before.any { it.startsWith("gece") }
                if (pm && hour in 1..11) hour += 12
                if (night && hour in 8..11) hour += 12
                if (night && hour == 12) hour = 0
                val hasSaat = before.any { it.startsWith("saat") }
                // Çıplak "beş" bir saat değil; saat sayılması için "saat", "buçuk", dakika ya da -de eki gerekir.
                val tok = tokens[i + h.len - 1]
                val locative = Regex("(da|de|ta|te)$").containsMatchIn(tok)
                if (hasSaat || minute > 0 || locative || pm || night) return Clock(hour, minute, i, end)
            }
            i++
        }
        return null
    }

    private val DAY_NAMES = listOf(
        "pazartesi" to 0, "sali" to 1, "carsamba" to 2, "persembe" to 3,
        "cumartesi" to 5, "cuma" to 4, "pazar" to 6,
    )

    /** 0 = Pazartesi … 6 = Pazar. Gün yoksa null (tek seferlik). */
    fun days(tokens: List<String>, from: Int, to: Int): List<Int>? {
        val t = tokens.subList(from, to)
        val joined = t.joinToString(" ")
        if (Regex("\\bhafta ici").containsMatchIn(joined) || "haftaici" in t) return listOf(0, 1, 2, 3, 4)
        if (Regex("\\bhafta son").containsMatchIn(joined) || t.any { it.startsWith("haftason") }) return listOf(5, 6)
        if (Regex("\\bher gun").containsMatchIn(joined) || t.any { it.startsWith("hergun") }) return (0..6).toList()
        val out = sortedSetOf<Int>()
        for (tok in t) {
            for ((name, d) in DAY_NAMES) {
                if (tok.startsWith(name)) { out += d; break }
            }
        }
        return out.toList().ifEmpty { null }
    }
}
