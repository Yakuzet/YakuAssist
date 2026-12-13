package com.yaku.assist.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import com.yaku.assist.nlu.Match
import com.yaku.assist.nlu.Tr
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Mikrofonu sürekli okuyan döngü.
 *
 * 1. Uyandırma: Vosk yalnızca uyandırma kelimesi ve "[unk]" (bilinmeyen) arasında seçim yapar. Küçük bir
 *    dilbilgisiyle çalıştığı için işlemciye yükü düşüktür; ses hiçbir yere gönderilmez.
 * 2. Kelime duyulunca son ~1,5 sn'lik ses tam tanıyıcıya verilir. Böylece "köle televizyonu aç" tek
 *    nefeste söylenince komutun başı kaybolmaz.
 * 3. Kullanıcı susunca (Vosk cümle sonunu kendisi algılar) ya da süre dolunca metin [onCommand]'a gider.
 *    Cevap okunurken mikrofon dinlenmez ([resumeListening] çağrılana kadar).
 */
class Listener(
    private val model: Model,
    private val wakeWords: List<String>,
    private val vocabulary: Collection<String>?,
    private val onWake: () -> Unit,
    private val onCommand: (String) -> Unit,
    private val onError: (String) -> Unit,
    /** Varsa komut cümlesini telefonun cihaz içi tanıyıcısı yazıya döker; Vosk o zaman yalnızca uyandırma kelimesini dinler. */
    private val device: DeviceRecognizer? = null,
) : Thread("YakuListener") {

    @Volatile private var running = true
    @Volatile private var paused = false
    @Volatile private var resetWake = false

    private val foldedWake = wakeWords.map { Tr.fold(it) }

    fun shutdown() { running = false; interrupt() }
    @Volatile private var startNow = false

    fun resumeListening() { resetWake = true; paused = false }
    /** Uyandırma kelimesi beklemeden hemen komut dinler (asistan soru sorduğunda). */
    fun listenNow() { startNow = true; paused = false }
    @Volatile private var abort = false
    /** Komut dinlemeyi bırakıp uyandırma kelimesini beklemeye döner (kullanıcı vazgeçti). */
    fun cancelListening() { abort = true; startNow = false; paused = false }

    @SuppressLint("MissingPermission")
    override fun run() {
        val bufSize = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), CHUNK * 4)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
        } catch (e: Exception) {
            onError("Mikrofon açılamadı: ${e.message}"); return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { onError("Mikrofon açılamadı."); rec.release(); return }

        val wakeGrammar = JSONArray(listOf(wakeWords.joinToString(" ") { Tr.lower(it) }) + distractors() + "[unk]").toString()
        val kws = Recognizer(model, RATE.toFloat(), wakeGrammar)
        // Telefonun tanıyıcısı varsa komut için Vosk tanıyıcısı hiç açılmaz.
        val cmd = when {
            device != null -> null
            vocabulary.isNullOrEmpty() -> Recognizer(model, RATE.toFloat())
            else -> Recognizer(model, RATE.toFloat(), JSONArray(vocabulary.toList() + "[unk]").toString())
        }

        val buf = ByteArray(CHUNK)
        val ring = Ring(RATE * 2 * 2) // 2 sn
        var listening = false
        var startedAt = 0L
        var session: DeviceRecognizer.Session? = null
        var heardSpeech = false; var audioEnded = false; var lastHeard = ""; var best = ""
        var lastLoud = 0L; var endedAt = 0L
        var wakeStreak = 0
        val levels = DoubleArray(LEVEL_CHUNKS)
        var levelPos = 0
        fun dropSession() { session?.let { device?.finish(it) }; session = null }
        fun beginCommand(pre: ByteArray?) {
            cmd?.reset()
            if (pre != null) cmd?.acceptWaveForm(pre, pre.size)
            problem = null
            session = device?.start()
            if (pre != null) session?.write(pre, pre.size)
            heardSpeech = false; audioEnded = false; lastHeard = ""; best = ""
            spoke = false
            listening = true
            startedAt = SystemClock.elapsedRealtime()
            lastLoud = startedAt
        }
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                if (paused) continue
                if (resetWake) { kws.reset(); ring.clear(); resetWake = false }
                if (abort) {
                    abort = false
                    dropSession(); listening = false; lastPartial = ""
                    kws.reset(); ring.clear(); cmd?.reset()
                }
                if (startNow) {
                    startNow = false
                    kws.reset(); ring.clear()
                    dropSession()
                    beginCommand(null)
                }

                if (!listening) {
                    ring.write(buf, n)
                    val level = rms(buf, n)
                    trackNoise(level)
                    levels[levelPos] = level; levelPos = (levelPos + 1) % levels.size
                    val end = kws.acceptWaveForm(buf, n)
                    val text = if (end) field(kws.result, "text") else field(kws.partialResult, "partial")
                    if (end && text.isNotBlank()) Log.d("YakuAssist", "uyandırma dinleyicisi: \"$text\"")
                    val woke = hasWake(text)
                    wakeStreak = if (woke) wakeStreak + 1 else 0
                    if (woke && (end || wakeStreak >= WAKE_STABLE_CHUNKS)) {
                        wakeStreak = 0
                        kws.reset()
                        val peak = levels.max()
                        val needed = maxOf(MIN_WAKE_RMS, noise * WAKE_OVER_NOISE)
                        if (peak < needed) {
                            Log.d("YakuAssist", "uyandırma yok sayıldı: ses çok kısık (${peak.toInt()} < ${needed.toInt()})")
                        } else {
                            Log.d("YakuAssist", "uyandı (ses ${peak.toInt()}, gürültü ${noise.toInt()})")
                            onWake()
                            dropSession()
                            beginCommand(ring.last(PREROLL_BYTES))
                        }
                    }
                } else if (device != null) {
                    // Telefonun tanıyıcısı: metin yalnızca ondan gelir, Vosk komut için hiç kullanılmaz.
                    val now = SystemClock.elapsedRealtime()
                    val elapsed = now - startedAt
                    val s = session ?: device.start()?.also { session = it }
                    s?.write(buf, n)
                    val level = rms(buf, n)
                    // Tanıyıcı anlık metni sonradan silebiliyor: duyulan son dolu metin saklanır.
                    if (!s?.partial.isNullOrBlank()) spoke = true
                    val live = s?.partial?.let { stripWake(Tr.lower(it)) }.orEmpty()
                    if (live.isNotBlank()) best = live
                    val part = best
                    if (part != lastPartial) { lastPartial = part; onPartial?.invoke(part) }
                    // Konuşma ancak uyandırma kelimesinden sonra kelime duyulunca başlamış sayılır ("köle" dedikten
                    // sonraki kısa duraklama cümle sonu sanılmasın).
                    if (part.isNotBlank() && part != lastHeard) { lastHeard = part; lastLoud = now; heardSpeech = true }
                    if (level > speechLevel()) lastLoud = now
                    // Konuşma bitti (bir süre sessizlik) ya da süre doldu: ses kesilir, tanıyıcı sonucu verir.
                    if (s != null && !audioEnded && ((heardSpeech && now - lastLoud > SILENCE_MS) || elapsed > MAX_COMMAND_MS)) {
                        s.endAudio(); audioEnded = true; endedAt = now
                    }
                    var finished: String? = null
                    when {
                        s == null -> { problem = "Telefonun konuşma tanıyıcısı açılamadı."; finished = "" }
                        s.result != null -> {
                            if (s.result!!.isNotBlank()) spoke = true
                            val heard = stripWake(Tr.lower(s.result!!))
                            when {
                                heard.isNotBlank() -> finished = heard
                                best.isNotBlank() -> finished = best
                                elapsed > WAIT_AFTER_WAKE_MS -> finished = ""
                                // Yalnızca uyandırma kelimesi söylendi: yeni oturumla dinlemeyi sürdür.
                                else -> { dropSession(); heardSpeech = false; audioEnded = false; lastHeard = ""; lastLoud = now }
                            }
                        }
                        // Tanıyıcı son sonucu boş verse de anlık metni doğruysa o kullanılır.
                        (s.error != null || (audioEnded && now - endedAt > RESULT_WAIT_MS)) && part.isNotBlank() -> {
                            Log.d("YakuAssist", "cihaz içi tanıyıcı son sonucu vermedi, anlık metin kullanılıyor")
                            finished = part
                        }
                        s.error != null -> {
                            val e = s.error!!
                            val nothing = e == android.speech.SpeechRecognizer.ERROR_NO_MATCH || e == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                            if (nothing && !heardSpeech && elapsed < WAIT_AFTER_WAKE_MS) {
                                // Henüz konuşulmadı: yeni oturumla beklemeye devam.
                                dropSession(); audioEnded = false
                            } else {
                                Log.w("YakuAssist", "cihaz içi tanıyıcı: ${DeviceRecognizer.describe(e)}")
                                problem = when {
                                    nothing && !heardSpeech -> null
                                    nothing -> "Anlayamadım, bir daha söyler misin?"
                                    else -> "Seni duyamadım (${DeviceRecognizer.describe(e)}). Bir daha söyler misin?"
                                }
                                finished = ""
                            }
                        }
                        audioEnded && now - endedAt > RESULT_WAIT_MS -> {
                            Log.w("YakuAssist", "cihaz içi tanıyıcı zamanında sonuç vermedi")
                            problem = "Seni duyamadım, bir daha söyler misin?"; finished = ""
                        }
                    }
                    if (finished != null) {
                        dropSession()
                        lastPartial = ""
                        listening = false
                        paused = true
                        ring.clear()
                        onCommand(finished)
                    }
                } else {
                    val end = cmd!!.acceptWaveForm(buf, n)
                    if (!end) {
                        val part = field(cmd.partialResult, "partial")
                        if (part != lastPartial) { lastPartial = part; onPartial?.invoke(stripWake(part)) }
                    }
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    var finished: String? = null
                    if (end) {
                        val text = field(cmd.result, "text")
                        // Yalnızca uyandırma kelimesi söylendiyse ve kişi devam edecekse beklemeyi sürdür.
                        if (stripWake(text).isNotBlank() || elapsed > WAIT_AFTER_WAKE_MS) finished = text
                    } else if (elapsed > MAX_COMMAND_MS) {
                        finished = field(cmd.finalResult, "text")
                    }
                    if (finished != null) {
                        lastPartial = ""
                        listening = false
                        paused = true
                        ring.clear()
                        onCommand(finished)
                    }
                }
            }
        } catch (e: Exception) {
            if (running) { Log.e("YakuAssist", "dinleme durdu", e); onError("Dinleme durdu: ${e.message}") }
        } finally {
            dropSession()
            runCatching { rec.stop() }
            rec.release()
            kws.close()
            cmd?.close()
        }
    }

    /** Son komutta tanıyıcının sorunu (kullanıcıya söylenir); sorun yoksa null. */
    @Volatile var problem: String? = null; private set
    @Volatile var spoke: Boolean = false; private set

    // Ortam gürültüsü: uyandırma beklenirken ölçülür; konuşma bunun belirgin üstündeki ses düzeyidir.
    private var noise = 300.0
    private fun trackNoise(level: Double) {
        noise = if (level < noise) noise * 0.9 + level * 0.1 else minOf(noise * 1.002, noise * 0.995 + level * 0.005)
    }
    private fun speechLevel() = maxOf(MIN_SPEECH_RMS, noise * 3)

    private fun rms(b: ByteArray, n: Int): Double {
        var sum = 0.0; var i = 0
        while (i + 1 < n) { val v = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toDouble(); sum += v * v; i += 2 }
        return if (n < 2) 0.0 else Math.sqrt(sum / (n / 2))
    }

    /** Konuşurken anlık metin (uyandırma kelimesi çıkarılmış). */
    @Volatile var onPartial: ((String) -> Unit)? = null
    private var lastPartial = ""

    private fun field(json: String, key: String): String = runCatching { JSONObject(json).optString(key) }.getOrDefault("")

    /** Sık geçen kelimeler: uyandırma dinleyicisi yalnızca "uyandırma kelimesi ya da bilinmeyen" arasında
     *  seçince benzer sesleri ("öyle", "gel") uyandırma sanıyor. Bu kelimeler o seslere gidecek yer olur.
     *  Uyandırma kelimelerine çok benzeyenler (tek harf farkı) katılmaz, gerçek uyanmayı çalmasınlar. */
    private fun distractors(): List<String> {
        val wake = foldedWake.toSet()
        // Uyandırma ifadesinin kelimeleri ve bitişik söylenişleri ("hey köle" → "heykole", "heyk", "kole").
        val joined = foldedWake.joinToString("")
        fun similar(k: String): Boolean {
            if (k in wake) return true
            if (wake.any { Tr.levenshtein(k, it) <= (if (it.length >= 4) 2 else 1) }) return true
            if (Tr.levenshtein(k, joined) <= maxOf(2, joined.length / 3)) return true
            // Ortak başlangıç ya da biri ötekinin içinde ("heykel" ~ "heykole").
            if (k.length >= 3 && (joined.contains(k) || k.commonPrefixWith(joined).length >= 4)) return true
            return false
        }
        return COMMON.split(" ").filter { it.isNotBlank() }.distinct().filter { w ->
            !similar(Tr.fold(w)) && VoskWords.has(model, w)
        }.also { Log.d("YakuAssist", "uyandırma dinleyicisine ${it.size} sık kelime eklendi") }
    }

    private fun hasWake(text: String): Boolean {
        if (text.isBlank()) return false
        val t = Tr.tokens(text)
        for (i in 0..t.size - foldedWake.size) {
            if (Match.phraseAt(t, i, foldedWake, verb = false) >= 0.9) return true
        }
        return false
    }

    /**
     * Uyandırma ifadesinin metindeki bitişi (kelime sırası). Tanıyıcı ifadeyi farklı bölebilir ya da biraz yanlış
     * yazabilir ("hey köle" → "heykele", "hey köle" → "köle"), bu yüzden birleşik yazılışlar karşılaştırılır:
     * baştaki birkaç kelimeden art arda gelenler birleştirilir, uyandırma ifadesine (ya da son kelimesine) yeterince
     * yakınsa oraya kadar her şey atılır.
     */
    private fun wakeEnd(keys: List<String>): Int? {
        val full = foldedWake.joinToString("")
        val last = foldedWake.last()
        fun near(s: String, w: String) = w.length >= 3 && Tr.levenshtein(s, w) <= maxOf(1, w.length / 3)
        for (i in 0 until minOf(keys.size, SEARCH_WORDS)) {
            var joined = ""
            for (j in i until minOf(keys.size, i + foldedWake.size + 1)) {
                joined += keys[j]
                if (near(joined, full) || (j == i && near(joined, last))) return j
            }
        }
        return null
    }

    /** Uyandırma kelimesini çıkarır. Baştaki kelime uyandırma kelimesine çok benziyorsa ("göle", "köleye") o da düşer. */
    private fun stripWake(text: String): String {
        // Kelimeler Türkçe harfleriyle korunur (model "ışığı" görsün); karşılaştırma katlanmış biçimle yapılır.
        val words = text.trim().split(Regex("\\s+")).filter { w -> Tr.tokens(w).isNotEmpty() }.toMutableList()
        fun key(w: String) = Tr.tokens(w).joinToString("")
        // Ses uyandırma ifadesinden biraz öncesiyle birlikte tanınır; ondan önce söylenenler komuta karışmasın.
        wakeEnd(words.map { key(it) })?.let { end -> repeat(end + 1) { words.removeAt(0) } }
        // Baştaki uyandırma parçaları da atılır: tanıyıcı ifadeyi yarım ya da bitişik duyabilir ("kö", "hey",
        // "heykel", "heykele"). Hangi uyandırma ifadesi seçilirse seçilsin aynı kural geçerli.
        var dropped = 0
        while (words.isNotEmpty() && dropped <= foldedWake.size && isWakePiece(key(words[0]))) { words.removeAt(0); dropped++ }
        return words.filterNot { word -> foldedWake.any { Match.word(key(word), it) >= 0.75 } }.joinToString(" ")
    }

    /** Kelime uyandırma ifadesinin bir parçası mı: bir uyandırma kelimesine ya da bitişik söylenişine benziyor,
     *  onun başı ya da sonu, ya da onunla başlıyor. */
    private fun isWakePiece(k: String): Boolean {
        if (k.isEmpty()) return false
        val joined = foldedWake.joinToString("")
        for (w in foldedWake + joined) {
            if (Tr.levenshtein(k, w) <= maxOf(1, w.length / 3)) return true
            if (k.length >= 2 && w.startsWith(k)) return true
            if (k.length in 1..3 && w.endsWith(k)) return true
            if (k.startsWith(w) && k.length - w.length <= 3) return true
        }
        return false
    }

    private class Ring(size: Int) {
        private val data = ByteArray(size)
        private var pos = 0
        private var filled = 0
        fun clear() { pos = 0; filled = 0 }
        fun write(src: ByteArray, n: Int) {
            for (i in 0 until n) { data[pos] = src[i]; pos = (pos + 1) % data.size }
            filled = minOf(data.size, filled + n)
        }
        fun last(n: Int): ByteArray {
            val k = minOf(n, filled) and 1.inv() // 16 bit örnek sınırında kal
            val out = ByteArray(k)
            var start = (pos - k + data.size) % data.size
            for (i in 0 until k) { out[i] = data[start]; start = (start + 1) % data.size }
            return out
        }
    }

    companion object {
        const val RATE = 16_000
        private const val CHUNK = 3_200          // 100 ms
        /** Uyandırma kelimesi algılanmadan önceki ses: kelimeyle algılanma arasında söylenen komut başı
         *  kaybolmasın, ama kelimeden önce söylenenler komuta karışmasın diye kısa. */
        /** Uyandırma ifadesinin aranacağı baştaki kelime sayısı. */
        private const val SEARCH_WORDS = 5
        /** Türkçede sık geçen kelimeler (bkz. distractors). */
        private const val COMMON = "bir bu şu o ve ile ama fakat çünkü gibi için kadar daha çok az en de da mi mı mu mü " +
            "ne neden nasıl nerede kim hangi evet hayır tamam peki öyle böyle şöyle iyi güzel kötü var yok olur olmaz " +
            "ben sen biz siz onlar bana sana beni seni benim senin bizim şimdi sonra önce bugün yarın dün akşam sabah gece " +
            "gel git gelen geldi gitti bak bakalım yap yapma yaptım yapıyor oldu olsun dur bekle hadi " +
            "teşekkürler teşekkür sağol merhaba selam günaydın iyi geceler hey hiç her hep bile artık zaten sadece belki " +
            "lütfen abi abla anne baba kardeş arkadaş ev oda kapı masa su çay kahve yemek para iş okul araba telefon " +
            "televizyon ışık lamba müzik ses film dizi oyun saat dakika saniye kaç tane biraz fazla çabuk yavaş " +
            "kalem yer yol " +
            "söyle söyledim dedim diyor istiyorum biliyorum bilmiyorum anladım anlamadım tamamdır olur mu"
        private const val PREROLL_BYTES = RATE * 2 * 9 / 10
        private const val WAKE_STABLE_CHUNKS = 3
        private const val LEVEL_CHUNKS = 15
        private const val MIN_WAKE_RMS = 250.0
        private const val WAKE_OVER_NOISE = 3.0
        private const val WAIT_AFTER_WAKE_MS = 6_000L
        private const val MAX_COMMAND_MS = 12_000L
        /** Konuşmadan sonra bu kadar sessizlik olunca cümle bitmiş sayılır. */
        private const val SILENCE_MS = 1_000L
        /** Ses kesildikten sonra tanıyıcının sonucu için bekleme süresi. */
        private const val RESULT_WAIT_MS = 4_000L
        private const val MIN_SPEECH_RMS = 700.0
    }
}
