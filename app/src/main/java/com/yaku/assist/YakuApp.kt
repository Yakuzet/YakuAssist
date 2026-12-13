package com.yaku.assist

import android.app.Application
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

class YakuApp : Application() {
    val assistant by lazy { Assistant(this) }

    override fun onCreate() {
        super.onCreate()
        com.yaku.assist.backup.Backup.watch(this)
    }

    companion object {
        fun of(ctx: Context) = ctx.applicationContext as YakuApp
    }
}

/** Ayarlar. API anahtarı ya da cihaz adresi yok: onları her uygulama kendisi saklar. */
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    var wakeWord: String
        get() = p.getString("wake", DEFAULT_WAKE) ?: DEFAULT_WAKE
        set(v) = p.edit().putString("wake", v.trim()).apply()

    /** Konuşma tanımayı uygulamaların kelimeleriyle sınırla (daha az yanlış tanıma). */
    var restrictVocabulary: Boolean
        get() = p.getBoolean("restrict", true)
        set(v) = p.edit().putBoolean("restrict", v).apply()

    var ttsEngine: String?
        get() = p.getString("tts", null)
        set(v) = p.edit().putString("tts", v).apply()

    /** Asistanın kullanıcıya hitap ederken kullandığı ad; boşsa adsız konuşur. */
    var userName: String
        get() = p.getString("userName", "") ?: ""
        set(v) = p.edit().putString("userName", v.trim()).apply()

    /** Asistan alarmı telefonda ne yapsın. Hepsi varsayılan kapalı; kullanıcı ayarlardan açar. */
    var alarmSound: Boolean
        get() = p.getBoolean("alarmSound", false)
        set(v) = p.edit().putBoolean("alarmSound", v).apply()
    var alarmVibrate: Boolean
        get() = p.getBoolean("alarmVibrate", false)
        set(v) = p.edit().putBoolean("alarmVibrate", v).apply()
    var alarmNotify: Boolean
        get() = p.getBoolean("alarmNotify", false)
        set(v) = p.edit().putBoolean("alarmNotify", v).apply()

    /** Dil modelinin çalıştığı yer: "cpu" (varsayılan, güvenilir) ya da "gpu" (daha hızlı, ilk yükleme uzun). */
    var setupDone: Boolean
        get() = p.getBoolean("setupDone", false)
        set(v) = p.edit().putBoolean("setupDone", v).apply()
    var theme: String?
        get() = p.getString("theme", null)
        set(v) = p.edit().putString("theme", v).apply()
    var brainModel: String?
        get() = p.getString("brainModel", null)
        set(v) = p.edit().putString("brainModel", v).apply()
    var streamSpeech: Boolean
        get() = p.getBoolean("streamSpeech", true)
        set(v) = p.edit().putBoolean("streamSpeech", v).apply()
    var brainIdleMin: Int
        get() = p.getInt("brainIdleMin", 5)
        set(v) = p.edit().putInt("brainIdleMin", v).apply()
    var brainBackend: String
        get() = p.getString("brainBackend", "cpu") ?: "cpu"
        set(v) = p.edit().putString("brainBackend", v).apply()

    /** Asistan seslerinin (uyanma, düşünme, onay) düzeyi, yüzde. */
    var soundVolume: Int
        // En az %10: sürgü kaydırırken yanlışlıkla sıfıra çekilip sesler kaybolmasın (eski 0 değeri varsayılana döner).
        get() = p.getInt("soundVolume", 90).let { if (it <= 0) 90 else it.coerceIn(MIN_SOUND, 100) }
        set(v) = p.edit().putInt("soundVolume", v.coerceIn(MIN_SOUND, 100)).apply()

    /** Komut cümlesini kim yazıya döksün: "device" (telefonun cihaz içi tanıyıcısı) ya da "vosk". */
    var recognizer: String
        get() = p.getString("recognizer", "device") ?: "device"
        set(v) = p.edit().putString("recognizer", v).apply()

    /** Kullanıcının kendi komutları (bkz. [com.yaku.assist.nlu.Shortcuts]). */
    var shortcuts: List<com.yaku.assist.nlu.Shortcut>
        get() = com.yaku.assist.nlu.Shortcuts.parse(p.getString("shortcuts", null))
        set(v) = p.edit().putString("shortcuts", com.yaku.assist.nlu.Shortcuts.toJson(v)).apply()

    val wakeWords: List<String> get() = wakeWord.split(Regex("\\s+")).filter { it.isNotBlank() }

    companion object {
        const val DEFAULT_WAKE = "köle"
        const val MIN_SOUND = 10
    }
}

/** Servisin durumu (bildirim ve ana ekran için). */
object AssistState {
    enum class Phase { STOPPED, LOADING, WAITING, LISTENING, WORKING, ERROR }
    data class S(val phase: Phase = Phase.STOPPED, val text: String = "Kapalı")

    val state = MutableStateFlow(S())
    val lastHeard = MutableStateFlow("")
    val lastReply = MutableStateFlow("")
    /** Kullanıcı konuşurken anlık yazıya dökülen metin (ana ekranda görselin altında). */
    val partial = MutableStateFlow("")
    /** Asistan konuşuyor mu; konuşurken her kelimede artan sayaç (görsel kelimelerle birlikte atar). */
    val speaking = MutableStateFlow(false)
    val speechBeat = MutableStateFlow(0L)

    data class Msg(val id: Long, val fromUser: Boolean, val text: String)
    private val nextId = java.util.concurrent.atomic.AtomicLong()
    /** Konuşma geçmişi, en yeni sonda (en çok 60). */
    val history = MutableStateFlow<List<Msg>>(emptyList())
    fun say(fromUser: Boolean, text: String) {
        if (text.isBlank()) return
        history.value = (history.value + Msg(nextId.incrementAndGet(), fromUser, text.trim())).takeLast(60)
    }
    @Synchronized fun put(id: Long?, text: String): Long? {
        if (text.isBlank()) return id
        val list = history.value
        if (id != null && list.any { it.id == id }) {
            history.value = list.map { if (it.id == id) it.copy(text = text.trim()) else it }
            return id
        }
        val m = Msg(nextId.incrementAndGet(), false, text.trim())
        history.value = (list + m).takeLast(60)
        return m.id
    }
}
