package ru.school.schedulewidget

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

data class Lesson(
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val number: Int,
    val subject: String,
    val room: String,
    val classmeetingId: Long = 0L,
    val assignmentIds: List<Long> = emptyList(),
    val marks: List<Int> = emptyList()
) {
    fun isActive(at: LocalTime): Boolean = !at.isBefore(start) && at.isBefore(end)

    val latestMark: Int?
        get() = marks.lastOrNull()
}

data class DaySchedule(
    val date: LocalDate,
    val lessons: List<Lesson>
) {
    fun currentLesson(at: LocalTime): Lesson? = lessons.firstOrNull { it.isActive(at) }

    fun nextLesson(after: LocalTime): Lesson? =
        lessons.filter { it.start.isAfter(after) }.minByOrNull { it.start }

    fun hasUpcoming(at: LocalTime): Boolean =
        currentLesson(at) != null || nextLesson(at) != null
}

data class MobileSession(
    val host: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val studentId: Long,
    val studentName: String
)

data class ScheduleSnapshot(
    val studentName: String,
    val days: List<DaySchedule>,
    val syncedAt: Long
) {
    fun dayFor(date: LocalDate): DaySchedule? = days.firstOrNull { it.date == date }

    fun nextSchoolDay(from: LocalDate): DaySchedule? =
        days.filter { !it.date.isBefore(from) && it.lessons.isNotEmpty() }
            .minByOrNull { it.date }

    /**
     * Chooses the day the widget should show.
     *
     * Until [eveningSwitch] the current day is kept even when all lessons are
     * already over, so the widget does not jump to tomorrow in the middle of
     * the afternoon. After that time (or when today has no lessons at all)
     * the next school day is shown.
     */
    fun displayDay(
        now: LocalDateTime,
        eveningSwitch: LocalTime = LocalTime.of(19, 0)
    ): DaySchedule? {
        val today = now.toLocalDate()
        val todaySchedule = dayFor(today)
        val todayHasLessons = todaySchedule?.lessons?.isNotEmpty() == true
        val keepToday = todayHasLessons && now.toLocalTime().isBefore(eveningSwitch)
        if (keepToday) return todaySchedule
        val from = if (todayHasLessons) today.plusDays(1) else today
        return nextSchoolDay(from) ?: todaySchedule
    }
}

/**
 * Compact countdown label for a widget row:
 * "25 мин", "1 ч 10 мин", "1 д 3 ч" until the lesson starts,
 * minutes remaining while the lesson is in progress, or "—" once it is over.
 */
internal fun formatTimeUntil(now: LocalDateTime, lesson: Lesson): String {
    val start = lesson.date.atTime(lesson.start)
    val end = lesson.date.atTime(lesson.end)
    if (!now.isBefore(end)) return "—"

    val target = if (now.isBefore(start)) start else end
    val totalMinutes = Duration.between(now, target).toMinutes().coerceAtLeast(1L)
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> if (hours == 0L) "$days д" else "$days д $hours ч"
        hours > 0 -> if (minutes == 0L) "$hours ч" else "$hours ч $minutes мин"
        else -> "$totalMinutes мин"
    }
}
