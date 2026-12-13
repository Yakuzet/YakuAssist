package com.yaku.assist.brain

class Streamer(private val user: String, private val onText: ((String) -> Unit)? = null, private val emit: (String) -> Unit) {
    private val all = StringBuilder()
    private var pos = 0
    private var blocked = false
    val spoken: String get() = all.substring(0, pos).trim()

    fun add(delta: String) {
        if (blocked || delta.isEmpty()) return
        all.append(delta)
        if (looksLikeCall(all.toString())) { blocked = true; return }
        onText?.let { f -> all.toString().trim().takeIf { it.isNotEmpty() && !looksLikeCall(it) }?.let { runCatching { f(it) } } }
        while (true) {
            val m = END.find(all, pos) ?: break
            if (!take(all.substring(pos, m.range.last + 1))) return
            pos = m.range.last + 1
        }
    }

    fun finish(): String {
        if (!blocked && pos < all.length && !looksLikeCall(all.toString())) {
            val rest = all.substring(pos)
            if (rest.isNotBlank() && take(rest)) pos = all.length
        }
        return spoken
    }

    private fun take(sentence: String): Boolean {
        val s = sentence.trim()
        if (s.isEmpty()) return true
        if (Tools.isEcho(user, "$spoken $s") || Tools.isFakeClaim(s)) { blocked = true; return false }
        emit(s)
        return true
    }

    private fun looksLikeCall(text: String): Boolean {
        val t = text.trimStart()
        return t.startsWith("<") || t.startsWith("{") || t.startsWith("call") || t.contains("tool_call") || CALL.containsMatchIn(t)
    }

    companion object {
        private val END = Regex("[.!?…]+(?=\\s)")
        private val CALL = Regex("^[a-z][a-z0-9_]*\\s*\\{")
    }
}
