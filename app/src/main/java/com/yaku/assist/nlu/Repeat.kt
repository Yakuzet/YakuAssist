package com.yaku.assist.nlu

object Repeat {
    private val MARKS = setOf("kez", "kere", "defa", "sefer", "kerre", "tane")
    const val MAX = 10

    data class Split(val times: Int, val rest: String, val marked: Boolean)

    fun split(text: String): Split? {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val folded = words.map { Tr.tokens(it).joinToString("") }
        for (i in folded.indices) {
            val n = Num.at(folded, i) ?: continue
            if (n.value !in 2..MAX) continue
            var end = i + n.len
            val marked = end < folded.size && folded[end] in MARKS
            if (marked) end++
            val rest = (words.subList(0, i) + words.subList(end, words.size)).joinToString(" ")
            if (rest.isBlank()) return null
            return Split(n.value, rest, marked)
        }
        return null
    }
}
