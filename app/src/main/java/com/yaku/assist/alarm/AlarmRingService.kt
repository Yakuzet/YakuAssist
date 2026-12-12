package com.yaku.assist.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.yaku.assist.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** Alarmı çalar: ayarlarda açılanlara göre ses, titreşim ve bildirim; bildirimde "Kapat" ve "5 dk ertele". 10 dakikada kendiliğinden susar. */
class AlarmRingService : Service() {
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())
    private var label: String? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> { stopSelf(); return START_NOT_STICKY }
            SNOOZE -> { Alarms(this).snooze(SNOOZE_MIN, label); stopSelf(); return START_NOT_STICKY }
        }
        label = intent?.getStringExtra("label")
        val clock = intent?.getStringExtra("clock") ?: ""
        startForeground(ID, notification(clock), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (ringtone == null) start()
        ringing.value = true
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ stopSelf() }, AUTO_STOP_MS)
        return START_NOT_STICKY
    }

    private fun start() {
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        // Ses yalnızca kullanıcı ayarlardan açtıysa çalar; yoksa titreşim ve bildirim yeter.
        if (com.yaku.assist.Prefs(this).alarmSound) ringtone = RingtoneManager.getRingtone(this, uri)?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            isLooping = true
            play()
        }
        if (com.yaku.assist.Prefs(this).alarmVibrate) vibrator = getSystemService(VibratorManager::class.java).defaultVibrator.also { v ->
            val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0)
            if (android.os.Build.VERSION.SDK_INT >= 33) v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            else @Suppress("DEPRECATION") v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        ringtone?.stop(); ringtone = null
        vibrator?.cancel(); vibrator = null
        ringing.value = false
        super.onDestroy()
    }

    private fun notification(clock: String): Notification {
        // Android, çalışan bir hizmet için bildirim ister. Bildirim kapalıysa en sessiz kanal kullanılır:
        // ekranda belirmez, yalnızca bildirim çekmecesinde durur.
        val nm = getSystemService(NotificationManager::class.java)
        val loud = com.yaku.assist.Prefs(this).alarmNotify
        val channel = if (loud) CHANNEL else CHANNEL_QUIET
        if (loud) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Alarmlar", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) })
        else nm.createNotificationChannel(NotificationChannel(CHANNEL_QUIET, "Alarmlar (sessiz)", NotificationManager.IMPORTANCE_MIN).apply { setSound(null, null); enableVibration(false) })
        fun action(a: String, req: Int) = PendingIntent.getService(this, req, Intent(this, AlarmRingService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Alarm $clock")
            .setContentText(label ?: "Kapatmak için dokunun ya da \"alarmı kapat\" deyin.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "Kapat", action(STOP, 1)).build())
            .addAction(Notification.Action.Builder(null, "$SNOOZE_MIN dk ertele", action(SNOOZE, 2)).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "alarm"
        private const val CHANNEL_QUIET = "alarm_quiet"
        private const val ID = 7301
        private const val STOP = "stop"
        private const val SNOOZE = "snooze"
        const val SNOOZE_MIN = 5
        private const val AUTO_STOP_MS = 10 * 60_000L
        val ringing = MutableStateFlow(false)

        fun stop(ctx: Context) { if (ringing.value) ctx.startService(Intent(ctx, AlarmRingService::class.java).setAction(STOP)) }
        fun snooze(ctx: Context) { if (ringing.value) ctx.startService(Intent(ctx, AlarmRingService::class.java).setAction(SNOOZE)) }
    }
}
