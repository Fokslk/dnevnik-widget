package ru.school.schedulewidget

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ModelsTest {

    private val date = LocalDate.of(2026, 12, 2)

    private fun lesson(
        date: LocalDate,
        start: String,
        end: String,
        subject: String = "Math"
    ): Lesson = Lesson(
        date = date,
        start = LocalTime.parse(start),
        end = LocalTime.parse(end),
        number = 1,
        subject = subject,
        room = "12",
        classmeetingId = 1L
    )

    private fun snapshot(vararg days: DaySchedule): ScheduleSnapshot =
        ScheduleSnapshot("Student", days.toList(), 0L)

    @Test
    fun `before 19 keeps today even after lessons`() {
        val today = DaySchedule(date, listOf(lesson(date, "08:30", "09:15")))
        val tomorrow = DaySchedule(
            date.plusDays(1),
            listOf(lesson(date.plusDays(1), "09:00", "09:45"))
        )

        val display = snapshot(today, tomorrow)
            .displayDay(LocalDateTime.of(date, LocalTime.of(18, 59)))

        assertEquals(date, display?.date)
    }

    @Test
    fun `after 19 switches to next school day`() {
        val today = DaySchedule(date, listOf(lesson(date, "08:30", "09:15")))
        val tomorrow = DaySchedule(
            date.plusDays(1),
            listOf(lesson(date.plusDays(1), "09:00", "09:45"))
        )

        val display = snapshot(today, tomorrow)
            .displayDay(LocalDateTime.of(date, LocalTime.of(19, 1)))

        assertEquals(date.plusDays(1), display?.date)
    }

    @Test
    fun `no lessons today shows next school day before 19`() {
        val tomorrow = DaySchedule(
            date.plusDays(1),
            listOf(lesson(date.plusDays(1), "09:00", "09:45"))
        )

        val display = snapshot(tomorrow)
            .displayDay(LocalDateTime.of(date, LocalTime.of(8, 0)))

        assertEquals(date.plusDays(1), display?.date)
    }

    @Test
    fun `after 19 without future days falls back to today`() {
        val today = DaySchedule(date, listOf(lesson(date, "08:30", "09:15")))

        val display = snapshot(today)
            .displayDay(LocalDateTime.of(date, LocalTime.of(20, 0)))

        assertEquals(date, display?.date)
    }

    @Test
    fun `latest mark is the last one`() {
        val lesson = lesson(date, "08:30", "09:15").copy(marks = listOf(5, 4))
        assertEquals(4, lesson.latestMark)
    }

    @Test
    fun `time until lesson in minutes`() {
        val math = lesson(date, "10:00", "10:45")
        assertEquals("25 мин", formatTimeUntil(date.atTime(9, 35), math))
    }

    @Test
    fun `time until lesson in hours and minutes`() {
        val math = lesson(date, "10:00", "10:45")
        assertEquals("1 ч 10 мин", formatTimeUntil(date.atTime(8, 50), math))
        assertEquals("2 ч", formatTimeUntil(date.atTime(8, 0), math))
    }

    @Test
    fun `time until lesson on next day`() {
        val tomorrowMath = lesson(date.plusDays(1), "09:00", "09:45")
        assertEquals("13 ч", formatTimeUntil(date.atTime(20, 0), tomorrowMath))
        assertEquals(
            "1 д 3 ч",
            formatTimeUntil(date.atTime(6, 0), lesson(date.plusDays(1), "09:00", "09:45"))
        )
    }

    @Test
    fun `current lesson shows minutes until the end`() {
        val math = lesson(date, "10:00", "10:45")
        assertEquals("30 мин", formatTimeUntil(date.atTime(10, 15), math))
        assertEquals("1 мин", formatTimeUntil(date.atTime(10, 44, 30), math))
        assertEquals("—", formatTimeUntil(date.atTime(10, 45), math))
        assertEquals(
            "1 ч 30 мин",
            formatTimeUntil(date.atTime(10, 0), lesson(date, "10:00", "11:30"))
        )
    }
}
