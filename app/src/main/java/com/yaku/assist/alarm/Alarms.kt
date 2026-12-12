package com.yaku.assist.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.yaku.assist.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Asistanın kendi alarmları. Telefonun saat uygulamasına dokunmaz: alarmlar burada saklanır,
 * Android'in alarm saatine (setAlarmClock) kurulur ve asistan kendisi çalar.
 */
class Alarms(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("alarms", Context.MODE_PRIVATE)
    private val am = ctx.getSystemService(AlarmManager::class.java)

    @Synchronized fun all(): List<Alarm> = runCatching {
        val a = JSONArray(prefs.getString("list", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val d = o.optJSONArray("days") ?: JSONArray()
            Alarm(o.getInt("id"), o.getInt("h"), o.getInt("m"), (0 until d.length()).map { d.getInt(it) }, o.optString("label").ifBlank { null })
        }
    }.getOrDefault(emptyList()).sortedWith(compareBy({ it.hour }, { it.minute }))

    @Synchronized private fun save(list: List<Alarm>) {
        val a = JSONArray()
        for (x in list) a.put(JSONObject().put("id", x.id).put("h", x.hour).put("m", x.minute).put("days", JSONArray(x.days)).put("label", x.label ?: ""))
        prefs.edit().putString("list", a.toString()).apply()
        changes.value++
    }

    @Synchronized fun add(hour: Int, minute: Int, days: List<Int>, label: String?): Pair<Alarm, LocalDateTime> {
        val list = all()
        // Aynı saat ve günlerde zaten varsa yenisini eklemez.
        list.firstOrNull { it.hour == hour && it.minute == minute && it.days.sorted() == days.sorted() }?.let { return it to schedule(it) }
        val a = Alarm((list.maxOfOrNull { it.id } ?: 0) + 1, hour, minute, days.distinct().sorted(), label)
        save(list + a)
        return a to schedule(a)
    }

    @Synchronized fun remove(id: Int) {
        am.cancel(fire(id))
        save(all().filterNot { it.id == id })
    }

    fun snooze(minutes: Int, label: String?) {
        val t = LocalDateTime.now().plusMinutes(minutes.toLong())
        add(t.hour, t.minute, emptyList(), label ?: "Ertelenen alarm")
    }

    /** Çaldıktan sonra: tek seferlikse silinir, tekrarlıysa bir sonrakine kurulur. */
    @Synchronized fun fired(id: Int): Alarm? {
        val a = all().firstOrNull { it.id == id } ?: return null
        if (a.days.isEmpty()) save(all().filterNot { it.id == id }) else schedule(a)
        return a
    }

    fun rescheduleAll() { all().forEach { schedule(it) } }

    private fun schedule(a: Alarm): LocalDateTime {
        val at = AlarmTime.next(LocalDateTime.now(), a.hour, a.minute, a.days)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val show = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        am.setAlarmClock(AlarmManager.AlarmClockInfo(ms, show), fire(a.id))
        Log.d("YakuAssist", "alarm ${a.id} kuruldu: $at")
        return at
    }

    private fun fire(id: Int) = PendingIntent.getBroadcast(
        ctx, id, Intent(ctx, AlarmReceiver::class.java).setAction(AlarmReceiver.FIRE).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        /** Arayüz alarmlar değişince yenilensin diye. */
        val changes = MutableStateFlow(0)
    }
}
