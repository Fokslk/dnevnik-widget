package ru.school.schedulewidget

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit

data class MobileUser(
    val id: Long,
    val name: String
)

data class MobileTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long
)

class MobileUnauthorizedException : NetSchoolException(
    "Сессия истекла. Войдите через Госуслуги снова."
)

/** The refresh token itself was rejected; only a new Gosuslugi login helps. */
class MobileSessionExpiredException : NetSchoolException(
    "Сессия истекла. Войдите через Госуслуги снова."
)

/**
 * Client for the official mobile API of "Сетевой город. Образование".
 *
 * It is used for regions where the password login is disabled and the only
 * way in is Gosuslugi (ESIA). The user signs in inside a WebView; the site
 * redirects to `irtech://...?pincode=...`, and that one-time code is exchanged
 * for access/refresh tokens on the IRTech identity server.
 */
class MobileDiaryClient(
    private val tokenUrl: String = TOKEN_URL,
    private val httpClient: OkHttpClient = defaultHttpClient()
) : MobileTokenRefresher {

    suspend fun exchangePincode(pincode: Int): MobileTokens = withContext(Dispatchers.IO) {
        tokenRequest(
            FormBody.Builder()
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .add("device_code", pincode.toString())
                .add("client_id", CLIENT_ID)
                .add("client_secret", CLIENT_SECRET)
                .build(),
            isRefresh = false
        )
    }

    suspend fun refresh(refreshToken: String): MobileTokens = withContext(Dispatchers.IO) {
        tokenRequest(
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", CLIENT_ID)
                .add("client_secret", CLIENT_SECRET)
                .build(),
            isRefresh = true
        )
    }

    override suspend fun refreshSession(session: MobileSession): MobileSession {
        val tokens = refresh(session.refreshToken)
        return session.copy(
            accessToken = tokens.accessToken,
            // Some IdentityServer configurations do not rotate the token and
            // omit it from the response; keep the existing one in that case.
            refreshToken = tokens.refreshToken.ifBlank { session.refreshToken },
            expiresAt = System.currentTimeMillis() + tokens.expiresInSeconds * 1000L
        )
    }

    suspend fun getUsers(host: String, accessToken: String): List<MobileUser> =
        withContext(Dispatchers.IO) {
            val value = getJson("$host/api/mobile/users?v=2", accessToken)
            val array = when (value) {
                is JSONArray -> value
                is JSONObject -> value.optJSONArray("users")
                    ?: value.optJSONArray("data")
                    ?: JSONArray()
                else -> JSONArray()
            }
            val users = mutableListOf<MobileUser>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                if (id <= 0L) continue
                val name = item.stringOrNull("nickName")
                    ?: item.stringOrNull("firstName")
                    ?: item.stringOrNull("loginName")
                    ?: "Ученик"
                users.add(MobileUser(id, name))
            }
            if (users.isEmpty()) {
                throw NetSchoolException("В дневнике не найден ученик")
            }
            users
        }

    suspend fun fetchSchedule(
        host: String,
        accessToken: String,
        studentId: Long,
        studentName: String
    ): LoginResult = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val days = linkedMapOf<LocalDate, DaySchedule>()

        listOf(monday, monday.plusWeeks(1)).forEachIndexed { index, weekStart ->
            val weekEnd = weekStart.plusDays(6)
            val url = "$host/api/mobile/classmeetings" +
                "?studentIds=$studentId" +
                "&startDate=$weekStart" +
                "&endDate=$weekEnd"
            try {
                val value = getJson(url, accessToken)
                val array = when (value) {
                    is JSONArray -> value
                    is JSONObject -> value.optJSONArray("classmeetings")
                        ?: value.optJSONArray("data")
                        ?: JSONArray()
                    else -> JSONArray()
                }
                parseClassmeetings(array).forEach { days[it.date] = it }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // The next week's schedule may not be published yet.
                if (index == 0) throw e
            }
        }

        val schedule = days.values.sortedBy { it.date }
        LoginResult(studentName, attachMarks(host, accessToken, studentId, today, schedule))
    }

    /**
     * Adds marks to the first two school days that the widget may display.
     * Marks are optional: if the endpoint fails, the schedule is still saved.
     */
    private fun attachMarks(
        host: String,
        accessToken: String,
        studentId: Long,
        today: LocalDate,
        days: List<DaySchedule>
    ): List<DaySchedule> {
        val targets = days
            .filter { !it.date.isBefore(today) && it.lessons.isNotEmpty() }
            .sortedBy { it.date }
            .take(2)
        if (targets.isEmpty()) return days

        val assignmentIds = targets
            .flatMap { day -> day.lessons }
            .flatMap { lesson -> lesson.assignmentIds }
            .distinct()
        if (assignmentIds.isEmpty()) return days

        val marksByLesson = mutableMapOf<Long, List<Int>>()
        assignmentIds.chunked(ASSIGNMENTS_BATCH).forEach { batch ->
            try {
                marksByLesson.putAll(
                    fetchAssignmentMarks(host, accessToken, studentId, batch)
                )
            } catch (e: MobileUnauthorizedException) {
                throw e
            } catch (e: Exception) {
                // Marks are a bonus; a failed request must not lose the schedule.
            }
        }
        if (marksByLesson.isEmpty()) return days

        return days.map { day ->
            day.copy(
                lessons = day.lessons.map { lesson ->
                    lesson.copy(
                        marks = marksByLesson[lesson.classmeetingId] ?: lesson.marks
                    )
                }
            )
        }
    }

    private fun fetchAssignmentMarks(
        host: String,
        accessToken: String,
        studentId: Long,
        assignmentIds: List<Long>
    ): Map<Long, List<Int>> {
        val builder = "$host/api/mobile/assignments".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("studentId", studentId.toString())
            ?: return emptyMap()
        assignmentIds.forEach { id ->
            builder.addQueryParameter("assignmentId", id.toString())
        }
        return parseAssignmentMarks(getJson(builder.build().toString(), accessToken))
    }

    private fun tokenRequest(form: FormBody, isRefresh: Boolean): MobileTokens {
        val request = Request.Builder()
            .url(tokenUrl)
            .post(form)
            .header("Accept", "application/json")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching {
                JSONTokener(body).nextValue() as? JSONObject
            }.getOrNull()

            if (!response.isSuccessful) {
                val error = json?.optString("error").orEmpty()
                if (error == "invalid_grant") {
                    throw if (isRefresh) {
                        MobileSessionExpiredException()
                    } else {
                        NetSchoolException(
                            "Код входа устарел. Войдите через Госуслуги ещё раз."
                        )
                    }
                }
                val description = json?.optString("error_description").orEmpty()
                throw NetSchoolException(
                    description.ifBlank {
                        "Не удалось войти через Госуслуги (HTTP ${response.code})"
                    }
                )
            }

            val access = json?.optString("access_token").orEmpty()
            val refresh = json?.optString("refresh_token").orEmpty()
            if (access.isBlank() || (!isRefresh && refresh.isBlank())) {
                throw NetSchoolException("Сервер входа вернул неожиданный ответ")
            }
            return MobileTokens(
                accessToken = access,
                refreshToken = refresh,
                expiresInSeconds = json?.optLong("expires_in", 3600L)
                    ?.takeIf { it > 0L } ?: 3600L
            )
        }
    }

    private fun getJson(url: String, accessToken: String): Any {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code == 401) throw MobileUnauthorizedException()
            if (!response.isSuccessful) {
                throw NetSchoolException(errorMessage(body, response.code))
            }
            if (body.isBlank()) return JSONObject()
            return JSONTokener(body).nextValue()
        }
    }

    private fun errorMessage(body: String, code: Int): String {
        val json = runCatching {
            JSONTokener(body).nextValue() as? JSONObject
        }.getOrNull()
        val message = json?.optString("message").orEmpty()
            .ifBlank { json?.optString("error_description").orEmpty() }
            .ifBlank { json?.optString("error").orEmpty() }
        return message.ifBlank { "Ошибка дневника (HTTP $code)" }
    }

    companion object {
        private const val CLIENT_ID = "parent-mobile"
        private const val CLIENT_SECRET = "04064338-13df-4747-8dea-69849f9ecdf0"
        private const val TOKEN_URL = "https://identity.ir-tech.ru/connect/token"
        private const val ASSIGNMENTS_BATCH = 50

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

internal fun parseClassmeetings(array: JSONArray): List<DaySchedule> {
    val byDay = linkedMapOf<LocalDate, MutableList<Lesson>>()

    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optBoolean("extraActivity", false)) continue

        val date = parseIsoDate(item.optString("day")) ?: continue
        val start = parseIsoTime(item.optString("startTime")) ?: continue
        val end = parseIsoTime(item.optString("endTime"))
            ?.takeIf { !it.isBefore(start) }
            ?: start.plusMinutes(45)

        val subject = item.stringOrNull("subjectName") ?: "Урок"
        val room = item.stringOrNull("roomName").orEmpty()
        val classmeetingId = item.optLong("classmeetingId", 0L)
        val assignmentIds = item.optJSONArray("assignmentId")?.let { ids ->
            (0 until ids.length()).mapNotNull { index ->
                ids.optLong(index, 0L).takeIf { it > 0L }
            }
        } ?: listOfNotNull(
            item.optLong("assignmentId", 0L).takeIf { it > 0L }
        )
        // scheduleTimeNumber is the lesson's place in the school timetable.
        // order only follows the returned list and shifts down when an earlier
        // lesson is absent, so it must not define the displayed lesson number.
        val number = item.optInt("scheduleTimeNumber", 0)
            .takeIf { it > 0 }
            ?: item.optInt("order", 0).takeIf { it > 0 }
            ?: ((byDay[date]?.size ?: 0) + 1)

        byDay.getOrPut(date) { mutableListOf() }.add(
            Lesson(
                date = date,
                start = start,
                end = end,
                number = number,
                subject = subject,
                room = room,
                classmeetingId = classmeetingId,
                assignmentIds = assignmentIds
            )
        )
    }

    return byDay
        .map { (date, lessons) -> DaySchedule(date, lessons.sortedBy { it.start }) }
        .sortedBy { it.date }
}

internal fun parseAssignmentMarks(value: Any): Map<Long, List<Int>> {
    val array = when (value) {
        is JSONArray -> value
        is JSONObject -> value.optJSONArray("assignments")
            ?: value.optJSONArray("data")
            ?: JSONArray()
        else -> JSONArray()
    }
    val result = linkedMapOf<Long, MutableList<Int>>()
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val lessonId = item.optLong("classmeetingId", 0L)
            .takeIf { it > 0L }
            ?: item.optLong("classMeetingId", 0L)
        if (lessonId <= 0L) continue
        // The mobile API stores the grade in "result"; older web responses
        // use a nested "mark" object, which is kept as a fallback.
        val mark = parseMark(item.opt("result"))
            ?: parseMark(item.opt("mark"))
            ?: continue
        result.getOrPut(lessonId) { mutableListOf() }.add(mark)
    }
    return result
}

internal fun parseMark(value: Any?): Int? = when (value) {
    is JSONObject -> value.optInt("mark", 0).takeIf { it in 1..5 }
    is Number -> value.toInt().takeIf { it in 1..5 }
    is String -> value.trim().toIntOrNull()?.takeIf { it in 1..5 }
    else -> null
}

internal fun parseIsoDate(raw: String?): LocalDate? {
    if (raw.isNullOrBlank()) return null
    return runCatching { LocalDate.parse(raw.trim().take(10)) }.getOrNull()
}

internal fun parseIsoTime(raw: String?): LocalTime? {
    if (raw.isNullOrBlank()) return null
    val value = raw.trim()
    val rawTime = if (value.length >= 16 && value[10] == 'T') {
        value.substring(11, 16)
    } else {
        value.take(5)
    }
    val timePart = if (rawTime.length == 4) "0$rawTime" else rawTime
    return runCatching { LocalTime.parse(timePart) }.getOrNull()
}

private fun JSONObject.stringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).trim().takeIf { it.isNotBlank() }
}
