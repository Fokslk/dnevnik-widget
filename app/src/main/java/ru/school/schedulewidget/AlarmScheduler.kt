package ru.school.schedulewidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object AlarmScheduler {
    private const val REQUEST_CODE = 4242
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private val EVENING_SWITCH = LocalTime.of(19, 0)
    const val ACTION_TICK = "ru.school.schedulewidget.ACTION_TICK"

    fun schedule(context: Context) {
        val widgetIds = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, ScheduleWidgetProvider::class.java))
        if (widgetIds.isEmpty()) return

        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, ScheduleWidgetProvider::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAt = nextTrigger(
            now = LocalDateTime.now(),
            snapshot = ScheduleStore(context).loadSnapshot()
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                alarmManager.canScheduleExactAlarms()
            ) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, ScheduleWidgetProvider::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }

    private fun nextTrigger(now: LocalDateTime, snapshot: ScheduleSnapshot?): Long {
        var candidate = now.plusMinutes(15).withSecond(0).withNano(0)
        val remainder = candidate.minute % 15
        if (remainder != 0) candidate = candidate.plusMinutes((15 - remainder).toLong())

        val today = now.toLocalDate()
        val display = snapshot?.displayDay(now)
        val firstStart = display?.lessons?.firstOrNull()?.start
        val longCountdown = if (display != null && firstStart != null) {
            Duration.between(now, display.date.atTime(firstStart)).toMillis() >= DAY_MS
        } else {
            false
        }

        if (candidate.toLocalTime().isBefore(LocalTime.of(7, 0))) {
            candidate = candidate.toLocalDate().atTime(7, 0)
        } else if (!candidate.toLocalTime().isBefore(LocalTime.of(20, 0))) {
            candidate = if (longCountdown) {
                // Keep the human-readable "через N дней" countdown fresh overnight.
                now.plusHours(1).withMinute(0).withSecond(0).withNano(0)
            } else {
                candidate.toLocalDate().plusDays(1).atTime(7, 0)
            }
        }

        val todaySchedule = snapshot?.dayFor(today)
        val lessonBoundaries = todaySchedule
            ?.lessons
            ?.flatMap { listOf(it.start, it.end) }
            ?.map { today.atTime(it) }
            ?.filter { it.isAfter(now) }
            .orEmpty()
        val eveningBoundary = if (
            todaySchedule?.lessons?.isNotEmpty() == true &&
            now.toLocalTime().isBefore(EVENING_SWITCH)
        ) {
            today.atTime(EVENING_SWITCH)
        } else {
            null
        }
        val boundary = (lessonBoundaries + listOfNotNull(eveningBoundary))
            .filter { it.isAfter(now) }
            .minOrNull()

        if (boundary != null && boundary.isBefore(candidate)) {
            candidate = boundary
        }
        return candidate.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}
