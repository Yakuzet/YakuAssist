package com.yaku.assist.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.LinkedBlockingQueue

/**
 * Telefonun cihaz içi konuşma tanıyıcısı (Android 13+). createOnDeviceSpeechRecognizer yalnızca telefonda çalışan
 * tanıyıcıyı kullanır; ses buluta gitmez. Mikrofonu asistan okumaya devam eder ve sesi tanıyıcıya bir boru ile verir
 * (EXTRA_AUDIO_SOURCE). Böylece uyandırma kelimesinden hemen sonra söylenenler kaybolmaz ve mikrofon için yarışılmaz.
 *
 * SpeechRecognizer yalnızca ana iş parçacığından kullanılabilir; bütün çağrılar oraya gönderilir.
 */
class DeviceRecognizer(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())

    /** Tek bir komut dinleme oturumu. Ses [write] ile verilir; sonuç [result] ya da [error] olarak gelir. */
    class Session internal constructor(private val read: ParcelFileDescriptor, write: ParcelFileDescriptor) {
        @Volatile var partial = ""; internal set
        @Volatile var result: String? = null; internal set
        @Volatile var error: Int? = null; internal set
        @Volatile private var ended = false
        /** Bu oturumun bağlantısı (yalnızca ana iş parçacığında kullanılır). */
        internal var recognizer: SpeechRecognizer? = null
        @Volatile internal var segments = ""
        private val queue = LinkedBlockingQueue<ByteArray>()
        private val out = ParcelFileDescriptor.AutoCloseOutputStream(write)

        // Boru dolarsa yazma bloklar; mikrofon döngüsü beklemesin diye ayrı bir iş parçacığı yazar.
        private val writer = Thread({
            try {
                while (true) {
                    val b = queue.take()
                    if (b.isEmpty()) break
                    out.write(b)
                }
            } catch (_: Exception) {
            } finally { runCatching { out.close() } }
        }, "YakuDeviceAudio").apply { isDaemon = true; start() }

        fun write(b: ByteArray, n: Int) { if (!ended) queue.offer(b.copyOf(n)) }

        /** Ses bitti: tanıyıcı elindekini sonuçlandırır. */
        fun endAudio() { if (!ended) { ended = true; queue.offer(ByteArray(0)) } }

        @Volatile internal var closed = false; private set
        internal fun close() { closed = true; endAudio(); runCatching { read.close() } }
    }

    fun start(): Session? {
        if (!available(ctx)) return null
        val (read, write) = ParcelFileDescriptor.createPipe()
        val s = Session(read, write)
        val intent = intent().apply {
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Listener.RATE)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        // Tanıyıcı açılırken diğer sesleri kısıyor: uyanma sesi duyulsun diye biraz sonra başlar (ses kuyrukta bekler).
        main.postDelayed({ if (!s.closed) open(s, intent, retried = false) }, START_DELAY_MS)
        return s
    }

    /** Her oturum kendi bağlantısını açar; oturum bitince kapatılır. Eski bağlantıyı yeni oturumun hemen önünde
     *  kapatmak tanıyıcı hizmetini de kapatıp yeni bağlantıyı koparıyordu (hata 11). */
    private fun open(s: Session, intent: Intent, retried: Boolean) {
        try {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            s.recognizer = r
            r.setRecognitionListener(listener(s, intent, retried))
            r.startListening(intent)
        } catch (e: Exception) {
            Log.w(TAG, "cihaz içi tanıyıcı başlatılamadı", e)
            s.error = -1; lastError.value = "Başlatılamadı: ${e.message}"
        }
    }

    /** Oturumu bırakır (sonuç geldiyse ya da kullanıcı vazgeçtiyse) ve bağlantısını kapatır. */
    fun finish(s: Session) {
        val wasDone = s.result != null || s.error != null
        s.close()
        main.post {
            val r = s.recognizer ?: return@post
            s.recognizer = null
            if (!wasDone) runCatching { r.cancel() }
            runCatching { r.destroy() }
        }
    }

    fun release() {}

    private fun listener(s: Session, intent: Intent, retried: Boolean) = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) { Log.d(TAG, "tanıyıcı olay: $eventType") }
        override fun onSegmentResults(segmentResults: Bundle) {
            val t = first(segmentResults)
            Log.d(TAG, "tanıyıcı bölüm: \"$t\"")
            t?.takeIf { it.isNotBlank() }?.let { s.partial = listOfNotNull(s.segments.takeIf { x -> x.isNotBlank() }, it).joinToString(" ").also { j -> s.segments = j } }
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val t = first(partialResults)
            Log.d(TAG, "tanıyıcı anlık: \"$t\"")
            t?.takeIf { it.isNotBlank() }?.let { s.partial = it }
        }
        override fun onResults(results: Bundle?) {
            Log.d(TAG, "tanıyıcı sonuç: \"${first(results)}\"")
            s.result = first(results) ?: ""
            lastError.value = null
        }
        override fun onError(error: Int) {
            // Hizmet koptuysa aynı sesle bir kez daha bağlan (boruda bekleyen ses kaybolmaz).
            if (!retried && s.recognizer != null && (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED || error == SpeechRecognizer.ERROR_SERVER)) {
                Log.w(TAG, "cihaz içi tanıyıcı koptu ($error), yeniden bağlanılıyor")
                runCatching { s.recognizer?.destroy() }
                open(s, intent, retried = true)
                return
            }
            Log.w(TAG, "cihaz içi tanıyıcı hata verdi: $error (${describe(error)})")
            s.error = error
            if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT &&
                error != SpeechRecognizer.ERROR_CLIENT) lastError.value = describe(error)
        }
    }

    private fun first(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()

    companion object {
        private const val TAG = "YakuAssist"
        const val LANGUAGE = "tr-TR"
        /** Uyanma sesinin süresi kadar: tanıyıcı açılırken sesi kısmasın. */
        private const val START_DELAY_MS = 350L

        /** Son oturumun hatası (ayarlarda gösterilir); düzgün çalışınca null. */
        val lastError = MutableStateFlow<String?>(null)

        fun available(ctx: Context) =
            Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)

        private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

        fun describe(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Tanıyıcı Türkçeyi desteklemiyor"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Türkçe çevrimdışı paket kurulu değil"
            SpeechRecognizer.ERROR_AUDIO -> "Ses okunamadı"
            SpeechRecognizer.ERROR_NO_MATCH -> "Bir şey anlaşılmadı"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Konuşma duyulmadı"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Tanıyıcı meşgul"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofon izni yok"
            SpeechRecognizer.ERROR_CLIENT -> "İstemci hatası"
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Tanıyıcı hizmeti koptu"
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Çok fazla istek"
            else -> "Hata $code"
        }

        /** Türkçe çevrimdışı paketin durumu: "kurulu", "iniyor", "indirilebilir", "yok" ya da tanıyıcı yoksa null. */
        suspend fun turkishStatus(ctx: Context): String? {
            if (!available(ctx)) return null
            val res = CompletableDeferred<String>()
            val main = Handler(Looper.getMainLooper())
            var r: SpeechRecognizer? = null
            main.post {
                try {
                    r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                    r!!.checkRecognitionSupport(intent(), { it.run() }, object : RecognitionSupportCallback {
                        override fun onSupportResult(s: RecognitionSupport) {
                            fun has(l: List<String>) = l.any { it.startsWith("tr", ignoreCase = true) }
                            res.complete(when {
                                has(s.installedOnDeviceLanguages) -> "kurulu"
                                has(s.pendingOnDeviceLanguages) -> "iniyor"
                                has(s.supportedOnDeviceLanguages) -> "indirilebilir"
                                else -> "yok"
                            })
                        }
                        override fun onError(error: Int) { res.complete("bilinmiyor (${describe(error)})") }
                    })
                } catch (e: Exception) { res.complete("bilinmiyor (${e.message})") }
            }
            val out = withTimeoutOrNull(5_000) { res.await() } ?: "bilinmiyor"
            main.post { runCatching { r?.destroy() } }
            return out
        }

        /** Türkçe çevrimdışı paketin indirilmesini ister (indirmeyi telefonun tanıyıcısı yapar; ses gönderilmez). */
        fun downloadTurkish(ctx: Context) {
            if (!available(ctx)) return
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                    r.triggerModelDownload(intent())
                    Handler(Looper.getMainLooper()).postDelayed({ runCatching { r.destroy() } }, 10_000)
                }.onFailure { Log.w(TAG, "Türkçe paket indirilemedi", it) }
            }
        }
    }
}
