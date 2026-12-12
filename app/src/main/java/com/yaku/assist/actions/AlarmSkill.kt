package com.yaku.assist.actions

import android.content.Context
import com.yaku.assist.alarm.AlarmRingService
import com.yaku.assist.alarm.AlarmTime
import com.yaku.assist.alarm.Alarms
import com.yaku.assist.nlu.AppCaps
import com.yaku.assist.nlu.Command
import com.yaku.assist.nlu.Param
import com.yaku.assist.nlu.Target
import java.time.LocalDate

/** Asistanın kendi alarmı (telefonun saat uygulamasına dokunmaz). */
class AlarmSkill(private val ctx: Context) : Skill {
    override val source = "alarm"
    private val alarms by lazy { Alarms(ctx) }

    private val add = Command(
        id = "assistant.alarm.add", target = "alarm",
        verbs = listOf("kur", "ekle", "ayarla", "koy"),
        params = listOf(
            Param("time", "time", required = true),
            Param("days", "days", required = false),
            Param("label", "text", required = false, description = "Alarmın adı, söylendiyse"),
        ),
        examples = listOf("yedide alarm kur", "hafta içi 6:45 alarm kur"),
        description = "Asistanın kendi alarmını kurar; telefonda asistan çalar.",
    )
    private val stop = Command(
        id = "assistant.alarm.stop", target = "alarm",
        verbs = listOf("kapat", "sustur", "durdur", "sus"),
        examples = listOf("alarmı kapat", "alarmı sustur"),
        description = "Şu an çalan asistan alarmını susturur.",
    )
    private val snooze = Command(
        id = "assistant.alarm.snooze", target = "alarm",
        verbs = listOf("ertele"),
        examples = listOf("alarmı ertele"),
        description = "Çalan alarmı ${AlarmRingService.SNOOZE_MIN} dakika erteler.",
    )
    private val remove = Command(
        id = "assistant.alarm.remove", target = "alarm",
        verbs = listOf("sil", "kaldır", "iptal"),
        params = listOf(Param("time", "time", required = false, description = "Silinecek alarmın saati")),
        examples = listOf("yedi alarmını sil", "alarmı iptal et"),
        description = "Asistanın kurulu bir alarmını siler.",
    )
    private val list = Command(
        id = "assistant.alarm.list", target = "alarm",
        verbs = listOf("listele", "say", "neler", "hangi"),
        examples = listOf("alarmlarım neler", "hangi alarmlar kurulu"),
        description = "Kurulu alarmları söyler.",
    )

    private val caps = AppCaps(source, "Asistan alarmı",
        listOf(Target("alarm", listOf("alarm", "alarmı", "alarmını", "alarmlar", "alarmları", "alarmlarım",
            "telefon", "telefona", "telefonda", "telefonum", "telefonuma"))),
        listOf(add, stop, snooze, remove, list))

    override suspend fun describe() = caps

    override fun action(commandId: String): Action? {
        val cmd = caps.commands.firstOrNull { it.id == commandId } ?: return null
        return object : Action {
            override val name = cmd.id
            override val aliases = cmd.examples
            override suspend fun execute(params: Map<String, Any?>): ActionResult = when (cmd) {
                add -> {
                    val (h, m) = parse(params["time"]) ?: return ActionResult.fail("Alarm saati anlaşılamadı.")
                    @Suppress("UNCHECKED_CAST") val days = (params["days"] as? List<Int>).orEmpty()
                    val (_, at) = alarms.add(h, m, days, params["label"] as? String)
                    val whenSaid = when {
                        days.isNotEmpty() -> AlarmTime.days(days) + " "
                        at.toLocalDate() == LocalDate.now() -> "bugün "
                        else -> "yarın "
                    }
                    ActionResult.ok("Alarm ${whenSaid}saat ${AlarmTime.spoken(h, m)} için kuruldu.")
                }
                stop -> if (AlarmRingService.ringing.value) { AlarmRingService.stop(ctx); ActionResult.ok("Alarm kapatıldı.") }
                    else ActionResult.ok("Çalan bir alarm yok.")
                snooze -> if (AlarmRingService.ringing.value) { AlarmRingService.snooze(ctx); ActionResult.ok("${AlarmRingService.SNOOZE_MIN} dakika erteledim.") }
                    else ActionResult.ok("Çalan bir alarm yok.")
                remove -> {
                    val all = alarms.all()
                    val t = parse(params["time"])
                    val hit = if (t != null) all.filter { it.hour == t.first && it.minute == t.second } else all.takeIf { it.size == 1 }.orEmpty()
                    when {
                        all.isEmpty() -> ActionResult.ok("Kurulu alarm yok.")
                        hit.isEmpty() && t == null -> ActionResult.fail("Hangi saatteki alarmı sileyim?")
                        hit.isEmpty() -> ActionResult.fail("O saatte kurulu alarm yok.")
                        else -> { hit.forEach { alarms.remove(it.id) }; ActionResult.ok("Saat ${AlarmTime.spoken(hit[0].hour, hit[0].minute)} alarmı silindi.") }
                    }
                }
                else -> {
                    val all = alarms.all()
                    if (all.isEmpty()) ActionResult.ok("Kurulu alarm yok.")
                    else ActionResult.ok("${all.size} alarm var: " + all.joinToString(", ") { "${AlarmTime.spoken(it.hour, it.minute)} ${AlarmTime.days(it.days)}" } + ".")
                }
            }
        }
    }

    private fun parse(v: Any?): Pair<Int, Int>? =
        (v as? String)?.split(":")?.takeIf { it.size == 2 }?.let { (h, m) -> h.toIntOrNull()?.let { hh -> m.toIntOrNull()?.let { hh to it } } }
}
