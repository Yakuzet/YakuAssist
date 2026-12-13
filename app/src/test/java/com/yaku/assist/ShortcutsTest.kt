package com.yaku.assist

import com.yaku.assist.nlu.Shortcut
import com.yaku.assist.nlu.Shortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutsTest {
    private val list = listOf(Shortcut("ışık tam açık", "beyaz modu aç"), Shortcut("sinema", "lambayı kapat ve televizyonu aç"))

    @Test fun matchesInflectedForms() {
        assertEquals("beyaz modu aç", Shortcuts.apply("ışığı tam açsana", list))
        assertEquals("beyaz modu aç", Shortcuts.apply("ışık tam açık", list))
        assertEquals("lütfen beyaz modu aç", Shortcuts.apply("lütfen ışıkları tam aç", list))
        assertEquals("lambayı kapat ve televizyonu aç", Shortcuts.apply("sinema", list))
    }

    @Test fun leavesOtherCommandsAlone() {
        assertNull(Shortcuts.apply("ışığı aç", list))
        assertNull(Shortcuts.apply("ışığı kapat", list))
        assertNull(Shortcuts.apply("televizyonu aç", list))
    }

    @Test fun similarButDifferentWords() {
        val mine = listOf(Shortcut("seks modu", "lambayı mor yap"), Shortcut("ışık tam aç", "beyaz mod aç"))
        assertNull(Shortcuts.apply("seri modu başlat", mine))
        assertNull(Shortcuts.apply("seri komut modu", mine))
        assertEquals("lambayı mor yap", Shortcuts.apply("seks modu", mine))
        assertEquals("lambayı mor yap aç", Shortcuts.apply("seks modunu aç", mine))
        assertEquals("beyaz mod aç", Shortcuts.apply("ışığı tam aç", mine))
    }
}
