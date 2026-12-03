package ru.school.schedulewidget

import android.annotation.SuppressLint
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

data class DiaryConfig(
    val host: String,
    val schoolId: Long,
    val schoolName: String,
    val login: String,
    val password: String
)

class ScheduleStore(context: Context) : MobileSessionStore {
    private val prefs = context.applicationContext
        .getSharedPreferences("schedule_store", Context.MODE_PRIVATE)

    fun loadConfig(): DiaryConfig? {
        val host = prefs.getString(KEY_HOST, null)?.takeIf { it.isNotBlank() } ?: return null
        val schoolId = prefs.getLong(KEY_SCHOOL_ID, 0L)
        val login = prefs.getString(KEY_LOGIN, null)?.takeIf { it.isNotBlank() } ?: return null
        val encrypted = prefs.getString(KEY_PASSWORD, null) ?: return null
        val password = SecretBox.decrypt(encrypted) ?: return null
        return DiaryConfig(
            host = host,
            schoolId = schoolId,
            schoolName = prefs.getString(KEY_SCHOOL_NAME, "").orEmpty(),
            login = login,
            password = password
        )
    }

    fun saveConfig(config: DiaryConfig) {
        clearMobileSession()
        prefs.edit()
            .putString(KEY_HOST, config.host)
            .putLong(KEY_SCHOOL_ID, config.schoolId)
            .putString(KEY_SCHOOL_NAME, config.schoolName)
            .putString(KEY_LOGIN, config.login)
            .putString(KEY_PASSWORD, SecretBox.encrypt(config.password))
            .apply()
    }

    override fun loadMobileSession(): MobileSession? {
        val host = prefs.getString(KEY_MOBILE_HOST, null)
            ?.takeIf { it.isNotBlank() } ?: return null
        val access = prefs.getString(KEY_MOBILE_ACCESS, null)
            ?.let(SecretBox::decrypt) ?: return null
        val refresh = prefs.getString(KEY_MOBILE_REFRESH, null)
            ?.let(SecretBox::decrypt) ?: return null
        val studentId = prefs.getLong(KEY_MOBILE_STUDENT_ID, 0L)
        if (studentId <= 0L) return null
        return MobileSession(
            host = host,
            accessToken = access,
            refreshToken = refresh,
            expiresAt = prefs.getLong(KEY_MOBILE_EXPIRES_AT, 0L),
            studentId = studentId,
            studentName = prefs.getString(KEY_MOBILE_STUDENT_NAME, "")
                .orEmpty()
                .ifBlank { "Ученик" }
        )
    }

    /**
     * Persists the mobile session and removes the password login atomically.
     *
     * `commit()` is intentional: the identity server rotates refresh tokens,
     * so the new token must reach the disk before the process can die.
     * Otherwise the old token is already invalid on the server and the user
     * is forced to sign in through Gosuslugi again.
     */
    @SuppressLint("ApplySharedPref")
    override fun saveMobileSession(session: MobileSession) {
        prefs.edit()
            .remove(KEY_HOST)
            .remove(KEY_SCHOOL_ID)
            .remove(KEY_SCHOOL_NAME)
            .remove(KEY_LOGIN)
            .remove(KEY_PASSWORD)
            .putString(KEY_MOBILE_HOST, session.host)
            .putString(KEY_MOBILE_ACCESS, SecretBox.encrypt(session.accessToken))
            .putString(KEY_MOBILE_REFRESH, SecretBox.encrypt(session.refreshToken))
            .putLong(KEY_MOBILE_EXPIRES_AT, session.expiresAt)
            .putLong(KEY_MOBILE_STUDENT_ID, session.studentId)
            .putString(KEY_MOBILE_STUDENT_NAME, session.studentName)
            .commit()
    }

    fun clearMobileSession() {
        prefs.edit()
            .remove(KEY_MOBILE_HOST)
            .remove(KEY_MOBILE_ACCESS)
            .remove(KEY_MOBILE_REFRESH)
            .remove(KEY_MOBILE_EXPIRES_AT)
            .remove(KEY_MOBILE_STUDENT_ID)
            .remove(KEY_MOBILE_STUDENT_NAME)
            .apply()
    }

    fun clearPasswordConfig() {
        prefs.edit()
            .remove(KEY_HOST)
            .remove(KEY_SCHOOL_ID)
            .remove(KEY_SCHOOL_NAME)
            .remove(KEY_LOGIN)
            .remove(KEY_PASSWORD)
            .apply()
    }

    fun hasSession(): Boolean = loadMobileSession() != null || loadConfig() != null

    fun loadHost(): String? =
        loadMobileSession()?.host ?: prefs.getString(KEY_HOST, null)

    fun loadTheme(): WidgetTheme =
        WidgetTheme.fromKey(prefs.getString(KEY_THEME, null))

    fun saveTheme(theme: WidgetTheme) {
        prefs.edit().putString(KEY_THEME, theme.key).apply()
    }

    /**
     * One-time upgrade to the translucent "glass" style for users who kept the
     * old default dark theme. Explicitly chosen colour themes are preserved.
     */
    fun migrateThemeIfNeeded() {
        if (prefs.getBoolean(KEY_THEME_MIGRATED, false)) return
        val current = prefs.getString(KEY_THEME, null)
        val editor = prefs.edit().putBoolean(KEY_THEME_MIGRATED, true)
        if (current == null || current == WidgetTheme.DARK.key) {
            editor.putString(KEY_THEME, WidgetTheme.GLASS.key)
        }
        editor.apply()
    }

    fun loadWidgetPage(widgetId: Int): Int =
        prefs.getInt("$KEY_WIDGET_PAGE$widgetId", 0)

    fun loadWidgetPageDay(widgetId: Int): String? =
        prefs.getString("$KEY_WIDGET_PAGE_DAY$widgetId", null)

    fun saveWidgetPage(widgetId: Int, page: Int, day: String) {
        prefs.edit()
            .putInt("$KEY_WIDGET_PAGE$widgetId", page)
            .putString("$KEY_WIDGET_PAGE_DAY$widgetId", day)
            .apply()
    }

    fun clearWidgetPage(widgetId: Int) {
        prefs.edit()
            .remove("$KEY_WIDGET_PAGE$widgetId")
            .remove("$KEY_WIDGET_PAGE_DAY$widgetId")
            .apply()
    }

    fun saveSnapshot(snapshot: ScheduleSnapshot) {
        prefs.edit().putString(KEY_SNAPSHOT, snapshotToJson(snapshot).toString()).apply()
    }

    fun loadSnapshot(): ScheduleSnapshot? {
        val raw = prefs.getString(KEY_SNAPSHOT, null) ?: return null
        return runCatching { snapshotFromJson(JSONObject(raw)) }.getOrNull()
    }

    fun saveError(message: String?) {
        prefs.edit().putString(KEY_ERROR, message).apply()
    }

    fun loadError(): String? = prefs.getString(KEY_ERROR, null)?.takeIf { it.isNotBlank() }

    fun setRefreshing(value: Boolean) {
        prefs.edit()
            .putBoolean(KEY_REFRESHING, value)
            .putLong(KEY_REFRESHING_AT, System.currentTimeMillis())
            .apply()
    }

    fun isRefreshing(): Boolean {
        if (!prefs.getBoolean(KEY_REFRESHING, false)) return false
        val started = prefs.getLong(KEY_REFRESHING_AT, 0L)
        return System.currentTimeMillis() - started < 3 * 60 * 1000L
    }

    /** Last time a network sync actually started, used by the widget alarm. */
    fun markSyncAttempt() {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_ATTEMPT, System.currentTimeMillis())
            .apply()
    }

    fun lastSyncAttempt(): Long = prefs.getLong(KEY_LAST_SYNC_ATTEMPT, 0L)

    private fun snapshotToJson(snapshot: ScheduleSnapshot): JSONObject {
        val root = JSONObject()
        root.put("studentName", snapshot.studentName)
        root.put("syncedAt", snapshot.syncedAt)
        val days = JSONArray()
        snapshot.days.sortedBy { it.date }.forEach { day ->
            val dayJson = JSONObject()
            dayJson.put("date", day.date.toString())
            val lessons = JSONArray()
            day.lessons.sortedBy { it.start }.forEach { lesson ->
                val lessonJson = JSONObject()
                lessonJson.put("start", lesson.start.toString())
                lessonJson.put("end", lesson.end.toString())
                lessonJson.put("number", lesson.number)
                lessonJson.put("subject", lesson.subject)
                lessonJson.put("room", lesson.room)
                lessonJson.put("classmeetingId", lesson.classmeetingId)
                val marksJson = JSONArray()
                lesson.marks.forEach { marksJson.put(it) }
                lessonJson.put("marks", marksJson)
                lessons.put(lessonJson)
            }
            dayJson.put("lessons", lessons)
            days.put(dayJson)
        }
        root.put("days", days)
        return root
    }

    private fun snapshotFromJson(root: JSONObject): ScheduleSnapshot {
        val days = mutableListOf<DaySchedule>()
        val daysJson = root.optJSONArray("days") ?: JSONArray()
        for (i in 0 until daysJson.length()) {
            val dayJson = daysJson.optJSONObject(i) ?: continue
            val date = runCatching { LocalDate.parse(dayJson.optString("date")) }.getOrNull() ?: continue
            val lessons = mutableListOf<Lesson>()
            val lessonsJson = dayJson.optJSONArray("lessons") ?: JSONArray()
            for (j in 0 until lessonsJson.length()) {
                val lessonJson = lessonsJson.optJSONObject(j) ?: continue
                val start = parseTime(lessonJson.optString("start")) ?: continue
                val end = parseTime(lessonJson.optString("end")) ?: start.plusMinutes(45)
                val marks = mutableListOf<Int>()
                val marksJson = lessonJson.optJSONArray("marks") ?: JSONArray()
                for (k in 0 until marksJson.length()) {
                    val mark = marksJson.optInt(k, 0)
                    if (mark in 1..5) marks.add(mark)
                }
                lessons.add(
                    Lesson(
                        date = date,
                        start = start,
                        end = end,
                        number = lessonJson.optInt("number", 0)
                            .takeIf { it > 0 } ?: (j + 1),
                        subject = lessonJson.optString("subject").ifBlank { "Урок" },
                        room = lessonJson.optString("room"),
                        classmeetingId = lessonJson.optLong("classmeetingId", 0L),
                        marks = marks
                    )
                )
            }
            days.add(DaySchedule(date, lessons.sortedBy { it.start }))
        }
        return ScheduleSnapshot(
            studentName = root.optString("studentName").ifBlank { "Ученик" },
            days = days.sortedBy { it.date },
            syncedAt = root.optLong("syncedAt", 0L)
        )
    }

    private fun parseTime(value: String): LocalTime? {
        if (value.isBlank()) return null
        return runCatching { LocalTime.parse(value) }.getOrElse {
            runCatching { LocalTime.parse(value.take(5)) }.getOrNull()
        }
    }

    companion object {
        private const val KEY_HOST = "host"
        private const val KEY_SCHOOL_ID = "school_id"
        private const val KEY_SCHOOL_NAME = "school_name"
        private const val KEY_LOGIN = "login"
        private const val KEY_PASSWORD = "password_encrypted"

        private const val KEY_MOBILE_HOST = "mobile_host"
        private const val KEY_MOBILE_ACCESS = "mobile_access_encrypted"
        private const val KEY_MOBILE_REFRESH = "mobile_refresh_encrypted"
        private const val KEY_MOBILE_EXPIRES_AT = "mobile_expires_at"
        private const val KEY_MOBILE_STUDENT_ID = "mobile_student_id"
        private const val KEY_MOBILE_STUDENT_NAME = "mobile_student_name"

        private const val KEY_SNAPSHOT = "snapshot"
        private const val KEY_THEME = "widget_theme"
        private const val KEY_WIDGET_PAGE = "widget_page_"
        private const val KEY_WIDGET_PAGE_DAY = "widget_page_day_"
        private const val KEY_THEME_MIGRATED = "theme_migrated_v14"
        private const val KEY_ERROR = "last_error"
        private const val KEY_REFRESHING = "refreshing"
        private const val KEY_REFRESHING_AT = "refreshing_at"
        private const val KEY_LAST_SYNC_ATTEMPT = "last_sync_attempt"
    }
}
