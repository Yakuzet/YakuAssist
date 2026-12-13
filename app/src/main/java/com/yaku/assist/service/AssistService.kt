package com.yaku.assist.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.yaku.assist.AssistState
import com.yaku.assist.AssistState.Phase
import com.yaku.assist.Prefs
import com.yaku.assist.R
import com.yaku.assist.YakuApp
import com.yaku.assist.ui.MainActivity
import com.yaku.assist.voice.Feedback
import com.yaku.assist.voice.Listener
import com.yaku.assist.voice.Models
import com.yaku.assist.voice.Speaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model

/** Mikrofon tipinde ön plan hizmeti: ekran kapalıyken de uyandırma kelimesini dinler.
 *  Android 14+ bu hizmetin uygulama ekranı açıkken başlatılmasını ister; bu yüzden telefon yeniden
 *  başlayınca asistanı uygulamadan bir kez açmak gerekir. */
class AssistService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var model: Model? = null
    private var listener: Listener? = null
    private var speaker: Speaker? = null
    private var feedback: Feedback? = null
    private var device: com.yaku.assist.voice.DeviceRecognizer? = null
    /** Şu an işlenen komut (düşünme + çalıştırma + sesli cevap); iptal edilebilir. */
    @Volatile private var work: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var prefs: Prefs

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == ACTION_CANCEL) {
            if (listener == null) { stopSelf(); return START_NOT_STICKY }
            cancelAll(); return START_STICKY
        }
        if (intent?.action == ACTION_LISTEN) {
            // Ana ekrandaki görsele dokununca: uyandırma kelimesi beklemeden dinle.
            if (listener == null) { stopSelf(); return START_NOT_STICKY }
            if (AssistState.state.value.phase == Phase.WAITING) { onWake(); listener?.listenNow() }
            return START_STICKY
        }
        prefs = Prefs(this)
        channel()
        try {
            startForeground(NOTIF_ID, notification("Hazırlanıyor…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Arka plandan başlatılırsa Android mikrofon hizmetine izin vermez.
            Log.w(TAG, "ön plan hizmeti başlatılamadı", e)
            AssistState.state.value = AssistState.S(Phase.ERROR, "Asistanı uygulamadan başlatın.")
            stopSelf(); return START_NOT_STICKY
        }
        if (listener == null) start()
        return START_STICKY
    }

    private fun start() {
        set(Phase.LOADING, "Hazırlanıyor…")
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YakuAssist:listen").apply { acquire() }
        feedback = Feedback(this)
        speaker = Speaker(this, prefs.ttsEngine)
        scope.launch {
            try {
                if (!Models.isInstalled(this@AssistService)) {
                    set(Phase.ERROR, "Konuşma modeli yok. Ayarlardan modeli kurun."); return@launch
                }
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val m = Model(Models.dir(this@AssistService).absolutePath).also { model = it }
                val assistant = YakuApp.of(this@AssistService).assistant
                assistant.refresh()

                val wake = prefs.wakeWords
                val missing = wake.filter { !com.yaku.assist.voice.VoskWords.has(m, com.yaku.assist.nlu.Tr.lower(it)) }
                if (missing.isNotEmpty()) {
                    set(Phase.ERROR, "\"${missing.joinToString(" ")}\" modelin sözlüğünde yok. Başka bir uyandırma kelimesi seçin.")
                    return@launch
                }
                // Dil modeli kuruluysa serbest konuşma ("karartsana") tanınabilsin diye sözlük sınırlanmaz.
                val vocab = if (prefs.restrictVocabulary && !assistant.brain.isInstalled()) {
                    com.yaku.assist.Vocabulary.build(assistant.caps, assistant.lexicon, wake)
                        .filter { com.yaku.assist.voice.VoskWords.has(m, it) }
                        .takeIf { it.size >= 30 }
                } else null

                device = if (prefs.recognizer == "device" && com.yaku.assist.voice.DeviceRecognizer.available(this@AssistService))
                    com.yaku.assist.voice.DeviceRecognizer(this@AssistService) else null
                Log.d(TAG, "komut tanıma: ${if (device != null) "cihaz içi tanıyıcı (Vosk yalnızca uyandırma kelimesi)" else "Vosk"}")
                listener = Listener(
                    model = m,
                    wakeWords = wake,
                    vocabulary = vocab,
                    onWake = ::onWake,
                    onCommand = ::onCommand,
                    onError = { msg -> set(Phase.ERROR, msg) },
                    device = device,
                ).also { it.onPartial = { p -> AssistState.partial.value = p }; it.start() }
                waiting()
            } catch (e: Exception) {
                Log.e(TAG, "başlatılamadı", e)
                set(Phase.ERROR, "Başlatılamadı: ${e.message}")
            }
        }
    }

    private fun waiting() = set(Phase.WAITING, "\"${prefs.wakeWord}\" demenizi bekliyor")

    private fun onWake() {
        feedback?.wake()
        AssistState.partial.value = ""
        set(Phase.LISTENING, "Dinliyor…")
        val assistant = YakuApp.of(this@AssistService).assistant
        assistant.brain.warmUp()
        scope.launch { runCatching { assistant.refreshIfStale() } }
    }

    /** Kullanıcı "durdur" dedi ya da dokundu: dinlemeyi, düşünmeyi ve konuşmayı keser. */
    private fun cancelAll() {
        val phase = AssistState.state.value.phase
        YakuApp.of(this).assistant.endSeries()
        speaker?.stop()
        val job = work
        if (job != null && job.isActive) {
            Log.d(TAG, "kullanıcı iptal etti")
            job.cancel()          // finally bloğu dinlemeyi yeniden açar
        } else if (phase == Phase.LISTENING) {
            listener?.cancelListening()
            AssistState.partial.value = ""
            waiting()
        }
    }

    private fun seriesListening() {
        set(Phase.LISTENING, "Seri komut modu: dinliyor…")
        listener?.listenNow()
    }

    private fun onCommand(text: String) {
        val assistant = YakuApp.of(this@AssistService).assistant
        val problem = listener?.problem
        if (text.isBlank() && assistant.series) {
            AssistState.partial.value = ""
            if (assistant.seriesActive()) {
                if (problem != null) Log.d(TAG, "seri komut modu: $problem")
                seriesListening()
                return
            }
            work = scope.launch {
                try {
                    AssistState.say(false, SERIES_TIMEOUT_SPEECH)
                    speaker?.say(SERIES_TIMEOUT_SPEECH)
                } finally { work = null; listener?.resumeListening(); waiting() }
            }
            return
        }
        if (text.isBlank() && problem != null) {
            AssistState.partial.value = ""
            work = scope.launch {
                try {
                    AssistState.say(false, problem)
                    feedback?.failure()
                    speaker?.say(problem)
                } finally { work = null; listener?.resumeListening(); waiting() }
            }
            return
        }
        if (text.isBlank()) {
            val spoke = listener?.spoke == true
            Log.d(TAG, "uyandırmadan sonra komut duyulmadı${if (spoke) "" else " (hiç konuşulmadı, büyük ihtimalle yanlış uyanma)"}")
            AssistState.partial.value = ""
            if (spoke) feedback?.failure()
            listener?.resumeListening(); waiting()
            return
        }
        // Kayıt bitti, düşünmeye geçiliyor: kısa bir ses.
        // Tanıyıcı kapanırken sesleri kısıyor: "duydum" sesi o kapandıktan hemen sonra çalar.
        if (text.isNotBlank()) scope.launch { kotlinx.coroutines.delay(HEARD_SOUND_DELAY_MS); feedback?.thinking() }
        set(Phase.WORKING, "Düşünüyor…")
        AssistState.partial.value = ""
        AssistState.lastHeard.value = text
        work = scope.launch {
            var followUp = false
            var series = false
            var interim: kotlinx.coroutines.Job? = null
            val queue = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val talker = scope.launch { for (s in queue) speaker?.say(s) }
            var liveId: Long? = null
            try {
                var userShown = false
                val reply = withTimeoutOrNull(TOTAL_MS) {
                    assistant.handle(text, prefs.wakeWords, progress = { note ->
                        // Ara cümle: iş sürerken söylenir, iş beklemez.
                        if (!userShown) { userShown = true; AssistState.say(true, assistant.stripWake(text, prefs.wakeWords)) }
                        AssistState.say(false, note)
                        set(Phase.WORKING, note)
                        interim = scope.launch { speaker?.say(note) }
                    }, stream = { sentence ->
                        if (!userShown) { userShown = true; AssistState.say(true, assistant.stripWake(text, prefs.wakeWords)) }
                        queue.trySend(sentence)
                    }, live = { shown ->
                        if (!userShown) { userShown = true; AssistState.say(true, assistant.stripWake(text, prefs.wakeWords)) }
                        liveId = AssistState.put(liveId, shown)
                    })
                } ?: com.yaku.assist.Reply("Bu çok uzun sürdü, bıraktım. Bir daha dener misin?", true, false, null)
                interim?.join()
                queue.close()
                talker.join()
                followUp = reply.followUp && !reply.end
                Log.d(TAG, "komut: \"$text\" → \"${reply.speech ?: ""}\" (${reply.via}${if (reply.ok) "" else ", olmadı"}${if (reply.series) ", seri mod" else ""})")
                series = followUp && reply.series
                AssistState.lastReply.value = reply.speech ?: ""
                if (reply.speech != null && !userShown) AssistState.say(true, assistant.stripWake(text, prefs.wakeWords))
                reply.speech?.let { s -> if (liveId != null) AssistState.put(liveId, s) else AssistState.say(false, s) }
                if (reply.understood && !series) {
                    if (reply.ok) feedback?.success() else feedback?.failure()
                }
                reply.toSpeak?.takeIf { it.isNotBlank() }?.let { s ->
                    val spoken = speaker?.say(s) ?: false
                    if (!spoken) { if (!reply.understood) feedback?.failure() }
                }
            } catch (e: CancellationException) {
                followUp = false
                series = false
                assistant.endSeries()
                interim?.cancel()
                talker.cancel()
                AssistState.say(false, "İptal edildi.")
            } catch (e: Exception) {
                Log.e(TAG, "komut işlenemedi", e)
            } finally {
                queue.close()
                work = null
                if (series) {
                    seriesListening()
                } else if (followUp) {
                    feedback?.wake()
                    set(Phase.LISTENING, "Cevabınızı dinliyor…")
                    listener?.listenNow()
                } else {
                    listener?.resumeListening()
                    waiting()
                }
            }
        }
    }

    private fun set(phase: Phase, text: String) {
        AssistState.state.value = AssistState.S(phase, text)
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text))
    }

    private fun channel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Asistan durumu", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, AssistService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("YakuAssist")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Durdur", stop).build())
            .build()
    }

    override fun onDestroy() {
        listener?.shutdown()
        runCatching { listener?.join(1_000) }
        listener = null
        device?.release()
        model?.close()
        speaker?.shutdown()
        feedback?.release()
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
        AssistState.state.value = AssistState.S(Phase.STOPPED, "Kapalı")
        super.onDestroy()
    }

    companion object {
        private const val HEARD_SOUND_DELAY_MS = 300L
        private const val SERIES_TIMEOUT_SPEECH = "Bir süredir komut gelmedi, seri komut modunu kapattım."
        private const val TAG = "YakuAssist"
        private const val CHANNEL = "status"
        private const val NOTIF_ID = 1
        const val ACTION_STOP = "com.yaku.assist.STOP"
        const val ACTION_LISTEN = "com.yaku.assist.LISTEN"
        const val ACTION_CANCEL = "com.yaku.assist.CANCEL"
        /** Bir komutun (düşünme, cihaza gönderme, sesli cevap) en uzun süresi. */
        private const val TOTAL_MS = 120_000L

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, AssistService::class.java))
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, AssistService::class.java))
        /** Çalışan asistanı uyandırma kelimesi olmadan dinlemeye geçirir. */
        fun listenNow(ctx: Context) { ctx.startService(Intent(ctx, AssistService::class.java).setAction(ACTION_LISTEN)) }
        /** Dinlemeyi, düşünmeyi ya da konuşmayı keser. */
        fun cancel(ctx: Context) { runCatching { ctx.startService(Intent(ctx, AssistService::class.java).setAction(ACTION_CANCEL)) } }
    }
}
