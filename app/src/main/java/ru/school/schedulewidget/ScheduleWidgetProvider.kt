package ru.school.schedulewidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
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

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val store = ScheduleStore(context)
        appWidgetIds.forEach { store.clearWidgetPage(it) }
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

            ACTION_PAGE -> {
                val widgetId = intent.getIntExtra(EXTRA_WIDGET_ID, -1)
                if (widgetId < 0) return
                val delta = intent.getIntExtra(EXTRA_PAGE_DELTA, 0)
                val store = ScheduleStore(context)
                val page = (store.loadWidgetPage(widgetId) + delta).coerceAtLeast(0)
                store.saveWidgetPage(
                    widgetId,
                    page,
                    store.loadWidgetPageDay(widgetId).orEmpty()
                )
                updateWidget(context, AppWidgetManager.getInstance(context), widgetId)
            }

            AlarmScheduler.ACTION_TICK -> {
                val store = ScheduleStore(context)
                // WorkManager can be delayed by Doze or aggressive battery
                // saving. A rare network sync from the widget alarm keeps the
                // refresh token alive and the schedule reasonably fresh.
                if (store.hasSession() &&
                    !store.isRefreshing() &&
                    System.currentTimeMillis() - store.lastSyncAttempt() > STALE_SYNC_MS
                ) {
                    SyncWorker.enqueueNow(context)
                }
                updateAll(context)
                AlarmScheduler.schedule(context)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "ru.school.schedulewidget.ACTION_REFRESH"
        const val ACTION_PAGE = "ru.school.schedulewidget.ACTION_PAGE"

        private const val EXTRA_WIDGET_ID = "widget_id"
        private const val EXTRA_PAGE_DELTA = "page_delta"
        private const val DEFAULT_ROWS = 3
        private const val STALE_SYNC_MS = 6 * 60 * 60 * 1000L
        private val EVENING_SWITCH = LocalTime.of(19, 0)

        private val ROW_IDS = intArrayOf(
            R.id.row1, R.id.row2, R.id.row3, R.id.row4,
            R.id.row5, R.id.row6, R.id.row7
        )
        private val NUMBER_IDS = intArrayOf(
            R.id.row1Number, R.id.row2Number, R.id.row3Number, R.id.row4Number,
            R.id.row5Number, R.id.row6Number, R.id.row7Number
        )
        private val TIME_IDS = intArrayOf(
            R.id.row1Time, R.id.row2Time, R.id.row3Time, R.id.row4Time,
            R.id.row5Time, R.id.row6Time, R.id.row7Time
        )
        private val SUBJECT_IDS = intArrayOf(
            R.id.row1Subject, R.id.row2Subject, R.id.row3Subject, R.id.row4Subject,
            R.id.row5Subject, R.id.row6Subject, R.id.row7Subject
        )
        private val MARK_IDS = intArrayOf(
            R.id.row1Mark, R.id.row2Mark, R.id.row3Mark, R.id.row4Mark,
            R.id.row5Mark, R.id.row6Mark, R.id.row7Mark
        )

        private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
        private val DATE_FORMAT = DateTimeFormatter.ofPattern("d MMM", Locale("ru"))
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
            views.setOnClickPendingIntent(
                R.id.widget_prev,
                pageIntent(context, widgetId, -1, 1)
            )
            views.setOnClickPendingIntent(
                R.id.widget_next,
                pageIntent(context, widgetId, 1, 2)
            )

            if (!configured) {
                showEmpty(
                    context,
                    views,
                    title = context.getString(R.string.app_name),
                    subtitle = context.getString(R.string.widget_empty_title),
                    message = context.getString(R.string.widget_empty_text)
                )
                manager.updateAppWidget(widgetId, views)
                return
            }

            val now = LocalDateTime.now()
            val today = now.toLocalDate()
            val display = snapshot?.displayDay(now, EVENING_SWITCH)

            if (display == null) {
                showEmpty(
                    context,
                    views,
                    title = context.getString(R.string.app_name),
                    subtitle = context.getString(R.string.widget_no_lessons),
                    message = context.getString(R.string.widget_no_data)
                )
                manager.updateAppWidget(widgetId, views)
                return
            }

            val isToday = display.date == today
            val nowTime = now.toLocalTime()
            val current = if (isToday) display.currentLesson(nowTime) else null
            val next = if (isToday) display.nextLesson(nowTime) else null
            val lessons = display.lessons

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

            val maxRows = resolveMaxRows(manager, widgetId)
            val pageCount = if (lessons.isEmpty()) {
                0
            } else {
                (lessons.size + maxRows - 1) / maxRows
            }
            val focusIndex = when {
                current != null -> lessons.indexOf(current)
                next != null -> lessons.indexOf(next)
                lessons.isNotEmpty() -> lessons.lastIndex
                else -> 0
            }
            val focusPage = if (pageCount > 0) {
                (focusIndex.coerceAtLeast(0) / maxRows).coerceIn(0, pageCount - 1)
            } else {
                0
            }
            val storedDay = store.loadWidgetPageDay(widgetId)
            var page = if (storedDay == display.date.toString()) {
                store.loadWidgetPage(widgetId)
            } else {
                focusPage
            }
            page = if (pageCount > 0) page.coerceIn(0, pageCount - 1) else 0
            store.saveWidgetPage(widgetId, page, display.date.toString())
            val startIndex = page * maxRows

            val baseSubtitle = when {
                refreshing -> context.getString(R.string.widget_refreshing)
                error != null -> context.getString(
                    R.string.widget_sync_error,
                    error.take(70)
                )
                lessons.isEmpty() -> context.getString(R.string.widget_no_lessons)
                !isToday -> context.getString(
                    R.string.widget_lesson_count,
                    lessons.size
                )
                current != null -> context.getString(R.string.widget_lesson_now, current.subject)
                next != null -> context.getString(
                    R.string.widget_next_lesson,
                    next.subject,
                    next.start.format(TIME_FORMAT)
                )
                else -> context.getString(R.string.widget_lessons_over)
            }
            val subtitle = if (pageCount > 1 && !refreshing && error == null) {
                "${page + 1}/$pageCount · $baseSubtitle"
            } else {
                baseSubtitle
            }
            views.setTextViewText(R.id.widget_subtitle, subtitle)

            val hasPrev = pageCount > 1 && page > 0
            val hasNext = pageCount > 1 && page < pageCount - 1
            views.setViewVisibility(
                R.id.widget_prev,
                if (hasPrev) View.VISIBLE else View.GONE
            )
            views.setViewVisibility(
                R.id.widget_next,
                if (hasNext) View.VISIBLE else View.GONE
            )

            if (lessons.isEmpty()) {
                views.setViewVisibility(R.id.widget_rows, View.GONE)
                views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_empty,
                    if (isToday) {
                        context.getString(R.string.widget_no_lessons)
                    } else {
                        "Расписание не опубликовано"
                    }
                )
            } else {
                views.setViewVisibility(R.id.widget_rows, View.VISIBLE)
                views.setViewVisibility(R.id.widget_empty, View.GONE)

                ROW_IDS.indices.forEach { index ->
                    if (index >= maxRows) {
                        views.setViewVisibility(ROW_IDS[index], View.GONE)
                        return@forEach
                    }
                    val lesson = lessons.getOrNull(startIndex + index)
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
                            NUMBER_IDS[index],
                            (lesson.number.takeIf { it > 0 }
                                ?: (startIndex + index + 1)).toString()
                        )
                        views.setTextViewText(
                            TIME_IDS[index],
                            formatTimeUntil(now, lesson)
                        )
                        views.setTextViewText(
                            SUBJECT_IDS[index],
                            lesson.subject.ifBlank { "Урок" }
                        )
                        val timeColor = when {
                            isCurrent -> theme.currentTextColor
                            lesson.date.atTime(lesson.start).isAfter(now) ->
                                theme.countdownColor
                            else -> theme.mutedColor
                        }
                        val textColor =
                            if (isCurrent) theme.currentTextColor else theme.textColor
                        views.setTextColor(TIME_IDS[index], color(context, timeColor))
                        views.setTextColor(NUMBER_IDS[index], color(context, textColor))
                        views.setTextColor(
                            SUBJECT_IDS[index],
                            color(context, textColor)
                        )
                        bindMarks(context, views, MARK_IDS[index], lesson.marks)
                    }
                }
            }

            manager.updateAppWidget(widgetId, views)
        }

        private fun showEmpty(
            context: Context,
            views: RemoteViews,
            title: String,
            subtitle: String,
            message: String
        ) {
            views.setTextViewText(R.id.widget_title, title)
            views.setTextViewText(R.id.widget_subtitle, subtitle)
            views.setTextViewText(R.id.widget_empty, message)
            views.setViewVisibility(R.id.widget_rows, View.GONE)
            views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
            views.setViewVisibility(R.id.widget_prev, View.GONE)
            views.setViewVisibility(R.id.widget_next, View.GONE)
        }

        private fun pageIntent(
            context: Context,
            widgetId: Int,
            delta: Int,
            requestOffset: Int
        ): PendingIntent = PendingIntent.getBroadcast(
            context,
            widgetId * 10 + requestOffset,
            Intent(context, ScheduleWidgetProvider::class.java)
                .setAction(ACTION_PAGE)
                .putExtra(EXTRA_WIDGET_ID, widgetId)
                .putExtra(EXTRA_PAGE_DELTA, delta),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun applyTheme(
            context: Context,
            views: RemoteViews,
            theme: WidgetTheme
        ) {
            views.setInt(R.id.widget_root, "setBackgroundResource", theme.rootBackground)
            views.setInt(R.id.widget_refresh, "setBackgroundResource", theme.iconBackground)
            views.setImageViewResource(R.id.widget_refresh, theme.refreshIcon)
            views.setTextColor(R.id.widget_title, color(context, theme.textColor))
            views.setTextColor(R.id.widget_subtitle, color(context, theme.mutedColor))
            views.setTextColor(R.id.widget_empty, color(context, theme.mutedColor))
            views.setTextColor(R.id.widget_prev, color(context, theme.accentColor))
            views.setTextColor(R.id.widget_next, color(context, theme.accentColor))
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
                height < 108 -> 2
                height < 129 -> 3
                height < 150 -> 4
                height < 171 -> 5
                height < 192 -> 6
                else -> 7
            }
        }

        private fun color(context: Context, @ColorRes res: Int): Int =
            ContextCompat.getColor(context, res)
    }
}
