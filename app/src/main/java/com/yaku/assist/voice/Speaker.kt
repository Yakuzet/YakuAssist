package com.yaku.assist.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.yaku.assist.nlu.Tr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** Sesli cevap: Android'in kendi TextToSpeech motoru (Samsung ya da Google), çevrimdışı Türkçe sesiyle.
 *  engine boşsa telefonun varsayılan motoru kullanılır. */
class Speaker(ctx: Context, engine: String?) {
    private val ready = CompletableDeferred<Boolean>()
    @Volatile var problem: String? = null; private set
    private val pending = HashMap<String, CompletableDeferred<Unit>>()

    private val tts: TextToSpeech = run {
        val listener = TextToSpeech.OnInitListener { status -> onInit(status) }
        if (engine.isNullOrBlank()) TextToSpeech(ctx.applicationContext, listener)
        else TextToSpeech(ctx.applicationContext, listener, engine)
    }

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            problem = "Ses motoru başlatılamadı."; ready.complete(false); return
        }
        val r = tts.setLanguage(Tr.LOCALE)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            problem = "Ses motorunda Türkçe ses yok. Ayarlardan Türkçe ses verisini kurun."
            ready.complete(false); return
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { com.yaku.assist.AssistState.speaking.value = true }
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { com.yaku.assist.AssistState.speechBeat.value++ }
            override fun onDone(id: String) { finish(id) }
            override fun onStop(id: String, interrupted: Boolean) { finish(id) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { finish(id) }
            override fun onError(id: String, errorCode: Int) { finish(id) }
        })
        ready.complete(true)
    }

    private fun finish(id: String) {
        com.yaku.assist.AssistState.speaking.value = false
        synchronized(pending) { pending.remove(id) }?.complete(Unit)
    }

    val engines: List<TextToSpeech.EngineInfo> get() = tts.engines

    /** Konuşma bitene kadar bekler (en çok 20 sn). Türkçe ses yoksa false döner. */
    suspend fun say(text: String): Boolean {
        if (withTimeoutOrNull(5_000) { ready.await() } != true) return false
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        synchronized(pending) { pending[id] = done }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            finish(id); return false
        }
        withTimeoutOrNull(20_000) { done.await() }
        return true
    }

    /** Konuşmayı yarıda keser; bekleyen [say] hemen döner. */
    fun stop() {
        runCatching { tts.stop() }
        val all = synchronized(pending) { pending.values.toList().also { pending.clear() } }
        all.forEach { it.complete(Unit) }
        com.yaku.assist.AssistState.speaking.value = false
    }

    fun shutdown() { tts.stop(); tts.shutdown() }
}

/**
 * Asistanın kendi sesleri ve titreşimi. Sesler dosyadan değil, burada üretilir:
 * uyanınca derin, tok bir vuruş; kayıt bitip düşünmeye geçerken kısa bir süzülme; anlayınca iki notalı
 * yumuşak bir onay; olmayınca alçalan iki nota. Ses düzeyi ayarlardan (Prefs.soundVolume) her çalışta okunur.
 */
class Feedback(private val ctx: Context) {
    private val prefs = com.yaku.assist.Prefs(ctx)
    private val wakeSound = Sound(Synth.wake())
    private val thinkSound = Sound(Synth.thinking())
    private val okSound = Sound(Synth.confirm())
    private val failSound = Sound(Synth.deny())

    private fun gain() = prefs.soundVolume / 100f

    fun wake() = wakeSound.play(gain())
    fun thinking() = thinkSound.play(gain())
    fun success() { okSound.play(gain()); vibrate(longArrayOf(0, 30)) }
    fun failure() { failSound.play(gain()); vibrate(longArrayOf(0, 60, 80, 60)) }

    private fun vibrate(pattern: LongArray) {
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        v.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }

    fun release() { wakeSound.release(); thinkSound.release(); okSound.release(); failSound.release() }

    /** Belleğe bir kez yüklenip tekrar tekrar çalınan kısa ses. */
    private class Sound(pcm: ShortArray) {
        private val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    // Sesli cevapla aynı ses kanalı: telefonun medya sesine uyar (bildirim sesi kısıkken de duyulur).
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(Synth.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build().also { it.write(pcm, 0, pcm.size) }
        }.getOrNull()

        // Dalga zaten tam seviyede; daha yüksek duyulsun diye Android'in ses yükselticisi (sınırlayıcılı) eklenir.
        private val boost = track?.let { t ->
            runCatching { android.media.audiofx.LoudnessEnhancer(t.audioSessionId).apply { setTargetGain(BOOST_MB); enabled = true } }.getOrNull()
        }

        fun play(gain: Float) {
            val t = track ?: return
            if (gain <= 0f) return
            runCatching {
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
                t.setVolume(gain.coerceIn(0f, 1f))
                t.reloadStaticData()
                t.play()
            }
        }

        fun release() { runCatching { boost?.release() }; runCatching { track?.release() } }

        companion object {
            /** +10 dB ≈ 3 kat. */
            const val BOOST_MB = 1000
        }
    }
}

/** Kısa arayüz seslerini üreten küçük sentezleyici (saf hesap, Android'e bağlı değil). */
object Synth {
    const val RATE = 44_100

    /** Bir nota: frekans (başlangıç → bitiş), süre, ses düzeyi ve sönüm hızı. */
    private fun tone(out: FloatArray, atMs: Int, ms: Int, f0: Double, f1: Double, amp: Double, decay: Double, attackMs: Double = 4.0) {
        val start = atMs * RATE / 1000
        val n = ms * RATE / 1000
        var phase = 0.0
        for (i in 0 until n) {
            if (start + i >= out.size) break
            val t = i.toDouble() / n
            val f = f0 + (f1 - f0) * (1 - Math.exp(-5 * t))
            phase += 2 * Math.PI * f / RATE
            val attack = Math.min(1.0, i / (attackMs * RATE / 1000))
            val env = attack * Math.exp(-decay * t) * (1 - t * t * t)
            out[start + i] += (Math.sin(phase) * amp * env).toFloat()
        }
    }

    /** Sesi üretir ve tepe noktasını [PEAK]'e yükseltir; böylece her ses tam yükseklikte, düzey ayardan gelir. */
    private fun render(ms: Int, build: (FloatArray) -> Unit): ShortArray {
        val buf = FloatArray(ms * RATE / 1000)
        build(buf)
        val peak = buf.maxOfOrNull { Math.abs(it) } ?: 0f
        val k = if (peak > 0f) PEAK / peak else 1f
        return ShortArray(buf.size) { i -> ((buf[i] * k).coerceIn(-1f, 1f) * 32767).toInt().toShort() }
    }
    private const val PEAK = 0.95f

    /** Uyanma: pes ve tok bir vuruş (frekansı hızla düşen kalın ses) üstüne çok hafif bir parıltı. */
    fun wake(): ShortArray = render(260) { b ->
        tone(b, 0, 240, 190.0, 82.0, 0.85, 4.5, attackMs = 2.0)
        tone(b, 0, 120, 380.0, 164.0, 0.22, 7.0, attackMs = 2.0)
        tone(b, 6, 140, 1320.0, 1320.0, 0.06, 6.0)
    }

    /** Kayıt bitti, düşünüyor: yukarı süzülen yumuşak bir "fıss" ve üstünde iki küçük parıltı. */
    fun thinking(): ShortArray = render(300) { b ->
        tone(b, 0, 260, 330.0, 620.0, 0.55, 3.5, attackMs = 18.0)
        tone(b, 0, 260, 660.0, 1240.0, 0.16, 4.5, attackMs = 18.0)
        tone(b, 120, 170, 1568.0, 1568.0, 0.10, 6.0)
        tone(b, 175, 120, 2093.0, 2093.0, 0.07, 6.0)
    }

    /** Onay: yükselen iki yumuşak nota (mi → si). */
    fun confirm(): ShortArray = render(420) { b ->
        tone(b, 0, 220, 659.3, 659.3, 0.32, 5.0); tone(b, 0, 220, 1318.5, 1318.5, 0.07, 7.0)
        tone(b, 95, 320, 987.8, 987.8, 0.34, 4.5); tone(b, 95, 320, 1975.5, 1975.5, 0.06, 7.0)
    }

    /** Olmadı: alçalan iki pes nota. */
    fun deny(): ShortArray = render(420) { b ->
        tone(b, 0, 200, 311.1, 311.1, 0.34, 5.0)
        tone(b, 110, 300, 233.1, 233.1, 0.36, 4.5)
    }
}
