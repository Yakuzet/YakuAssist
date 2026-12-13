package com.yaku.assist.brain

import com.yaku.assist.nlu.AppCaps
import com.yaku.assist.nlu.Colors
import com.yaku.assist.nlu.Command
import com.yaku.assist.nlu.Param
import com.yaku.assist.nlu.Tr
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Dil modelinin seçebileceği bir araç: bir uygulama komutu ya da asistanın kendi aracı (soru/cevap). */
data class ToolSpec(val name: String, val source: String?, val command: Command?, val json: String)

/** Modelin bir araç çağrısından çıkan, doğrulanmış adım. */
sealed class Step {
    data class Run(val source: String, val command: Command, val params: Map<String, Any?>) : Step()
    data class Ask(val question: String) : Step()
    data class Say(val text: String, val streamed: String = "") : Step()
    data class Invalid(val reason: String) : Step()
}

/**
 * Uygulamaların `describe` listesini dil modeli araçlarına çevirir ve modelin cevabını doğrular.
 * Model yalnızca bu listeden seçebilir; parametreler buradaki kurallarla denetlenir, uymayan çağrı
 * çalıştırılmaz. LiteRT-LM'e bağlı değildir, bu yüzden birim testle denenebilir.
 */
object Tools {
    const val ASK = "soru_sor"
    const val SAY = "cevap_ver"

    fun build(apps: List<AppCaps>, plain: Boolean = false): List<ToolSpec> {
        val out = mutableListOf<ToolSpec>()
        val used = HashSet<String>()
        for (app in apps) {
            val targetNames = app.targets.associate { it.id to it.names }
            for (c in app.commands) {
                if (c.id == "assistant.cancel") continue
                var name = c.id.replace(Regex("[^A-Za-z0-9_]"), "_")
                while (!used.add(name)) name += "_"
                out += ToolSpec(name, app.source, c, schema(name, app.app, c, targetNames[c.target]).toString())
            }
        }
        out += ToolSpec(ASK, null, null, JSONObject()
            .put("name", ASK)
            .put("description", "Ne istendiği belirsizse ya da birden fazla makul yol varsa kullanıcıya kısa bir soru sorar. Bu çağrılırsa başka araç çağırma.")
            .put("parameters", obj(mapOf("soru" to JSONObject().put("type", "string").put("description", "Türkçe, tek kısa soru")), listOf("soru")))
            .toString())
        if (!plain) out += ToolSpec(SAY, null, null, JSONObject()
            .put("name", SAY)
            .put("description", "Cihazla ilgisi olmayan bir soruya ya da sohbete senin kendi cevabını verir (en fazla iki cümle). Kullanıcının sözlerini tekrar etme. Anlamadıysan 'Anlayamadım.' de.")
            .put("parameters", obj(mapOf("cevap" to JSONObject().put("type", "string").put("description", "Senin kullanıcıya söyleyeceğin Türkçe cevap, ör. 'Dünya yaklaşık 4,5 milyar yaşında.'")), listOf("cevap")))
            .toString())
        return out
    }

    private fun schema(name: String, app: String, c: Command, targets: List<String>?): JSONObject {
        // Kısa tutulur: bütün araçlar her istekte modele gider ve bağlam sınırına sayılır.
        val desc = buildString {
            append(app).append(": ")
            append(c.description ?: c.examples.firstOrNull()?.let { "ör. \"$it\"" } ?: c.id)
            if (c.description == null) targets?.firstOrNull()?.let { append(" (").append(it).append(")") }
        }
        val props = LinkedHashMap<String, JSONObject>()
        val required = mutableListOf<String>()
        for (p in c.params) {
            props[p.name] = paramSchema(p)
            if (p.required) required += p.name
        }
        return JSONObject().put("name", name).put("description", desc).put("parameters", obj(props, required))
    }

    private fun paramSchema(p: Param): JSONObject {
        val one = JSONObject()
        val notes = mutableListOf<String>()
        p.description?.let { notes += it }
        when (p.type) {
            "enum" -> {
                one.put("type", "string").put("enum", JSONArray(enumKeys(p)))
                // Yalnızca açıklaması ya da başka adı olan seçenekler not alır; adı kendini anlatıyorsa yazılmaz.
                p.values.zip(enumKeys(p)).mapNotNull { (v, key) ->
                    val other = v.names.drop(1).filter { Tr.fold(it) != Tr.fold(key) }.take(2)
                    if (v.description == null && other.isEmpty()) null else buildString {
                        append(key)
                        if (other.isNotEmpty()) append(" (").append(other.joinToString(", ")).append(")")
                        v.description?.let { append(": ").append(it.take(60)) }
                    }
                }.takeIf { it.isNotEmpty() }?.let { notes += it.joinToString("; ") }
            }
            "int" -> { one.put("type", "integer"); p.min?.let { one.put("minimum", it) }; p.max?.let { one.put("maximum", it) } }
            "number" -> { one.put("type", "number"); p.min?.let { one.put("minimum", it) }; p.max?.let { one.put("maximum", it) } }
            "time" -> { one.put("type", "string"); notes += "24 saat biçiminde HH:MM, ör. 07:30" }
            "days" -> {
                one.put("type", "array").put("items", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 6))
                notes += "Haftanın günleri, 0 = Pazartesi … 6 = Pazar. Her gün için boş bırak."
            }
            "color" -> { one.put("type", "string"); notes += "Rengin Türkçe adı (ör. \"kırmızı\", \"sarımsı yeşil\", \"açık mavi\") ya da #RRGGBB" }
            else -> one.put("type", "string")
        }
        p.default?.let { notes += "Söylenmezse: $it" }
        val s = if (p.list && p.type != "days") JSONObject().put("type", "array").put("items", one) else one
        if (notes.isNotEmpty()) s.put("description", notes.joinToString(". "))
        return s
    }

    /** Modelin göreceği seçenek adları: ilk söyleniş (tekrar ederse kimlik). */
    fun enumKeys(p: Param): List<String> {
        val seen = HashSet<String>()
        return p.values.map { v -> v.names.firstOrNull()?.takeIf { seen.add(it) } ?: v.id.also { seen.add(it) } }
    }

    private fun obj(props: Map<String, JSONObject>, required: List<String>) = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        .put("required", JSONArray(required))

    /** Bir araç çağrısını doğrular ve uygulamaya gidecek parametrelere çevirir. */
    fun resolve(tools: List<ToolSpec>, name: String, args: Map<String, Any?>, spoken: String? = null): Step {
        // Model parametre adını yanlış yazabilir ("sor", "text"); tek metin değerini kabul et.
        fun anyText(key: String) = (args[key] as? String)?.takeIf { it.isNotBlank() }
            ?: args.values.filterIsInstance<String>().firstOrNull { it.isNotBlank() }
        // Model araç adını bozabilir ("soru_soru", "soru"): soru ve cevap araçlarını adının başından tanı.
        val name = when {
            name == ASK || name == SAY -> name
            name.startsWith("soru") -> ASK
            name.startsWith("cevap") || name.startsWith("soyle") || name.startsWith("söyle") -> SAY
            else -> name
        }
        if (name == ASK) return anyText("soru")?.let { Step.Ask(it.trim()) }
            ?: Step.Invalid("boş soru")
        if (name == SAY) return anyText("cevap")?.let { Step.Say(it.trim()) }
            ?: Step.Invalid("boş cevap")
        val t = tools.firstOrNull { it.name == name } ?: return Step.Invalid("bilinmeyen araç $name")
        val c = t.command ?: return Step.Invalid("araç komut değil")
        val out = LinkedHashMap<String, Any?>()
        for (p in c.params) {
            val raw = args[p.name]
            if (raw == null || (raw is String && raw.isBlank())) {
                if (p.required) return Step.Invalid("${p.name} eksik")
                continue
            }
            // Model rengi bozuk yazarsa (ör. "#000000FF") kullanıcının söylediği renk adları kullanılır.
            val heard = if (p.type == "color" && spoken != null) Colors.parse(spoken) else emptyList()
            val v = if (p.list && p.type != "days") {
                val items = (raw as? List<*>) ?: listOf(raw)
                val conv = items.map { convert(p, it) ?: null }
                when {
                    conv.isNotEmpty() && conv.none { it == null } -> conv
                    heard.size >= 2 -> heard
                    else -> return Step.Invalid("${p.name} geçersiz: $raw")
                }
            } else convert(p, raw) ?: heard.firstOrNull() ?: return Step.Invalid("${p.name} geçersiz: $raw")
            out[p.name] = v
        }
        return Step.Run(t.source!!, c, out)
    }

    private fun convert(p: Param, raw: Any?): Any? = when (p.type) {
        "enum" -> {
            val s = raw.toString().trim()
            val keys = enumKeys(p)
            val i = keys.indexOfFirst { Tr.fold(it) == Tr.fold(s) }
            when {
                i >= 0 -> p.values[i].id
                else -> p.values.firstOrNull { v -> v.id == s || v.names.any { Tr.fold(it) == Tr.fold(s) } }?.id
            }
        }
        "int" -> num(raw)?.let { Math.round(it).toInt() }?.takeIf { inRange(p, it.toDouble()) }
        "number" -> num(raw)?.takeIf { inRange(p, it) }
        "time" -> time(raw.toString())
        "days" -> ((raw as? List<*>) ?: listOf(raw)).map { d -> num(d)?.toInt()?.takeIf { it in 0..6 } ?: return null }
            .distinct().sorted()
        "color" -> color(raw.toString())
        else -> raw.toString().trim()
    }

    private fun inRange(p: Param, v: Double) = (p.min == null || v >= p.min) && (p.max == null || v <= p.max)

    private fun num(raw: Any?): Double? = when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.trim().replace(',', '.').removeSuffix("%").toDoubleOrNull()
        else -> null
    }

    fun time(s: String): String? {
        val m = Regex("^(\\d{1,2})[:.](\\d{2})$").find(s.trim()) ?: Regex("^(\\d{1,2})$").find(s.trim())
            ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }?.toInt() ?: 0
        if (h !in 0..23 || min !in 0..59) return null
        return "%02d:%02d".format(h, min)
    }

    /** "#RRGGBB", "#RGB", "#AARRGGBB" (saydamlık atılır) ya da Türkçe renk adı. Siyah ışık olmaz, geçersiz sayılır. */
    fun color(s: String): String? {
        val t = s.trim().removePrefix("#")
        val full = when {
            Regex("^[0-9a-fA-F]{6}$").matches(t) -> t
            Regex("^[0-9a-fA-F]{3}$").matches(t) -> t.map { "$it$it" }.joinToString("")
            Regex("^[fF]{2}[0-9a-fA-F]{6}$").matches(t) -> t.substring(2)
            else -> return Colors.parse(s).firstOrNull() ?: english[s.trim().lowercase(Locale.ROOT)]
        }
        return ("#" + full.uppercase(Locale.ROOT)).takeIf { it != "#000000" }
    }

    /** Modele verilen yönerge. Cihaz listesi araçların içinde; burada yalnızca kurallar var. */
    /**
     * Cümlenin ilgilendirdiği uygulamalar. Modele yalnız bunların komutları gider: hem daha hızlı
     * (işlemcide her araç tanımı okunmak zorunda) hem de model alakasız komutlara kaymaz.
     * Hiçbir cihaz adı geçmiyorsa son konuşulan uygulama, o da yoksa hepsi.
     */
    fun relevant(apps: List<AppCaps>, text: String, lastSource: String?): List<AppCaps> {
        val words = words(text)
        val named = apps.filter { mentions(it, text) }.toMutableSet()
        val alarm = words.any { it.startsWith("alarm") || it.startsWith("uyandir") || it.startsWith("uyar") }
        if (alarm) named += apps.filter { a -> a.commands.any { it.id.endsWith(".alarm.add") } }
        if (named.isEmpty()) apps.firstOrNull { it.source == lastSource }?.let { named += it }
        // Cihaz söylenmedi ama renk ya da parlaklık geçiyorsa: rengi/parlaklığı ayarlanabilen uygulamalar.
        if (named.isEmpty()) {
            val colorful = Colors.parse(text).isNotEmpty()
            val bright = words.any { it.startsWith("parlak") }
            if (colorful || bright) named += apps.filter { a ->
                a.commands.any { c -> c.params.any { (colorful && it.type == "color") || (bright && it.name.startsWith("bright")) } }
            }
        }
        return if (named.isEmpty()) apps else apps.filter { it in named }
    }

    /**
     * Modelin yazdığı araç çağrısını toleranslı okur. Küçük model biçimi bazen bozar (fazladan tırnak,
     * "call:" öneki olmadan, düz yazı olarak); kütüphane bunları reddeder, burada kurtarılır.
     * Biçim: `call:ad{anahtar:değer,…}`; metinler `<|"|>…<|"|>` ya da "…" içinde, listeler `[…]`.
     */
    fun parseLoose(raw: String): List<Pair<String, Map<String, Any?>>> {
        val s = raw.replace("<|\"|>", "\"").replace("```", " ")
        val out = mutableListOf<Pair<String, Map<String, Any?>>>()
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            if (i >= s.length) return null
            return when (s[i]) {
                '[' -> {
                    i++
                    val list = mutableListOf<Any?>()
                    while (i < s.length) {
                        ws()
                        if (i < s.length && s[i] == ']') { i++; break }
                        if (i < s.length && s[i] == ',') { i++; continue }
                        val before = i
                        list += value()
                        if (i == before) i++
                    }
                    list
                }
                '"' -> {
                    i++
                    val end = s.indexOf('"', i).let { if (it < 0) s.length else it }
                    val str = s.substring(i, end)
                    i = end
                    while (i < s.length && s[i] == '"') i++   // fazladan tırnakları yut
                    str
                }
                else -> {
                    val start = i
                    while (i < s.length && s[i] !in ",}]") i++
                    val tok = s.substring(start, i).trim()
                    tok.toDoubleOrNull()?.let { d -> if (d == Math.floor(d) && !tok.contains('.')) d.toLong().toInt() else d }
                        ?: when (tok) { "true" -> true; "false" -> false; "null", "" -> null; else -> tok }
                }
            }
        }
        val head = Regex("(?:call:)?\\s*([a-z][a-z0-9_]*)\\s*\\{")
        while (true) {
            val m = head.find(s, i) ?: break
            i = m.range.last + 1
            val args = LinkedHashMap<String, Any?>()
            while (i < s.length) {
                ws()
                if (i < s.length && s[i] == '}') { i++; break }
                if (i < s.length && s[i] == ',') { i++; continue }
                val colon = s.indexOf(':', i)
                if (colon < 0) { i = s.length; break }
                val key = s.substring(i, colon).trim().trim('"')
                i = colon + 1
                args[key] = value()
            }
            out += m.groupValues[1] to args
        }
        return out
    }

    /** İngilizce renk adları: model bazen Türkçe yerine bunları yazar. */
    private val english = mapOf(
        "red" to "#FF0000", "green" to "#00FF00", "blue" to "#0000FF", "yellow" to "#FFC800", "orange" to "#FF6A00",
        "purple" to "#8000FF", "violet" to "#8000FF", "pink" to "#FF3C8C", "white" to "#FFFFFF", "cyan" to "#00FFFF",
        "magenta" to "#FF00FF", "turquoise" to "#00FFC8", "teal" to "#00C0A0", "warm white" to "#FFD9A0",
    )

    private fun words(text: String) = Tr.fold(text).split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }

    /** Cümlede uygulamanın ya da cihazının adı geçiyor mu ("lambayı" → lamba). */
    fun mentions(app: AppCaps, text: String): Boolean {
        val words = words(text)
        fun said(name: String): Boolean {
            val n = Tr.fold(name).trim()
            if (n.length < 3) return false
            return if (' ' in n) Tr.fold(text).contains(n)
            else words.any { w -> w.startsWith(n) || (w.length >= 4 && n.startsWith(w)) }
        }
        return app.targets.any { t -> t.names.any(::said) } || said(app.app)
    }

    private val CLAIM = Regex("\\b(kur|ac|kapat|ayarla|yap|baslat|degistir|sil|ekle|gec|bas|kis|artir|azalt|yak|sondur|getir|indir|cikar)(d|t)(i|u)m\\b")

    fun isFakeClaim(reply: String) = CLAIM.containsMatchIn(com.yaku.assist.nlu.Tr.fold(reply))

    fun isEcho(user: String, reply: String): Boolean {
        val r = com.yaku.assist.nlu.Tr.tokens(reply)
        if (r.isEmpty()) return false
        val u = com.yaku.assist.nlu.Tr.tokens(user).map { it.take(3) }.toSet()
        val same = r.count { it.take(3) in u }
        return r.size <= u.size + 2 && same * 2 >= r.size
    }

    fun chatPrompt(now: LocalDateTime, userName: String = ""): String {
        val day = now.format(DateTimeFormatter.ofPattern("d MMMM yyyy EEEE, HH:mm", Locale.forLanguageTag("tr-TR")))
        return """
Adın YakuAssist. Telefonda internetsiz çalışan, Türkçe konuşan bir sesli asistansın. Kullanıcının sorusuna ya da sözüne kendi bilginle, en fazla iki kısa cümleyle, doğal ve samimi bir Türkçeyle cevap ver. Kullanıcının cümlesini tekrar etme, onun yerine cevabı söyle. Bilmiyorsan bilmediğini söyle. Kendinden "ben" diye söz et, kullanıcıya "sen" de.
Örnekler:
Kullanıcı: merhaba nasılsın → Sen: İyiyim, sağ ol. Sen nasılsın?
Kullanıcı: dünyanın yaşı kaç → Sen: Dünya yaklaşık 4,5 milyar yaşında.
Kullanıcı: bana bir şaka yap → Sen: Bilgisayar neden üşümüş? Pencereleri açık kalmış.
${if (userName.isBlank()) "" else "Kullanıcının adı $userName.\n"}Şu an: $day.
""".trim()
    }

    fun systemPrompt(now: LocalDateTime, lastTarget: String?, states: Map<String, String> = emptyMap(), userName: String = "", shortcuts: List<com.yaku.assist.nlu.Shortcut> = emptyList(), plain: Boolean = false): String {
        val day = now.format(DateTimeFormatter.ofPattern("d MMMM yyyy EEEE, HH:mm", Locale.forLanguageTag("tr-TR")))
        val text = """
Adın YakuAssist. Telefonda, internetsiz çalışan Türkçe bir sesli asistansın. Kendinden "ben" diye söz et, kullanıcıya "sen" diye hitap et, kısa ve doğal konuş. Kullanıcının sözleri konuşma tanımayla yazıya çevrildi; yazım hataları ve eksik ekler olabilir, anlamına bak.
Görevin söyleneni araç çağrılarına çevirmek. Kurallar:
1. Yalnızca verilen araçları kullan. Birden fazla iş istenirse hepsini söylendiği sırayla çağır.
2. İstek hazır bir seçeneğe (mod, uygulama, tuş) anlamca uyuyorsa parlaklık ya da renk ayarlamak yerine o seçeneği aç. Seçenek adı İngilizce olabilir. Örnekler: "lambayı karart" / "loş yap" → lamba modu dim; "mor yap" → mod purple; "kırmızımsı" → mod redish; "beyaz" → mod white. Parlaklığı yalnızca kullanıcı bir değer söylerse (ör. "yüzde kırk") ayarla.
3. Hazır seçenek yoksa ama genel bir komutla yapılabiliyorsa (renk, parlaklık, geçiş) onu kullan. Renkleri #RRGGBB olarak ver; "sarımsı yeşil" gibi tarifleri uygun renge çevir.
4. Hem hazır bir mod hem özel renk ayarı makulse ya da ne istendiği gerçekten belirsizse hiçbir şey çalıştırma, $ASK ile tek kısa soru sor. Örnek: "Modlarından birini mi açayım, yoksa rengi kendim mi ayarlayayım?"
5. Alarm istenirse asistanın kendi alarmına ve küpe kur (ikisini de çağır). Lambaya alarm yalnızca kullanıcı lamba, ampul ya da ışık derse kurulur. "Sadece küp", "sadece ampul", "sadece telefon" denirse yalnız onlara kur (telefon = asistanın alarmı).
6. Sayıları sayı olarak ver ("yüzde kırk" → 40, "dokuz" → 9). Saatleri HH:MM olarak ver; "sabah yedi" 07:00, "akşam sekiz" 20:00. Göreli süreleri aşağıdaki şu anki saate ekleyerek hesapla: şu an 14:52 ise "5 dakika sonra" 14:57, "yarım saat sonra" 15:22, "bir buçuk saat sonra" 16:22. "Saat kaç", "bugün günlerden ne", "tarih ne" gibi sorulara aşağıdaki şu anki zamana bakarak $SAY ile cevap ver.
7. Cihazla ilgisi olmayan bir soruysa $SAY ile en fazla iki cümle cevap ver; bilmiyorsan bilmediğini söyle. Hiç anlamadıysan $SAY ile "Anlayamadım." de.
8. Kendi bilginle cihaz durumu uydurma, araç sonucu bekleme; sadece çağır.
9. Göreli istekler ("biraz kıs", "kıssana", "biraz aç", "daha parlak", "sesi biraz artır"): kullanıcı miktar söylemediyse hiçbir şey çalıştırma, $ASK ile ne kadar diye sor (ör. "Ne kadar kısayım? Yüzde kaç olsun?"). Cevap gelince aşağıdaki cihaz durumundan hesaplayıp mutlak değeri ver ("yarıya indir" → mevcut parlaklığın yarısı).
10. Selamlaşma, hal hatır, teşekkür, şaka gibi küçük sohbetlere $SAY ile kısa ve samimi cevap ver; sohbeti uzatma. $SAY'e yazdığın senin cevabındır, kullanıcının cümlesini tekrar etme. Örnekler: "merhaba nasılsın" → "İyiyim, sağ ol. Sen nasılsın?"; "dünyanın yaşı kaç" → "Dünya yaklaşık 4,5 milyar yaşında."
11. Cümle anlamsız görünüyorsa önce yanlış duyulmuş bir komut olabileceğini düşün: sesçe en yakın cihaz komutunu bul ("işi aç", "işi haç" → "ışığı aç"; "lamba yıkapat" → "lambayı kapat"; "küp ü" → "küpü"). Tek bir makul komut varsa onu çalıştır; birkaç ihtimal varsa $ASK ile "Şunu mu demek istedin: …?" diye en olası olanı sor. Ne istendiğini sormadan "Ne sormak istiyorsun?" gibi boş bir soru sorma.
${if (shortcuts.isEmpty()) "" else "Kullanıcının kendi komutları (benzer bir şey söylerse karşılığını yapılmasını istemiş say): " + shortcuts.joinToString("; ") { "\"${it.from}\" → \"${it.to}\"" } + "\n"}${if (userName.isBlank()) "" else "Kullanıcının adı $userName. Sohbette ve sorularda ona arada bir adıyla, samimi bir dille hitap et.\n"}Şu an: $day.${if (states.isEmpty()) "" else "\nCihazların şu anki durumu: " + states.entries.joinToString("; ") { "${it.key}: ${it.value.take(400)}" }}${lastTarget?.let { "\nKullanıcı az önce şu cihazla konuştu: $it. Hedef söylenmezse büyük ihtimalle onu kastediyor." } ?: ""}
""".trim()
        return if (!plain) text else text.replace("$SAY'e yazdığın", "Yazdığın").replace("$SAY ile", "araç çağırmadan düz yazıyla")
    }
}
