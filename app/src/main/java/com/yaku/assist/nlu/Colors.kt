package com.yaku.assist.nlu

import java.util.Locale

/**
 * Türkçe renk adlarını ışık rengine (#RRGGBB) çevirir: "yeşil", "kırmızıya", "sarımsı yeşil",
 * "yeşil … sarımsı olsun", "mavimtırak". Lambalar saf renklerle en iyi sonucu verdiği için değerler doygundur.
 */
object Colors {
    private val single = linkedMapOf(
        "kirmizi" to 0xFF0000, "yesil" to 0x00FF00, "mavi" to 0x0000FF, "sari" to 0xFFC800,
        "turuncu" to 0xFF6A00, "mor" to 0x8000FF, "pembe" to 0xFF3C8C, "beyaz" to 0xFFFFFF,
        "turkuaz" to 0x00FFC8, "camgobegi" to 0x00FFFF, "lacivert" to 0x0010A0, "lila" to 0xB070FF,
        "eflatun" to 0xB070FF, "lavanta" to 0xA080FF, "fusya" to 0xFF00C8, "magenta" to 0xFF00FF,
        "kehribar" to 0xFFA000, "krem" to 0xFFE8B0, "bordo" to 0x900020, "mercan" to 0xFF6050,
        "zumrut" to 0x00C060,
    )
    private val double = linkedMapOf(
        "sicak beyaz" to 0xFFD9A0, "soguk beyaz" to 0xE8F0FF, "gok mavisi" to 0x40A0FF,
        "gokyuzu mavisi" to 0x40A0FF, "gece mavisi" to 0x102060, "acik mavi" to 0x60B0FF,
        "koyu mavi" to 0x0000A0, "acik yesil" to 0x80FF80, "koyu yesil" to 0x006000,
        "acik mor" to 0xB070FF, "koyu mor" to 0x5000A0,
    )
    private val modifier = Regex("^[iu]?m(s[iu]|tirak)$")
    private const val MOD_WEIGHT = 0.35

    /** Bulunan bir renk ve cümlede kapladığı kelimeler. */
    data class Hit(val hex: String, val positions: List<Int>)

    private data class Raw(val rgb: Int, val start: Int, val len: Int, val mod: Boolean)

    /** Bir kelimenin (katlanmış) renk olup olmadığı: (renk, niteleyici mi). */
    private fun word(t: String): Pair<Int, Boolean>? {
        for ((n, rgb) in single) {
            if (!t.startsWith(n)) continue
            val rest = t.substring(n.length)
            if (modifier.matches(rest)) return rgb to true
            if (rest.length <= 4 && !rest.startsWith("l")) return rgb to false
        }
        return null
    }

    fun find(tokens: List<String>, from: Int = 0, to: Int = tokens.size, used: BooleanArray? = null): List<Hit> {
        val raws = mutableListOf<Raw>()
        var i = from
        while (i < to) {
            if (used?.get(i) == true) { i++; continue }
            val two = if (i + 1 < to && used?.get(i + 1) != true) "${tokens[i]} ${tokens[i + 1]}" else null
            val d = two?.let { s -> double.entries.firstOrNull { s.startsWith(it.key) && s.length - it.key.length <= 4 } }
            if (d != null) { raws += Raw(d.value, i, 2, false); i += 2; continue }
            word(tokens[i])?.let { (rgb, mod) -> raws += Raw(rgb, i, 1, mod) }
            i++
        }
        val mains = raws.filter { !it.mod }
        if (mains.isEmpty()) return raws.map { Hit(hex(it.rgb), (it.start until it.start + it.len).toList()) }
        // Niteleyici hemen sonraki ana renge, yoksa bir öncekine, o da yoksa sonrakine bağlanır.
        val attach = HashMap<Raw, MutableList<Raw>>()
        for (m in raws.filter { it.mod }) {
            val next = mains.firstOrNull { it.start == m.start + m.len }
            val target = next ?: mains.lastOrNull { it.start < m.start } ?: mains.first()
            attach.getOrPut(target) { mutableListOf() } += m
        }
        return mains.map { main ->
            val mods = attach[main].orEmpty()
            var rgb = main.rgb
            for (m in mods) rgb = mix(rgb, m.rgb, MOD_WEIGHT)
            Hit(hex(rgb), ((main.start until main.start + main.len) + mods.flatMap { it.start until it.start + it.len }).sorted())
        }
    }

    /** Serbest metindeki renkler, sırayla. */
    fun parse(text: String): List<String> = find(Tr.tokens(Tr.fold(text))).map { it.hex }

    private fun mix(a: Int, b: Int, w: Double): Int {
        fun ch(x: Int, s: Int) = (x shr s) and 0xFF
        fun m(s: Int) = Math.round(ch(a, s) * (1 - w) + ch(b, s) * w).toInt()
        return (m(16) shl 16) or (m(8) shl 8) or m(0)
    }

    fun hex(rgb: Int) = "#%06X".format(Locale.ROOT, rgb and 0xFFFFFF)
}
