package com.yaku.assist

import com.yaku.assist.nlu.Dismiss
import com.yaku.assist.nlu.Tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DismissTest {
    @Test fun endsConversation() {
        for (s in listOf("kapan", "işin bitti", "gidebilirsin", "tamam işin bitti", "teşekkürler gidebilirsin",
            "Kapan.", "sağol", "tamam yeter artık", "iptal", "bu kadar teşekkürler")) assertTrue(s, Dismiss.matches(s))
    }

    @Test fun commandsAreNotDismissals() {
        for (s in listOf("lambayı kapat", "ışığı aç", "tamam", "televizyonu kapat", "işi aç", "alarmı iptal et", "küpü kapat"))
            assertFalse(s, Dismiss.matches(s))
    }

    @Test fun combiningDotDoesNotSplitWords() {
        assertEquals(listOf("isi", "ac"), Tr.tokens("i̇şi aç"))
    }

    @Test fun decomposedLettersStayOneWord() {
        org.junit.Assert.assertEquals(listOf("kole"), com.yaku.assist.nlu.Tr.tokens("ko\u0308le"))
    }
}
