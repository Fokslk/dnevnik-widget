package ru.school.schedulewidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class ScheduleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { updateWidget(context, appWidgetManager, it) }
        AlarmScheduler.schedule(context)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        AlarmScheduler.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        AlarmScheduler.cancel(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        updateWidget(context, appWidgetManager, appWidgetId)
        AlarmScheduler.schedule(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> {
                val store = ScheduleStore(context)
                if (!store.hasSession()) {
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } else {
                    store.setRefreshing(true)
                    updateAll(context)
                    SyncWorker.enqueueNow(context)
                }
            }

            AlarmScheduler.ACTION_TICK -> {
                updateAll(context)
                AlarmScheduler.schedule(context)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "ru.school.schedulewidget.ACTION_REFRESH"

        private const val DEFAULT_ROWS = 4
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private val EVENING_SWITCH = LocalTime.of(19, 0)

        private val ROW_IDS = intArrayOf(
            R.id.row1, R.id.row2, R.id.row3, R.id.row4,
            R.id.row5, R.id.row6, R.id.row7
        )
        private val TIME_IDS = intArrayOf(
            R.id.row1Time, R.id.row2Time, R.id.row3Time, R.id.row4Time,
            R.id.row5Time, R.id.row6Time, R.id.row7Time
        )
        private val SUBJECT_IDS = intArrayOf(
            R.id.row1Subject, R.id.row2Subject, R.id.row3Subject, R.id.row4Subject,
            R.id.row5Subject, R.id.row6Subject, R.id.row7Subject
        )
        private val ROOM_IDS = intArrayOf(
            R.id.row1Room, R.id.row2Room, R.id.row3Room, R.id.row4Room,
            R.id.row5Room, R.id.row6Room, R.id.row7Room
        )
        private val MARK_IDS = intArrayOf(
            R.id.row1Mark, R.id.row2Mark, R.id.row3Mark, R.id.row4Mark,
            R.id.row5Mark, R.id.row6Mark, R.id.row7Mark
        )

        private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
        private val DATE_FORMAT = DateTimeFormatter.ofPattern("d MMMM", Locale("ru"))
        private val DAY_FORMAT = DateTimeFormatter.ofPattern("EEEE", Locale("ru"))

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, ScheduleWidgetProvider::class.java)
            manager.getAppWidgetIds(component).forEach {
                updateWidget(context, manager, it)
            }
        }

        private fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            widgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)
            val store = ScheduleStore(context)
            val snapshot = store.loadSnapshot()
            val configured = store.hasSession()
            val error = store.loadError()
            val refreshing = store.isRefreshing()
            val theme = store.loadTheme()
            applyTheme(context, views, theme)

            val openIntent = PendingIntent.getActivity(
                context,
                1,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openIntent)

            val refreshIntent = PendingIntent.getBroadcast(
                context,
                2,
                Intent(context, ScheduleWidgetProvider::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh, refreshIntent)

            if (!configured) {
                views.setTextViewText(R.id.widget_title, context.getString(R.string.app_name))
                views.setTextViewText(
                    R.id.widget_subtitle,
                    context.getString(R.string.widget_empty_title)
                )
                views.setViewVisibility(R.id.widget_countdown, View.GONE)
                views.setViewVisibility(R.id.widget_countdown_text, View.GONE)
                views.setViewVisibility(R.id.widget_rows, View.GONE)
                views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_empty,
                    context.getString(R.string.widget_empty_text)
                )
                views.setTextViewText(
                    R.id.widget_updated,
                    context.getString(R.string.widget_never_updated)
                )
                manager.updateAppWidget(widgetId, views)
                return
            }

            val now = LocalDateTime.now()
            val today = now.toLocalDate()
            val display = snapshot?.displayDay(now, EVENING_SWITCH)

            if (display == null) {
                views.setTextViewText(R.id.widget_title, context.getString(R.string.app_name))
                views.setTextViewText(
                    R.id.widget_subtitle,
                    context.getString(R.string.widget_no_lessons)
                )
                views.setViewVisibility(R.id.widget_countdown, View.GONE)
                views.setViewVisibility(R.id.widget_countdown_text, View.GONE)
                views.setViewVisibility(R.id.widget_rows, View.GONE)
                views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_empty,
                    context.getString(R.string.widget_no_data)
                )
                views.setTextViewText(
                    R.id.widget_updated,
                    formatUpdated(context, snapshot)
                )
                manager.updateAppWidget(widgetId, views)
                return
            }

            val isToday = display.date == today
            val nowTime = now.toLocalTime()
            val current = if (isToday) display.currentLesson(nowTime) else null
            val next = if (isToday) display.nextLesson(nowTime) else null
            val first = display.lessons.firstOrNull()

            val dayLabel = when (display.date) {
                today -> context.getString(R.string.widget_today)
                today.plusDays(1) -> context.getString(R.string.widget_tomorrow)
                else -> display.date.format(DAY_FORMAT)
                    .replaceFirstChar { it.uppercase() }
            }
            views.setTextViewText(
                R.id.widget_title,
                "$dayLabel, ${display.date.format(DATE_FORMAT)}"
            )

            val subtitle = when {
                refreshing -> "Обновление…"
                display.lessons.isEmpty() -> context.getString(R.string.widget_no_lessons)
                !isToday -> context.getString(
                    R.string.widget_lesson_count,
                    display.lessons.size
                )
                current != null -> context.getString(R.string.widget_lesson_now, current.subject)
                next != null -> context.getString(
                    R.string.widget_next_lesson,
                    next.subject,
                    next.start.format(TIME_FORMAT)
                )
                else -> context.getString(R.string.widget_lessons_over)
            }
            views.setTextViewText(R.id.widget_subtitle, subtitle)

            val countdownTarget = when {
                isToday && current != null -> display.date.atTime(current.end)
                isToday && next != null -> display.date.atTime(next.start)
                !isToday -> first?.let { display.date.atTime(it.start) }
                else -> null
            }
            val remaining = countdownTarget?.let {
                Duration.between(now, it).toMillis()
            }
            if (remaining != null && remaining > 0) {
                if (remaining < DAY_MS) {
                    views.setViewVisibility(R.id.widget_countdown, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_countdown_text, View.GONE)
                    val format = if (isToday && current != null) {
                        context.getString(R.string.widget_countdown_to_end, "%s")
                    } else {
                        context.getString(R.string.widget_countdown_to_lesson, "%s")
                    }
                    views.setChronometer(
                        R.id.widget_countdown,
                        SystemClock.elapsedRealtime() + remaining,
                        format,
                        true
                    )
                    views.setChronometerCountDown(R.id.widget_countdown, true)
                } else {
                    views.setViewVisibility(R.id.widget_countdown, View.GONE)
                    views.setViewVisibility(R.id.widget_countdown_text, View.VISIBLE)
                    views.setTextViewText(
                        R.id.widget_countdown_text,
                        context.getString(
                            R.string.widget_countdown_to_lesson,
                            formatDuration(remaining)
                        )
                    )
                }
            } else {
                views.setViewVisibility(R.id.widget_countdown, View.GONE)
                views.setViewVisibility(R.id.widget_countdown_text, View.GONE)
            }

            if (display.lessons.isEmpty()) {
                views.setViewVisibility(R.id.widget_rows, View.GONE)
                views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_empty,
                    if (isToday) context.getString(R.string.widget_no_lessons)
                    else "Расписание не опубликовано"
                )
            } else {
                views.setViewVisibility(R.id.widget_rows, View.VISIBLE)
                views.setViewVisibility(R.id.widget_empty, View.GONE)

                val maxRows = resolveMaxRows(manager, widgetId)
                var startIndex = 0
                if (isToday) {
                    val focus = when {
                        current != null -> display.lessons.indexOf(current)
                        next != null -> display.lessons.indexOf(next)
                        else -> -1
                    }
                    startIndex = if (focus >= 0) {
                        focus
                    } else {
                        (display.lessons.size - maxRows).coerceAtLeast(0)
                    }
                }

                ROW_IDS.indices.forEach { index ->
                    if (index >= maxRows) {
                        views.setViewVisibility(ROW_IDS[index], View.GONE)
                        return@forEach
                    }
                    val lesson = display.lessons.getOrNull(startIndex + index)
                    if (lesson == null) {
                        views.setViewVisibility(ROW_IDS[index], View.GONE)
                    } else {
                        val isCurrent = isToday && lesson.isActive(nowTime)
                        views.setViewVisibility(ROW_IDS[index], View.VISIBLE)
                        views.setInt(
                            ROW_IDS[index],
                            "setBackgroundResource",
                            if (isCurrent) theme.currentRowBackground else theme.rowBackground
                        )
                        views.setTextViewText(
                            TIME_IDS[index],
                            lesson.start.format(TIME_FORMAT)
                        )
                        views.setTextViewText(
                            SUBJECT_IDS[index],
                            lesson.subject.ifBlank { "Урок" }
                        )
                        views.setTextViewText(
                            ROOM_IDS[index],
                            lesson.room.ifBlank { "—" }
                        )
                        val timeColor = if (isCurrent) theme.accentColor else theme.mutedColor
                        val subjectColor =
                            if (isCurrent) theme.currentTextColor else theme.textColor
                        val roomColor =
                            if (isCurrent) theme.currentTextColor else theme.mutedColor
                        views.setTextColor(
                            TIME_IDS[index],
                            color(context, timeColor)
                        )
                        views.setTextColor(
                            SUBJECT_IDS[index],
                            color(context, subjectColor)
                        )
                        views.setTextColor(
                            ROOM_IDS[index],
                            color(context, roomColor)
                        )
                        bindMarks(context, views, MARK_IDS[index], lesson.marks)
                    }
                }
            }

            val footer = when {
                refreshing -> "Обновление…"
                error != null -> context.getString(
                    R.string.widget_sync_error,
                    error.take(70)
                )
                else -> formatUpdated(context, snapshot)
            }
            views.setTextViewText(R.id.widget_updated, footer)

            manager.updateAppWidget(widgetId, views)
        }

        private fun applyTheme(
            context: Context,
            views: RemoteViews,
            theme: WidgetTheme
        ) {
            views.setInt(R.id.widget_root, "setBackgroundResource", theme.rootBackground)
            views.setInt(R.id.widget_refresh, "setBackgroundResource", theme.iconBackground)
            views.setImageViewResource(R.id.widget_refresh, theme.refreshIcon)
            views.setInt(
                R.id.widget_countdown,
                "setBackgroundResource",
                theme.countdownBackground
            )
            views.setInt(
                R.id.widget_countdown_text,
                "setBackgroundResource",
                theme.countdownBackground
            )
            views.setTextColor(R.id.widget_title, color(context, theme.textColor))
            views.setTextColor(R.id.widget_subtitle, color(context, theme.mutedColor))
            views.setTextColor(R.id.widget_countdown, color(context, theme.accentColor))
            views.setTextColor(R.id.widget_countdown_text, color(context, theme.accentColor))
            views.setTextColor(R.id.widget_empty, color(context, theme.mutedColor))
            views.setTextColor(R.id.widget_updated, color(context, theme.mutedColor))
        }

        private fun bindMarks(
            context: Context,
            views: RemoteViews,
            markId: Int,
            marks: List<Int>
        ) {
            if (marks.isEmpty()) {
                views.setViewVisibility(markId, View.GONE)
                return
            }
            views.setViewVisibility(markId, View.VISIBLE)
            views.setTextViewText(markId, marks.joinToString("·"))
            views.setInt(
                markId,
                "setBackgroundResource",
                markBackground(marks.last())
            )
            views.setTextColor(
                markId,
                ContextCompat.getColor(context, android.R.color.white)
            )
        }

        private fun markBackground(mark: Int): Int = when (mark) {
            5 -> R.drawable.mark_bg_5
            4 -> R.drawable.mark_bg_4
            3 -> R.drawable.mark_bg_3
            2 -> R.drawable.mark_bg_2
            else -> R.drawable.mark_bg_1
        }

        private fun resolveMaxRows(
            manager: AppWidgetManager,
            widgetId: Int
        ): Int {
            val options = manager.getAppWidgetOptions(widgetId)
            val minHeight = options.getInt(
                AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
                0
            )
            val maxHeight = options.getInt(
                AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,
                0
            )
            val height = when {
                minHeight > 0 -> minHeight
                maxHeight > 0 -> maxHeight
                else -> 0
            }
            return when {
                height <= 0 -> DEFAULT_ROWS
                height < 130 -> 2
                height < 160 -> 3
                height < 200 -> 4
                height < 225 -> 5
                height < 250 -> 6
                else -> 7
            }
        }

        private fun formatDuration(millis: Long): String {
            val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
            val days = totalMinutes / (24 * 60)
            val hours = (totalMinutes % (24 * 60)) / 60
            val minutes = totalMinutes % 60
            return when {
                days > 0 -> "$days д $hours ч"
                hours > 0 -> "$hours ч $minutes мин"
                else -> "$minutes мин"
            }
        }

        private fun color(context: Context, @ColorRes res: Int): Int =
            ContextCompat.getColor(context, res)

        private fun formatUpdated(context: Context, snapshot: ScheduleSnapshot?): String {
            if (snapshot == null) return context.getString(R.string.widget_never_updated)
            val dateTime = Instant.ofEpochMilli(snapshot.syncedAt)
                .atZone(ZoneId.systemDefault())
            val pattern = if (dateTime.toLocalDate() == LocalDate.now()) "HH:mm" else "dd.MM HH:mm"
            return context.getString(
                R.string.widget_updated,
                dateTime.format(DateTimeFormatter.ofPattern(pattern))
            )
        }
    }
}
