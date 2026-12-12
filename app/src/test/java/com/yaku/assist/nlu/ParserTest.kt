package com.yaku.assist.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Uygulamaların gerçek `describe` cevaplarına benzeyen örneklerle ayrıştırıcı testleri. */
class ParserTest {
    private val lexicon = Lexicon.parse(File("src/main/assets/lexicon.json").readText())

    private val lamp = CapsJson.parse("lamba", """
        {"v":1,"app":"Lamba","targets":[{"id":"lamp","names":["lamba","lambayı","lambam","ışık","ışığı","ampul"]}],
         "commands":[
          {"id":"lamp.on","target":"lamp","verbs":["aç","yak"],"examples":["ışığı aç"]},
          {"id":"lamp.off","target":"lamp","verbs":["kapat","söndür"],"examples":["lambayı kapat"]},
          {"id":"lamp.mode","target":"lamp","verbs":["al","geç","yap"],
           "params":[{"name":"mode","type":"enum","required":true,"values":[
             {"id":"m1","names":["okuma"]},{"id":"m2","names":["akşam"]},{"id":"m3","names":["loş"]},{"id":"m4","names":["film"]}]}],
           "examples":["lambayı loş moda al"]},
          {"id":"lamp.brightness","target":"lamp","verbs":["yap","ayarla"],
           "params":[{"name":"value","type":"int","required":true,"min":0,"max":100}],
           "examples":["lambanın parlaklığını yüzde elli yap"]}
         ]}
    """.trimIndent())

    private val tv = CapsJson.parse("tv", """
        {"v":1,"app":"sTV-remote","targets":[{"id":"tv","names":["televizyon","tv","televizyonu","televizyona","tivi","ekran"]}],
         "commands":[
          {"id":"tv.power.on","target":"tv","verbs":["aç","başlat","uyandır"],"examples":["televizyonu aç"]},
          {"id":"tv.power.off","target":"tv","verbs":["kapat","söndür"],"examples":["televizyonu kapat"]},
          {"id":"tv.volume.up","target":"tv","verbs":["artır","yükselt","aç","arttır"],
           "params":[{"name":"steps","type":"int","required":false,"min":1,"max":20}],"examples":["sesi artır","sesi 5 artır"]},
          {"id":"tv.volume.down","target":"tv","verbs":["azalt","düşür","kıs","alçalt"],
           "params":[{"name":"steps","type":"int","required":false,"min":1,"max":20}],"examples":["sesi kıs","sesi 3 azalt"]},
          {"id":"tv.volume.set","target":"tv","verbs":["yap","ayarla","getir","indir","çıkar","al"],
           "params":[{"name":"level","type":"int","required":true,"min":0,"max":100}],"examples":["sesi 9'a indir","sesi 20 yap"]},
          {"id":"tv.mute","target":"tv","verbs":["sustur","sessize al","kapat","aç"],"examples":["televizyonu sessize al","sesi kapat"]},
          {"id":"tv.channel.set","target":"tv","verbs":["aç","geç","değiştir","getir"],
           "params":[{"name":"number","type":"int","required":true,"min":1,"max":9999}],"examples":["5. kanalı aç","kanal 7'ye geç"]},
          {"id":"tv.app.launch","target":"tv","verbs":["başlat","aç","çalıştır","geç"],
           "params":[{"name":"app","type":"enum","required":true,"values":[
             {"id":"3201907018807","names":["netflix","netflixi"]},{"id":"111299001912","names":["youtube","youtubeu"]},
             {"id":"3201910019365","names":["prime video","prime"]}]}],
           "examples":["netflixi başlat","youtube'u aç"]},
          {"id":"tv.key","target":"tv","verbs":["bas","git","dön","seç"],
           "params":[{"name":"key","type":"enum","required":true,"values":[
             {"id":"back","names":["geri"]},{"id":"home","names":["ana ekran","ana ekrana"]},{"id":"up","names":["yukarı"]}]}],
           "examples":["yukarı bas","geri dön","ana ekrana git"]}
         ]}
    """.trimIndent())

    private val cube = CapsJson.parse("cube", """
        {"v":1,"app":"magiCube","targets":[{"id":"cube","names":["küp","küpe","küpü","magicube","saat","saate"]}],
         "commands":[
          {"id":"cube.alarm.add","target":"cube","verbs":["kur","ekle"],
           "params":[{"name":"time","type":"time","required":true},{"name":"days","type":"days","required":false},
                     {"name":"label","type":"text","required":false}],
           "examples":["küpe 7:30 alarm kur","hafta içi sabah yedide alarm kur"]},
          {"id":"cube.alarm.stop","target":"cube","verbs":["sustur","durdur","kapat"],"examples":["alarmı sustur"]}
         ]}
    """.trimIndent())

    private val local = AppCaps("local", "YakuAssist", listOf(Target("assistant", listOf("asistan"))), listOf(
        Command("assistant.cancel", "assistant", listOf("kapat", "iptal", "vazgeç"), examples = listOf("iptal"), standalone = true),
    ))

    private val parser = Parser(listOf(lamp, tv, cube, local), lexicon)
    private val wake = listOf("kole")

    private fun ids(text: String, ctx: String? = null) = parser.parse(text, wake, ctx).intents.map { it.command.id }

    @Test fun lightOn() {
        assertEquals(listOf("lamp.on"), ids("ışığı aç"))
        assertEquals(listOf("lamp.on"), ids("köle ışığı aç"))
        assertEquals(listOf("lamp.on"), ids("lambayı yak"))
    }

    @Test fun lightOff() = assertEquals(listOf("lamp.off"), ids("lambayı söndür"))

    @Test fun tvOn() = assertEquals(listOf("tv.power.on"), ids("televizyonu aç"))

    @Test fun userScenarioChain() {
        val r = parser.parse("köle televizyonu aç sonra netflixi başlat sesi dokuza indir lambamı da loş moda al", wake)
        assertEquals(listOf("tv.power.on", "tv.app.launch", "tv.volume.set", "lamp.mode"), r.intents.map { it.command.id })
        assertEquals("3201907018807", r.intents[1].params["app"])
        assertEquals(9, r.intents[2].params["level"])
        assertEquals("m3", r.intents[3].params["mode"])
    }

    @Test fun chainWithoutConnectors() {
        assertEquals(listOf("tv.power.on", "tv.app.launch"), ids("televizyonu aç netflixi başlat"))
    }

    @Test fun volume() {
        assertEquals(listOf("tv.volume.set"), ids("sesi 9'a indir"))
        assertEquals(listOf("tv.volume.set"), ids("sesi yirmi yap"))
        val down = parser.parse("sesi üç kıs", wake).intents.single()
        assertEquals("tv.volume.down", down.command.id)
        assertEquals(3, down.params["steps"])
        assertEquals(listOf("tv.volume.up"), ids("sesi artır"))
    }

    @Test fun modeIsNotVolume() {
        // "al" hem ses ayarı hem mod fiili; hedef ve mod adı kararı verir.
        assertEquals(listOf("lamp.mode"), ids("lambayı akşam moduna al"))
        assertEquals(listOf("lamp.mode"), ids("ışığı film moduna geçir"))
    }

    @Test fun brightness() {
        val r = parser.parse("lambayı yüzde elli yap", wake).intents.single()
        assertEquals("lamp.brightness", r.command.id)
        assertEquals(50, r.params["value"])
    }

    @Test fun contextFromPreviousUtterance() {
        assertEquals(listOf("tv.power.off"), ids("onu da kapat", ctx = "tv|tv"))
        assertEquals(listOf("tv.app.launch"), ids("youtube'u aç"))
    }

    @Test fun cancelAlone() = assertEquals(listOf("assistant.cancel"), ids("kapat"))

    @Test fun channelAndKeys() {
        val c = parser.parse("beşinci kanalı aç", wake).intents.single()
        assertEquals("tv.channel.set", c.command.id)
        assertEquals(5, c.params["number"])
        assertEquals(listOf("tv.key"), ids("geri dön", ctx = "tv|tv"))
    }

    @Test fun alarm() {
        val a = parser.parse("küpe yedi buçukta alarm kur", wake).intents.single()
        assertEquals("cube.alarm.add", a.command.id)
        assertEquals("07:30", a.params["time"])
        val b = parser.parse("hafta içi akşam sekizde küpe alarm kur", wake).intents.single()
        assertEquals("20:00", b.params["time"])
        assertEquals(listOf(0, 1, 2, 3, 4), b.params["days"])
    }

    @Test fun sttTypos() {
        assertEquals(listOf("tv.power.on"), ids("tele vizyonu aç"))
        assertEquals(listOf("lamp.on"), ids("ışıgı aç"))
        assertEquals(listOf("tv.power.on"), ids("televizyonnu aç"))
    }

    @Test fun nonsenseIsNotUnderstood() {
        val r = parser.parse("bugün hava çok güzel", wake)
        assertTrue(r.intents.isEmpty())
        assertTrue(r.leftovers.isNotEmpty())
    }

    @Test fun onlyWakeWordIsSilent() {
        val r = parser.parse("köle", wake)
        assertTrue(r.intents.isEmpty())
        assertEquals("", r.heard)
    }

    /** Telefondaki gerçek Lamba listesiyle: modlar İngilizce (white, dim, purple, redish). */
    @Test fun realLampModeSynonyms() {
        val real = CapsJson.parse("com.lamba.app.yakuassist", File("src/test/resources/caps/com.lamba.app.yakuassist.json").readText())
        val p = Parser(listOf(real), lexicon)
        fun mode(t: String) = p.parse(t).intents.map { it.command.id to it.params["mode"] }
        assertEquals(listOf("lamp.mode" to "fb3dd9ff"), mode("lambayı karart"))
        assertEquals(listOf("lamp.mode" to "fb3dd9ff"), mode("lambayı loş moda al"))
        assertEquals(listOf("lamp.mode" to "a5b38012"), mode("lambayı mor yap"))
        assertEquals(listOf("lamp.mode" to "1fa30893"), mode("ışığı beyaz yap"))
        assertEquals(listOf("lamp.mode" to "edf2c0e4"), mode("lambayı kırmızımsı yap"))
    }

    /** Gerçek Lamba listesiyle renk, parlaklık ve geçiş. */
    @Test fun realLampColors() {
        val real = CapsJson.parse("com.lamba.app.yakuassist", File("src/test/resources/caps/com.lamba.app.yakuassist.json").readText())
        val p = Parser(listOf(real), lexicon)
        fun one(t: String) = p.parse(t).let { r -> assertEquals("$t → ${r.intents.map { it.command.id }} artık=${r.leftovers}", 1, r.intents.size); r.intents[0] }
        one("lambayı yeşil yap").let { assertEquals("lamp.color", it.command.id); assertEquals("#00FF00", it.params["color"]) }
        one("lambayı kırmızıya boya").let { assertEquals("#FF0000", it.params["color"]) }
        one("ışığı sarımsı yeşil yap parlaklık yüzde kırk").let {
            assertEquals("lamp.color", it.command.id); assertEquals("#59EC00", it.params["color"]); assertEquals(40, it.params["brightness"])
        }
        one("lambanın parlaklığını yüzde kırk yap").let { assertEquals("lamp.brightness", it.command.id); assertEquals(40, it.params["value"]) }
        one("lambayı kırmızı ile mavi arasında yumuşak geçiş yap").let {
            assertEquals("lamp.transition", it.command.id); assertEquals(listOf("#FF0000", "#0000FF"), it.params["colors"])
        }
        one("lambayı mor yap").let { assertEquals("lamp.mode", it.command.id) }
        val ctx = p.parse("yeşil yap sarımsı olsun parlaklık yüzde kırk", context = "com.lamba.app.yakuassist|lamp")
        assertEquals(listOf("lamp.color"), ctx.intents.map { it.command.id })
    }
}
