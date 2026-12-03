package ru.school.schedulewidget

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScheduleStoreTest {

    @Test
    fun `snapshot keeps marks and theme`() {
        val context = RuntimeEnvironment.getApplication()
        val store = ScheduleStore(context)

        store.saveTheme(WidgetTheme.GREEN)
        assertEquals(WidgetTheme.GREEN, store.loadTheme())

        val date = LocalDate.of(2026, 12, 2)
        val lesson = Lesson(
            date = date,
            start = LocalTime.of(8, 30),
            end = LocalTime.of(9, 15),
            number = 1,
            subject = "Math",
            room = "12",
            classmeetingId = 321L,
            marks = listOf(5, 4)
        )
        store.saveSnapshot(
            ScheduleSnapshot(
                studentName = "Student",
                days = listOf(DaySchedule(date, listOf(lesson))),
                syncedAt = 123L
            )
        )

        val loaded = store.loadSnapshot()
        val loadedLesson = loaded?.days?.firstOrNull()?.lessons?.firstOrNull()
        assertEquals(321L, loadedLesson?.classmeetingId)
        assertEquals(listOf(5, 4), loadedLesson?.marks)
        assertEquals(123L, loaded?.syncedAt)
    }

    @Test
    fun `unknown theme falls back to dark`() {
        assertEquals(WidgetTheme.DARK, WidgetTheme.fromKey(null))
        assertEquals(WidgetTheme.DARK, WidgetTheme.fromKey("unknown"))
        assertEquals(WidgetTheme.ORANGE, WidgetTheme.fromKey("orange"))
    }
}
