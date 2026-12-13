package com.yaku.assist.nlu

object Series {
    private val OFF = listOf("kapa", "cik", "bitir", "iptal", "sonlandir", "durdur")
    private val OK_WORDS = setOf("bas", "onayla", "onay", "ok", "okey", "sec", "enter", "tamam")

    fun command(text: String): Boolean? {
        val t = Tr.tokens(text)
        val idx = t.indexOfFirst { it.startsWith("seri") }
        if (idx < 0) return null
        if (t.drop(idx + 1).none { it.startsWith("mod") || it.startsWith("komut") }) return null
        if (t.size > 7) return null
        return t.none { w -> OFF.any { w.startsWith(it) } }
    }

    fun isConfirm(text: String): Boolean {
        val t = Tr.tokens(text)
        return t.isNotEmpty() && t.size <= 2 && t.all { it in OK_WORDS }
    }
}
