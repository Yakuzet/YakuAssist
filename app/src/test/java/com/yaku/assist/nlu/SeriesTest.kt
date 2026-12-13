package com.yaku.assist.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime

class SeriesTest {
    private val lexicon = Lexicon.parse(File("src/main/assets/lexicon.json").readText())
    private val apps = File("src/test/resources/caps").listFiles()!!.sorted().map { CapsJson.parse(it.nameWithoutExtension, it.readText()) }
    private val parser = Parser(apps, lexicon)
    private val tvCtx = "io.github.stvremote.stv_remote.yakuassist|tv"
    private val wake = listOf("hey", "kole")

    private fun parse(text: String) = parser.parse(text, wake, tvCtx)

    @Test fun seriesOnOff() {
        assertEquals(true, Series.command("seri komut modu"))
        assertEquals(true, Series.command("seri komut moduna geç"))
        assertEquals(true, Series.command("seri modu aç"))
        assertEquals(false, Series.command("seri komut modunu kapat"))
        assertEquals(false, Series.command("seri moddan çık"))
        assertNull(Series.command("televizyonu aç"))
        assertNull(Series.command("seri olarak aç"))
    }

    @Test fun confirmWords() {
        assertTrue(Series.isConfirm("bas"))
        assertTrue(Series.isConfirm("onayla"))
        assertTrue(Series.isConfirm("tamam"))
        assertFalse(Series.isConfirm("netflixi aç"))
    }

    @Test fun okKeyFromRewrite() {
        val r = parse("tamam bas")
        assertEquals(listOf("tv.key"), r.intents.map { it.command.id })
        assertEquals("ok", r.intents[0].params["key"])
        assertTrue(r.leftovers.isEmpty())
    }

    @Test fun seriesSteps() {
        assertEquals("up", parse("yukarı git").intents.single().params["key"])
        assertEquals("tv.app.launch", parse("netflixi aç").intents.single().command.id)
        assertEquals("tv.power.on", parse("televizyonu aç").intents.single().command.id)
    }

    @Test fun repeatCount() {
        val r = Repeat.split("iki sağa git")!!
        assertEquals(2, r.times)
        assertEquals("sağa git", r.rest)
        assertFalse(r.marked)
        val again = parse(r.rest)
        assertEquals("right", again.intents.single().params["key"])
        assertTrue(again.leftovers.isEmpty())
        val m = Repeat.split("üç kere aşağı bas")!!
        assertEquals(3, m.times)
        assertTrue(m.marked)
        assertEquals("aşağı bas", m.rest)
        assertNull(Repeat.split("iki"))
    }

    @Test fun channelNumberIsNotARepeat() {
        val r = parse("kanal beşe geç")
        assertTrue(r.intents.isNotEmpty() && r.leftovers.isEmpty())
    }

    private fun time(text: String, now: LocalTime): Num.Clock? {
        val t = Tr.tokens(text)
        return Num.time(t, 0, t.size, BooleanArray(t.size), now)
    }

    @Test fun relativeAlarm() {
        val now = LocalTime.of(14, 52, 30)
        assertEquals(14 to 57, time("5 dakika sonrasına alarm kur", now)!!.let { it.hour to it.minute })
        assertEquals(14 to 57, time("beş dakika sonra alarm kur", now)!!.let { it.hour to it.minute })
        assertEquals(15 to 22, time("yarım saat sonra uyandır", now)!!.let { it.hour to it.minute })
        assertEquals(16 to 22, time("bir buçuk saat sonra", now)!!.let { it.hour to it.minute })
        assertEquals(16 to 12, time("bir saat yirmi dakika sonra", now)!!.let { it.hour to it.minute })
        assertEquals(15 to 2, time("on dakikalık alarm kur", now)!!.let { it.hour to it.minute })
        assertEquals(0 to 2, time("on dakika sonra", LocalTime.of(23, 52))!!.let { it.hour to it.minute })
        assertEquals(7 to 0, time("saat yedide", now)!!.let { it.hour to it.minute })
    }

    @Test fun relativeAlarmParses() {
        val r = parser.parse("5 dakika sonraya alarm kur", wake, null)
        assertTrue(r.intents.any { it.command.id.endsWith("alarm.add") })
        assertTrue("leftovers: ${r.leftovers}", r.leftovers.isEmpty())
    }

    @Test fun timeAndDate() {
        val local = CapsJson.parse("local", """
            {"v":1,"app":"YakuAssist","targets":[{"id":"assistant","names":["asistan","sen"]}],
             "commands":[
              {"id":"assistant.time","verbs":["kaç","söyle"],"examples":["saat kaç"]},
              {"id":"assistant.date","verbs":["ne","kaç","kaçı","söyle"],"examples":["bugün günlerden ne","tarih ne","bugün ayın kaçı"]}
             ]}
        """.trimIndent())
        val p = Parser(apps + local, lexicon)
        fun id(t: String) = p.parse(t, wake, null).intents.map { it.command.id }
        assertEquals(listOf("assistant.time"), id("saat kaç"))
        assertEquals(listOf("assistant.date"), id("bugün günlerden ne"))
        assertEquals(listOf("assistant.date"), id("tarih ne"))
        assertEquals(listOf("assistant.date"), id("bugün ayın kaçı"))
    }

    @Test fun secondsRoundUpToAMinute() {
        val now = LocalTime.of(14, 52, 30)
        assertEquals(14 to 53, time("5 saniye sonrasına alarm kur", now)!!.let { it.hour to it.minute })
        assertEquals(14 to 54, time("90 saniye sonra", now)!!.let { it.hour to it.minute })
        val r = parser.parse("5 saniye sonrasına alarm kur", wake, null)
        assertTrue(r.intents.any { it.command.id.endsWith("alarm.add") } && r.leftovers.isEmpty())
    }

    @Test fun fakeClaims() {
        assertTrue(com.yaku.assist.brain.Tools.isFakeClaim("5 saniye sonra alarm kurdum."))
        assertTrue(com.yaku.assist.brain.Tools.isFakeClaim("Işığı açtım."))
        assertFalse(com.yaku.assist.brain.Tools.isFakeClaim("Dünya yaklaşık 4,5 milyar yaşında."))
        assertFalse(com.yaku.assist.brain.Tools.isFakeClaim("İyiyim, sağ ol. Sen nasılsın?"))
        assertFalse(com.yaku.assist.brain.Tools.isFakeClaim("Anladım."))
    }
}
