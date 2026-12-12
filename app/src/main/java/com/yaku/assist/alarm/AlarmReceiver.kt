package com.yaku.assist.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Alarm vakti gelince çalar; telefon yeniden başlayınca ya da saat değişince alarmları yeniden kurar. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val alarms = Alarms(ctx)
        when (intent.action) {
            FIRE -> {
                val a = alarms.fired(intent.getIntExtra("id", -1)) ?: return
                // Ses, titreşim ve bildirimin hepsi kapalıysa telefonda hiçbir şey olmaz (küp yine kendi alarmını çalar).
                val p = com.yaku.assist.Prefs(ctx)
                if (!p.alarmSound && !p.alarmVibrate && !p.alarmNotify) return
                ctx.startForegroundService(Intent(ctx, AlarmRingService::class.java)
                    .putExtra("label", a.label).putExtra("clock", a.clock))
            }
            else -> alarms.rescheduleAll()
        }
    }

    companion object { const val FIRE = "com.yaku.assist.ALARM_FIRE" }
}
