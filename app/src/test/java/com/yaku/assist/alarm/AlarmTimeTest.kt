package com.yaku.assist.alarm

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class AlarmTimeTest {
    // 12 Aralık 2026 cumartesi, 18:00
    private val now = LocalDateTime.of(2026, 12, 12, 18, 0)

    @Test fun laterToday() = assertEquals(LocalDateTime.of(2026, 12, 12, 20, 0), AlarmTime.next(now, 20, 0, emptyList()))
    @Test fun tomorrow() = assertEquals(LocalDateTime.of(2026, 12, 13, 7, 0), AlarmTime.next(now, 7, 0, emptyList()))
    @Test fun exactlyNowIsTomorrow() = assertEquals(LocalDateTime.of(2026, 12, 13, 18, 0), AlarmTime.next(now, 18, 0, emptyList()))
    @Test fun weekdaysSkipWeekend() = assertEquals(LocalDateTime.of(2026, 12, 14, 7, 0), AlarmTime.next(now, 7, 0, (0..4).toList()))
    @Test fun saturdayLaterToday() = assertEquals(LocalDateTime.of(2026, 12, 12, 21, 0), AlarmTime.next(now, 21, 0, listOf(5)))
    @Test fun dayNames() {
        assertEquals("hafta içi", AlarmTime.days(listOf(4, 3, 2, 1, 0)))
        assertEquals("pazartesi, cuma", AlarmTime.days(listOf(4, 0)))
    }
}
