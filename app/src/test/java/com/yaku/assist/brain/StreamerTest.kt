package com.yaku.assist.brain

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamerTest {
    private fun run(user: String, vararg parts: String): Pair<List<String>, String> {
        val out = mutableListOf<String>()
        val s = Streamer(user) { out += it }
        parts.forEach { s.add(it) }
        return out to s.finish()
    }

    @Test fun speaksSentencesAsTheyArrive() {
        val out = mutableListOf<String>()
        val s = Streamer("merhaba nasılsın") { out += it }
        s.add("İyiyim, sağ ")
        assertEquals(emptyList<String>(), out)
        s.add("ol. Sen nas")
        assertEquals(listOf("İyiyim, sağ ol."), out)
        s.add("ılsın?")
        assertEquals("İyiyim, sağ ol. Sen nasılsın?", s.finish())
        assertEquals(listOf("İyiyim, sağ ol.", "Sen nasılsın?"), out)
    }

    @Test fun decimalPointDoesNotSplit() {
        val (out, _) = run("dünyanın yaşı kaç", "Dünya yaklaşık 4.5 milyar ", "yaşında.")
        assertEquals(listOf("Dünya yaklaşık 4.5 milyar yaşında."), out)
    }

    @Test fun toolCallsAreNotSpoken() {
        assertEquals(emptyList<String>(), run("ışığı aç", "call:lamp_on{}").first)
        assertEquals(emptyList<String>(), run("ışığı aç", "<|tool_call>call:lamp_on{}<tool_call|>").first)
        assertEquals(emptyList<String>(), run("ışığı aç", "lamp_on{", "}").first)
    }

    @Test fun echoAndFakeClaimsStopTheStream() {
        assertEquals(emptyList<String>(), run("dünyanın yaşı kaç", "Yaş dünya. ", "Bilmiyorum.").first)
        val (out, spoken) = run("alarm kur", "Tamam, bir saniye. ", "Alarm kurdum.")
        assertEquals(listOf("Tamam, bir saniye."), out)
        assertEquals("Tamam, bir saniye.", spoken)
    }
}
