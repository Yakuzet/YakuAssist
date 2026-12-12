package com.yaku.assist.nlu

/**
 * Konuşmayı bitirme sözleri: "kapan", "işin bitti", "gidebilirsin", "teşekkürler yeter".
 * Yalnızca cümlenin tamamı böyle bir sözse eşleşir; "lambayı kapat" gibi komutlar etkilenmez.
 */
object Dismiss {
    /** Cümlede bulunsa da anlamı değiştirmeyen sözler. */
    private val FILLER = setOf(
        "tamam", "tamamdir", "peki", "artik", "simdi", "lutfen", "hadi", "haydi", "sen", "de", "da", "ya",
        "tesekkurler", "tesekkur", "ederim", "sagol", "sagolun", "eyvallah", "cok", "iyi", "asistan",
    )
    private val PHRASES = listOf(
        "kapan", "kapanabilirsin", "kendini kapat", "dinlemeyi kapat", "dinlemeyi birak", "dinlemeyi durdur",
        "isin bitti", "is bitti", "isimiz bitti", "bitti", "bu kadar", "yeter", "yeterli",
        "gidebilirsin", "git", "gidebilirsiniz", "sus", "sessiz ol", "iptal", "vazgec", "vazgectim", "bosver", "bos ver",
        "gorusuruz", "hosca kal", "baska bir sey yok", "baska yok", "bir sey yok", "istemiyorum",
    ).map { it.split(" ") }.sortedByDescending { it.size }
    /** Yalnızca teşekkür etmek de konuşmayı bitirir. */
    private val THANKS = setOf("tesekkurler", "tesekkur", "sagol", "sagolun", "eyvallah")

    fun matches(text: String): Boolean {
        val all = Tr.tokens(text)
        if (all.isEmpty() || all.size > 7) return false
        if (all.all { it in FILLER }) return all.any { it in THANKS }
        var i = 0
        var found = false
        while (i < all.size) {
            if (all[i] in FILLER) { i++; continue }
            val hit = PHRASES.firstOrNull { p -> i + p.size <= all.size && p.indices.all { all[i + it] == p[it] } } ?: return false
            found = true
            i += hit.size
        }
        return found
    }
}
