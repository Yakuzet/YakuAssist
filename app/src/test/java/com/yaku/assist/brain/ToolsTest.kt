package com.yaku.assist.brain

import com.yaku.assist.nlu.CapsJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ToolsTest {
    // Telefondaki Lamba'nın gerçek cevabı + sözleşme 3a'daki yeni alanlar.
    private val lamp = CapsJson.parse("com.lamba.app.yakuassist", """
        {"v":1,"app":"Lamba","targets":[{"id":"lamp","names":["lamba","ışık"]}],"commands":[
         {"id":"lamp.on","target":"lamp","verbs":["aç"],"examples":["ışığı aç"]},
         {"id":"lamp.mode","target":"lamp","verbs":["al"],"params":[{"name":"mode","type":"enum","required":true,"values":[
           {"id":"1fa30893","names":["white"],"description":"beyaz, %100"},{"id":"fb3dd9ff","names":["dim"],"description":"kısık beyaz"},
           {"id":"a5b38012","names":["purple"]},{"id":"edf2c0e4","names":["redish"]}]}],"examples":["lambayı white moduna al"]},
         {"id":"lamp.color","target":"lamp","verbs":["yap"],"description":"Lambayı bir renge ayarlar.","params":[
           {"name":"color","type":"color","required":true},{"name":"brightness","type":"int","min":0,"max":100}]},
         {"id":"lamp.effect","target":"lamp","verbs":["yap"],"params":[
           {"name":"colors","type":"color","list":true,"required":true},{"name":"period","type":"number","min":1,"max":600,"default":10}]}
        ]}
    """.trimIndent())

    private val tools = Tools.build(listOf(lamp))

    @Test fun schema() {
        val names = tools.map { it.name }
        assertEquals(listOf("lamp_on", "lamp_mode", "lamp_color", "lamp_effect", Tools.ASK, Tools.SAY), names)
        val mode = JSONObject(tools[1].json).getJSONObject("parameters").getJSONObject("properties").getJSONObject("mode")
        assertEquals("[\"white\",\"dim\",\"purple\",\"redish\"]", mode.getJSONArray("enum").toString())
        assertTrue(mode.getString("description").contains("dim: kısık beyaz")); assertTrue(!mode.getString("description").contains("purple"))
        val colors = JSONObject(tools[3].json).getJSONObject("parameters").getJSONObject("properties").getJSONObject("colors")
        assertEquals("array", colors.getString("type"))
    }

    @Test fun resolveEnumByNameToId() {
        val s = Tools.resolve(tools, "lamp_mode", mapOf("mode" to "dim")) as Step.Run
        assertEquals(mapOf("mode" to "fb3dd9ff"), s.params)
        assertEquals("com.lamba.app.yakuassist", s.source)
    }

    @Test fun resolveColorAndNumbers() {
        val s = Tools.resolve(tools, "lamp_color", mapOf("color" to "9acd32", "brightness" to 40.0)) as Step.Run
        assertEquals(mapOf("color" to "#9ACD32", "brightness" to 40), s.params)
        val e = Tools.resolve(tools, "lamp_effect", mapOf("colors" to listOf("#ff0000", "#00f"))) as Step.Run
        assertEquals(listOf("#FF0000", "#0000FF"), e.params["colors"])
    }

    @Test fun colorNamesAndBrokenHex() {
        fun c(v: Any, spoken: String? = null) = (Tools.resolve(tools, "lamp_color", mapOf("color" to v), spoken) as? Step.Run)?.params?.get("color")
        assertEquals("#59EC00", c("sarımsı yeşil"))
        assertEquals("#FF0000", c("kırmızı"))
        assertEquals("#00FF00", c("#000000FF", "lambayı yeşil yap"))  // bozuk değer: söylenen renk
        assertEquals(null, c("#000000"))
        val e = Tools.resolve(tools, "lamp_effect", mapOf("colors" to listOf("kırmızı", "mavi"))) as Step.Run
        assertEquals(listOf("#FF0000", "#0000FF"), e.params["colors"])
    }

    /** Telefonda modelin gerçekten yazdığı bozuk çıktılar. */
    @Test fun looseToolCalls() {
        val a = Tools.parseLoose("call:lamp_transition{colors:[<|\"|>redish<|\"|>,<|\"|>purple<|\"|><|\"|>,<|\"|>blue<|\"|>],duration:30}")
        assertEquals(listOf("lamp_transition" to mapOf("colors" to listOf("redish", "purple", "blue"), "duration" to 30)), a)
        val b = Tools.parseLoose("soru_sor{sor:<|\"|>Ne kadar kısayım? Yüzde kaç olsun?<|\"|>}")
        assertEquals("soru_sor", b.single().first)
        assertEquals(Step.Ask("Ne kadar kısayım? Yüzde kaç olsun?"), Tools.resolve(tools, b[0].first, b[0].second))
        val c = Tools.parseLoose("call:lamp_color{brightness:40,color:<|\"|>sarımsı yeşil<|\"|>}call:lamp_on{}")
        assertEquals(listOf("lamp_color", "lamp_on"), c.map { it.first })
        assertEquals(40, c[0].second["brightness"])
        assertEquals(emptyList<Any>(), Tools.parseLoose("Merhaba, nasılsın?"))
        // İngilizce renk adı ve söylenen renklerle kurtarma
        val e = Tools.resolve(tools, "lamp_effect", mapOf("colors" to listOf("redish", "purple", "blue")), "kırmızı mor ve mavi arasında dolaşsın") as Step.Run
        assertEquals(listOf("#FF0000", "#8000FF", "#0000FF"), e.params["colors"])
    }

    @Test fun rejectInvalid() {
        assertTrue(Tools.resolve(tools, "lamp_mode", mapOf("mode" to "disco")) is Step.Invalid)
        assertTrue(Tools.resolve(tools, "lamp_color", mapOf("color" to "#FF0000", "brightness" to 140)) is Step.Invalid)
        assertTrue(Tools.resolve(tools, "lamp_color", emptyMap()) is Step.Invalid)
        assertTrue(Tools.resolve(tools, "rm_rf", emptyMap()) is Step.Invalid)
    }

    @Test fun askAndSay() {
        assertEquals(Step.Ask("Mod mu, renk mi?"), Tools.resolve(tools, Tools.ASK, mapOf("soru" to " Mod mu, renk mi? ")))
        assertEquals(Step.Say("Anlayamadım."), Tools.resolve(tools, Tools.SAY, mapOf("metin" to "Anlayamadım.")))
    }

    @Test fun timeFormats() {
        assertEquals("07:30", Tools.time("7:30"))
        assertEquals("20:00", Tools.time("20"))
        assertEquals(null, Tools.time("25:00"))
    }

    @Test fun echo() {
        assertTrue(Tools.isEcho("dünyanın yaşı kaç", "yaş dünya"))
        assertTrue(Tools.isEcho("merhaba nasılsın", "nasıl olmak"))
        assertTrue(Tools.isEcho("merhaba nasılsın", "Merhaba nasılsın"))
        assertFalse(Tools.isEcho("dünyanın yaşı kaç", "Dünya yaklaşık 4,5 milyar yaşında."))
        assertFalse(Tools.isEcho("merhaba nasılsın", "İyiyim, teşekkür ederim. Sen nasılsın?"))
        assertFalse(Tools.isEcho("bana bir şaka yap", "Anlayamadım."))
    }
}
