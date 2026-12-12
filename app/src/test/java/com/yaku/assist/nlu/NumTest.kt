package com.yaku.assist.nlu

import com.yaku.assist.Vocabulary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumTest {
    private fun num(s: String): Int? {
        val t = Tr.tokens(s)
        return Num.first(t, 0, t.size, BooleanArray(t.size))?.value
    }

    private fun time(s: String): String? {
        val t = Tr.tokens(s)
        return Num.time(t, 0, t.size, BooleanArray(t.size))?.let { "%02d:%02d".format(it.hour, it.minute) }
    }

    @Test fun numbers() {
        assertEquals(9, num("dokuza"))
        assertEquals(9, num("9'a"))
        assertEquals(25, num("yirmi beş"))
        assertEquals(4, num("dörde"))
        assertEquals(10, num("ona"))
        assertEquals(50, num("yüzde elli"))
        assertEquals(100, num("yüz"))
        assertEquals(125, num("yüz yirmi beş"))
        assertEquals(5, num("beşinci"))
        assertNull(num("onu kapat"))
    }

    @Test fun times() {
        assertEquals("07:30", time("yedi buçukta"))
        assertEquals("07:30", time("saat yedi otuz"))
        assertEquals("20:00", time("akşam sekizde"))
        assertEquals("06:15", time("6:15"))
        assertNull(time("beş"))
    }

    @Test fun days() {
        val t = Tr.tokens("hafta sonu")
        assertEquals(listOf(5, 6), Num.days(t, 0, t.size))
        val u = Tr.tokens("pazartesi ve cuma")
        assertEquals(listOf(0, 4), Num.days(u, 0, u.size))
        val v = Tr.tokens("cumartesileri")
        assertEquals(listOf(5), Num.days(v, 0, v.size))
    }

    @Test fun suffixForms() {
        val lamba = Vocabulary.forms("lamba")
        assertTrue("lambayı" in lamba && "lambamı" in lamba && "lambaya" in lamba)
        val isik = Vocabulary.forms("ışık")
        assertTrue("ışığı" in isik && "ışığa" in isik)
        assertTrue("televizyonu" in Vocabulary.forms("televizyon"))
        assertTrue("netflixi" in Vocabulary.forms("netflix"))
    }

    @Test fun matching() {
        assertTrue(Match.word("televizyonu", "televizyon") > 0.8)
        assertTrue(Match.word("isigi", "isik") > 0.8)
        assertTrue(Match.word("acin", "ac", verb = true) > 0.8)
        assertEquals(0.0, Match.word("alarm", "al", verb = true), 0.0)
    }
}
