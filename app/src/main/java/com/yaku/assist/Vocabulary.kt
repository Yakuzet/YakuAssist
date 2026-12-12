package com.yaku.assist

import com.yaku.assist.nlu.AppCaps
import com.yaku.assist.nlu.Lexicon
import com.yaku.assist.nlu.Tr

/** Konuşma tanımayı uygulamaların kelimeleriyle sınırlamak için sözlük (çok daha az yanlış tanıma).
 *  İsimlerin ekli halleri ünlü uyumuna göre üretilir: lamba → lambayı, lambamı, lambaya…
 *  Modelin sözlüğünde olmayanlar sonradan elenir. */
object Vocabulary {
    private const val VOWELS = "aeıioöuü"
    private const val VOICELESS = "fstkçşhp"

    private val NUMBERS = listOf(
        "sıfır", "bir", "iki", "üç", "dört", "beş", "altı", "yedi", "sekiz", "dokuz",
        "on", "yirmi", "otuz", "kırk", "elli", "altmış", "yetmiş", "seksen", "doksan", "yüz",
    )
    private val EXTRA = listOf(
        "saat", "buçuk", "buçukta", "yüzde", "sabah", "akşam", "akşamı", "gece", "öğle", "öğleden",
        "yarın", "bugün", "hafta", "içi", "sonu", "her", "gün", "pazartesi", "salı", "çarşamba",
        "perşembe", "cuma", "cumartesi", "pazar", "kaç", "ne",
    )

    private fun lastVowel(w: String): Char? = w.lastOrNull { it in VOWELS }

    private fun soften(w: String): String {
        if (w.count { it in VOWELS } < 2) return w
        return when (w.last()) {
            'k' -> w.dropLast(1) + "ğ"; 'p' -> w.dropLast(1) + "b"; 't' -> w.dropLast(1) + "d"; 'ç' -> w.dropLast(1) + "c"
            else -> w
        }
    }

    /** İsmin sık kullanılan ekli halleri. */
    fun forms(word: String): Set<String> {
        val w = Tr.lower(word)
        val lv = lastVowel(w) ?: return setOf(w)
        val i4 = when (lv) { 'a', 'ı' -> "ı"; 'e', 'i' -> "i"; 'o', 'u' -> "u"; else -> "ü" }
        val a2 = if (lv in "aıou") "a" else "e"
        val out = linkedSetOf(w)
        if (w.last() in VOWELS) {
            out += listOf(w + "y" + i4, w + "y" + a2, w + "d" + a2, w + "d" + a2 + "n", w + "m", w + "m" + i4,
                w + "n" + i4 + "n", w + "y" + "l" + a2, w + "s" + i4, w + "s" + i4 + "n" + a2, w + "s" + i4 + "n" + i4)
        } else {
            val s = soften(w)
            val d = if (w.last() in VOICELESS) "t" else "d"
            out += listOf(s + i4, s + a2, w + d + a2, w + d + a2 + "n", s + i4 + "m", s + i4 + "m" + i4,
                s + i4 + "n", s + i4 + "n" + a2, s + i4 + "n" + i4, w + "l" + a2)
        }
        return out
    }

    private fun numberForms(): Set<String> {
        val out = linkedSetOf<String>()
        for (n in NUMBERS) {
            out += n
            val lv = lastVowel(n) ?: continue
            val a2 = if (lv in "aıou") "a" else "e"
            val endsVowel = n.last() in VOWELS
            val s = soften(n).let { if (n == "dört") "dörd" else it }
            val d = if (n.last() in VOICELESS) "t" else "d"
            out += if (endsVowel) listOf(n + "y" + a2, n + "d" + a2) else listOf(s + a2, n + d + a2)
        }
        return out
    }

    fun build(apps: List<AppCaps>, lexicon: Lexicon, wakeWords: List<String> = emptyList()): Set<String> {
        val out = linkedSetOf<String>()
        val nouns = mutableListOf<String>()
        for (app in apps) {
            app.targets.forEach { t -> t.names.forEach { nouns += Tr.rawWords(it) } }
            for (c in app.commands) {
                c.verbs.forEach { out += Tr.rawWords(it) }
                c.examples.forEach { out += Tr.rawWords(it) }
                c.params.forEach { p -> p.values.forEach { v -> v.names.forEach { nouns += Tr.rawWords(it) } } }
            }
        }
        nouns.forEach { out += forms(it) }
        // Örneklerdeki kelimelerin de (ses, kanal…) ekli halleri.
        out.toList().filter { it.length >= 3 }.forEach { out += forms(it) }
        lexicon.verbSynonyms.forEach { (k, v) -> out += Tr.rawWords(k); v.forEach { out += Tr.rawWords(it) } }
        lexicon.connectors.forEach { out += Tr.rawWords(it) }
        lexicon.fillers.forEach { out += Tr.rawWords(it) }
        lexicon.replacements.values.forEach { out += Tr.rawWords(it) }
        out += numberForms()
        out += EXTRA
        wakeWords.forEach { out += Tr.rawWords(it) }
        return out
    }
}
