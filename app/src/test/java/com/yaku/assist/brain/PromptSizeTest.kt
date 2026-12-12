package com.yaku.assist.brain

import com.yaku.assist.nlu.CapsJson
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** Telefondaki gerçek uygulama listeleriyle (src/test/resources/caps) modele giden metnin boyutu. */
class PromptSizeTest {
    @Test fun fitsContext() {
        val apps = File("src/test/resources/caps").listFiles()!!.sorted().map { CapsJson.parse(it.nameWithoutExtension, it.readText()) }
        val tools = Tools.build(apps)
        val prompt = Tools.systemPrompt(LocalDateTime.now(), null)
        for (t in tools.sortedByDescending { it.json.length }.take(6)) println("ARAC ${t.name}: ${t.json.length}")
        val chars = tools.sumOf { it.json.length } + prompt.length
        // Türkçe ve JSON için kaba tahmin: ~3 karakter = 1 parça.
        println("TOPLAM ${tools.size} araç, ${tools.sumOf { it.json.length }} + yönerge ${prompt.length} = $chars karakter ≈ ${chars / 3} parça")
        assertTrue("modele giden metin çok uzun: $chars", chars / 3 < 6000)
    }
}

class RelevantTest {
    private val apps = File("src/test/resources/caps").listFiles()!!.sorted().map { CapsJson.parse(it.nameWithoutExtension, it.readText()) }
    private fun src(text: String, last: String? = null) = Tools.relevant(apps, text, last).map { it.source.substringBefore(".yakuassist").substringAfterLast('.') }

    @Test fun lampOnly() { val s = Tools.relevant(apps, "lambayı karart", null); org.junit.Assert.assertEquals(listOf("com.lamba.app.yakuassist"), s.map { it.source }) }
    @Test fun tv() { org.junit.Assert.assertEquals(listOf("io.github.stvremote.stv_remote.yakuassist"), Tools.relevant(apps, "televizyonu aç", null).map { it.source }) }
    @Test fun context() { org.junit.Assert.assertEquals(listOf("com.lamba.app.yakuassist"), Tools.relevant(apps, "mor yap", "com.lamba.app.yakuassist").map { it.source }) }
    @Test fun alarm() { org.junit.Assert.assertTrue(Tools.relevant(apps, "alarm kur sabah yedide", null).any { it.source.startsWith("com.magicube") }) }
    @Test fun colorWithoutDevice() { org.junit.Assert.assertEquals(listOf("com.lamba.app.yakuassist"), Tools.relevant(apps, "mor yap", null).map { it.source }) }
    @Test fun nothing() { org.junit.Assert.assertEquals(3, Tools.relevant(apps, "biraz bekle", null).size) }
}
