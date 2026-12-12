package com.yaku.assist.alarm

import java.time.LocalDateTime

/** Asistanın kendi alarmı. days: 0 = Pazartesi … 6 = Pazar; boşsa bir kez çalar. */
data class Alarm(val id: Int, val hour: Int, val minute: Int, val days: List<Int> = emptyList(), val label: String? = null) {
    val clock get() = "%02d:%02d".format(hour, minute)
}

object AlarmTime {
    /** Alarmın bir sonraki çalma anı (şu andan sonra). */
    fun next(now: LocalDateTime, hour: Int, minute: Int, days: List<Int>): LocalDateTime {
        var t = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!t.isAfter(now)) t = t.plusDays(1)
        if (days.isEmpty()) return t
        while ((t.dayOfWeek.value - 1) !in days) t = t.plusDays(1)
        return t
    }

    /** Konuşma için: "7", "7 30". */
    fun spoken(hour: Int, minute: Int) = if (minute == 0) "$hour" else "$hour ${"%02d".format(minute)}"

    private val dayNames = listOf("pazartesi", "salı", "çarşamba", "perşembe", "cuma", "cumartesi", "pazar")
    fun days(days: List<Int>): String = when (days.sorted()) {
        emptyList<Int>() -> "bir kez"
        (0..6).toList() -> "her gün"
        (0..4).toList() -> "hafta içi"
        listOf(5, 6) -> "hafta sonu"
        else -> days.sorted().joinToString(", ") { dayNames[it] }
    }
}
