package ru.school.schedulewidget

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.nio.charset.Charset
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.TimeUnit

data class School(
    val id: Long,
    val shortName: String,
    val name: String,
    val address: String
)

data class LoginResult(
    val studentName: String,
    val days: List<DaySchedule>,
    val schoolId: Long? = null
)

open class NetSchoolException(message: String) : Exception(message)

/** The server could not match the selected school to its database. */
class NetSchoolDatabaseException(message: String) : NetSchoolException(message)

/**
 * Client for the undocumented NetSchool web API used by
 * "Сетевой город. Образование".
 *
 * Login flow follows the open-source netschoolapi client:
 * logindata -> auth/getdata (salt) -> login (md5 password) -> at token.
 */
class NetSchoolClient {

    private val client = OkHttpClient.Builder()
        .cookieJar(SimpleCookieJar())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun searchSchools(host: String, query: String): List<School> =
        withContext(Dispatchers.IO) {
            val base = normalizeHost(host)
            getEmpty("$base/webapi/logindata")
            val searchUrl = "$base/webapi/schools/search".toHttpUrlOrNull()
                ?.newBuilder()
                ?.addQueryParameter("name", query.trim())
                ?.addQueryParameter("withAddress", "true")
                ?.build()
                ?.toString()
                ?: "$base/webapi/schools/search"
            val schools = getJson(searchUrl).asArray()
            val queryLower = query.trim().lowercase(Locale.ROOT)
            val result = mutableListOf<School>()
            for (i in 0 until schools.length()) {
                val item = schools.optJSONObject(i) ?: continue
                val id = item.optLong("id")
                if (id <= 0) continue
                val shortName = item.stringOrNull("shortName")
                    ?: item.stringOrNull("name")
                    ?: "Школа"
                val fullName = item.stringOrNull("name") ?: shortName
                if (queryLower.isNotBlank() &&
                    !shortName.lowercase(Locale.ROOT).contains(queryLower) &&
                    !fullName.lowercase(Locale.ROOT).contains(queryLower)
                ) {
                    continue
                }
                result.add(
                    School(
                        id = id,
                        shortName = shortName,
                        name = fullName,
                        address = item.stringOrNull("addressString")
                            ?: item.stringOrNull("address")
                            ?: ""
                    )
                )
            }
            result.sortedBy { it.shortName.lowercase(Locale.ROOT) }.take(100)
        }

    suspend fun fetchSchedule(
        host: String,
        schoolId: Long,
        login: String,
        password: String,
        schoolName: String? = null
    ): LoginResult = withContext(Dispatchers.IO) {
        val base = normalizeHost(host)
        val auth = loginWithRecovery(base, schoolId, login, password, schoolName)
        val at = auth.token

        val init = getJson("$base/webapi/student/diary/init", at) as? JSONObject
            ?: throw NetSchoolException("Дневник вернул неожиданный ответ")
        val students = init.optJSONArray("students") ?: JSONArray()
        val currentIndex = init.optInt("currentStudentId", 0)
        val student = students.optJSONObject(currentIndex)
            ?: students.optJSONObject(0)
            ?: throw NetSchoolException("В дневнике не найден ученик")
        val studentId = student.optLong("studentId")
        if (studentId <= 0) throw NetSchoolException("В дневнике не найден ученик")
        val studentName = listOf("nickName", "fullName", "name")
            .mapNotNull { student.stringOrNull(it) }
            .firstOrNull()
            ?: "Ученик"

        val year = getJson("$base/webapi/years/current", at) as? JSONObject
            ?: throw NetSchoolException("Не удалось определить учебный год")
        val yearId = year.optLong("id")
        if (yearId <= 0) throw NetSchoolException("Не удалось определить учебный год")

        val today = LocalDate.now()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val days = linkedMapOf<LocalDate, DaySchedule>()
        listOf(monday, monday.plusWeeks(1)).forEachIndexed { index, weekStart ->
            val weekEnd = weekStart.plusDays(5)
            try {
                val diary = getJson(
                    "$base/webapi/student/diary" +
                        "?studentId=$studentId&yearId=$yearId" +
                        "&weekStart=$weekStart&weekEnd=$weekEnd",
                    at
                ) as? JSONObject ?: return@forEachIndexed
                parseDiary(diary).forEach { days[it.date] = it }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // The next week's schedule may not be published yet.
                if (index == 0) throw e
            }
        }
        LoginResult(studentName, days.values.sortedBy { it.date }, auth.schoolId)
    }

    private data class AuthResult(val token: String, val schoolId: Long)

    /**
     * Logs in with the saved school id. If the portal reports a database
     * error, the school record may have been re-created with a new id, so
     * the school is looked up by name and the login is repeated once.
     */
    private suspend fun loginWithRecovery(
        base: String,
        schoolId: Long,
        login: String,
        password: String,
        schoolName: String?
    ): AuthResult {
        try {
            return AuthResult(login(base, schoolId, login, password), schoolId)
        } catch (first: NetSchoolDatabaseException) {
            val resolved = resolveSchoolId(base, schoolName, schoolId)
            if (resolved != null && resolved != schoolId) {
                return AuthResult(login(base, resolved, login, password), resolved)
            }
            throw first
        }
    }

    private suspend fun resolveSchoolId(
        base: String,
        schoolName: String?,
        currentId: Long
    ): Long? {
        val name = schoolName?.trim().orEmpty()
        if (name.isBlank()) return null
        return try {
            val schools = searchSchools(base, name)
            val exact = schools.filter { it.shortName.equals(name, ignoreCase = true) }
            val matches = exact.ifEmpty {
                schools.filter { it.name.equals(name, ignoreCase = true) }
            }
            when {
                matches.size == 1 -> matches.single().id
                matches.any { it.id == currentId } -> currentId
                schools.size == 1 -> schools.single().id
                else -> null
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun login(
        base: String,
        schoolId: Long,
        login: String,
        password: String
    ): String {
        val loginData = runCatching {
            getJson("$base/webapi/logindata") as? JSONObject
        }.getOrNull()
        if (loginData?.optBoolean("schoolLogin", true) == false) {
            throw NetSchoolException(
                "В этом регионе вход по логину и паролю отключён. " +
                    "Используйте «Войти через Госуслуги»."
            )
        }
        val meta = postEmpty("$base/webapi/auth/getdata") as? JSONObject
            ?: throw NetSchoolException("Дневник вернул неожиданный ответ при входе")
        val salt = meta.optString("salt")
        if (salt.isBlank()) throw NetSchoolException("Не удалось получить параметры входа")

        val passwordHash = md5Hex(password.toByteArray(Charset.forName("windows-1251")))
        val pw2 = md5Hex((salt + passwordHash).toByteArray(Charsets.UTF_8))
        val pw = pw2.take(password.length)

        val form = FormBody.Builder()
            .add("loginType", "1")
            .add("scid", schoolId.toString())
            .add("un", login)
            .add("pw", pw)
            .add("pw2", pw2)
        val keys = meta.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key == "salt") continue
            val value = meta.opt(key)
            if (value != null && value != JSONObject.NULL) {
                form.add(key, value.toString())
            }
        }

        val auth = postForm("$base/webapi/login", form.build()) as? JSONObject
            ?: throw NetSchoolException("Дневник вернул неожиданный ответ при входе")
        val at = auth.optString("at")
        if (at.isBlank()) {
            val message = auth.optString("message")
            throw NetSchoolException(message.ifBlank { "Не удалось войти в дневник" })
        }
        return at
    }

    private fun parseDiary(diary: JSONObject): List<DaySchedule> {
        val weekDays = diary.optJSONArray("weekDays") ?: return emptyList()
        val result = mutableListOf<DaySchedule>()
        for (i in 0 until weekDays.length()) {
            val dayJson = weekDays.optJSONObject(i) ?: continue
            val date = runCatching {
                LocalDate.parse(dayJson.optString("date").take(10))
            }.getOrNull() ?: continue
            val lessonsJson = dayJson.optJSONArray("lessons") ?: JSONArray()
            val lessons = mutableListOf<Lesson>()
            for (j in 0 until lessonsJson.length()) {
                val lessonJson = lessonsJson.optJSONObject(j) ?: continue
                val start = parseTime(lessonJson.stringOrNull("startTime")) ?: continue
                val end = parseTime(lessonJson.stringOrNull("endTime"))
                    ?: start.plusMinutes(45)
                val subject = lessonJson.stringOrNull("subjectName")
                    ?: lessonJson.stringOrNull("subject")
                    ?: "Урок"
                val room = lessonJson.stringOrNull("room")
                    ?: lessonJson.stringOrNull("cabinet")
                    ?: ""
                val number = lessonJson.optInt("number", 0).takeIf { it > 0 }
                    ?: lessonJson.optInt("scheduleTimeNumber", 0)
                        .takeIf { it > 0 }
                    ?: (j + 1)
                val classmeetingId = lessonJson.optLong("classmeetingId", 0L)
                val marks = parseLessonMarks(lessonJson)
                lessons.add(
                    Lesson(
                        date = date,
                        start = start,
                        end = end,
                        number = number,
                        subject = subject,
                        room = room,
                        classmeetingId = classmeetingId,
                        marks = marks
                    )
                )
            }
            result.add(DaySchedule(date, lessons.sortedBy { it.start }))
        }
        return result
    }

    private fun parseLessonMarks(lessonJson: JSONObject): List<Int> {
        val assignments = lessonJson.optJSONArray("assignments") ?: return emptyList()
        val marks = mutableListOf<Int>()
        for (i in 0 until assignments.length()) {
            val assignment = assignments.optJSONObject(i) ?: continue
            parseMark(assignment.opt("mark"))?.let { marks.add(it) }
        }
        return marks
    }

    private fun parseTime(raw: String?): LocalTime? {
        if (raw.isNullOrBlank()) return null
        val value = raw.trim()
        return runCatching { LocalTime.parse(value) }.getOrElse {
            runCatching { LocalTime.parse(value.take(5)) }.getOrNull()
        }
    }

    private fun getEmpty(url: String) {
        get(url).use { it.body?.string() }
    }

    private fun getJson(url: String, at: String? = null): Any {
        get(url, at).use { response ->
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return JSONObject()
            return JSONTokener(body).nextValue()
        }
    }

    private fun get(url: String, at: String? = null): Response {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Referer", originOf(url))
        if (at != null) builder.header("at", at)
        return execute(builder.build())
    }

    private fun postEmpty(url: String): Any {
        val builder = Request.Builder()
            .url(url)
            .post(ByteArray(0).toRequestBody(null))
            .header("User-Agent", USER_AGENT)
            .header("Referer", originOf(url))
        return executeJson(builder.build())
    }

    private fun postForm(url: String, form: FormBody): Any {
        val builder = Request.Builder()
            .url(url)
            .post(form)
            .header("User-Agent", USER_AGENT)
            .header("Referer", originOf(url))
        return executeJson(builder.build())
    }

    private fun executeJson(request: Request): Any {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw failureFor(response.code, body)
            }
            if (body.isBlank()) return JSONObject()
            return JSONTokener(body).nextValue()
        }
    }

    private fun execute(request: Request): Response {
        val response = client.newCall(request).execute()
        if (!response.isSuccessful) {
            val code = response.code
            val body = response.body?.string().orEmpty()
            response.close()
            throw failureFor(code, body)
        }
        return response
    }

    private fun failureFor(code: Int, body: String): NetSchoolException {
        val serverMessage = runCatching {
            val value = JSONTokener(body).nextValue()
            if (value is JSONObject) value.optString("message") else ""
        }.getOrDefault("")
        val low = serverMessage.lowercase(Locale.ROOT)
        val databaseError = "базе данных" in low || "базы данных" in low ||
            "database error" in low
        val tooManyAttempts = "неудачные попытки" in low ||
            "неудачных попыт" in low ||
            "следующая попытка" in low ||
            "не ранее" in low ||
            "заблокир" in low ||
            "captcha" in low
        return when {
            databaseError -> NetSchoolDatabaseException(
                "Портал дневника сообщает об ошибке базы данных. " +
                    "Это проблема на стороне портала, а не логина и пароля. " +
                    "Попробуйте ещё раз через несколько минут или выберите школу " +
                    "заново через «Найти». Если ошибка повторяется и на сайте " +
                    "дневника, обратитесь к администратору школы."
            )
            tooManyAttempts -> NetSchoolException(
                serverMessage.ifBlank {
                    "Слишком много попыток входа. Подождите минуту и попробуйте снова."
                }
            )
            code == 401 || code == 403 -> NetSchoolException("Неверный логин или пароль")
            code == 409 -> NetSchoolException(
                serverMessage.ifBlank { "Не удалось войти в дневник" }
            )
            code >= 500 -> NetSchoolException(
                "Сервер дневника временно недоступен (HTTP $code). Попробуйте позже."
            )
            else -> NetSchoolException(
                serverMessage.ifBlank { "Ошибка дневника (HTTP $code)" }
            )
        }
    }

    private fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private class SimpleCookieJar : CookieJar {
        private val cookies = mutableMapOf<String, MutableList<Cookie>>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val list = this.cookies.getOrPut(url.host) { mutableListOf() }
            cookies.forEach { cookie ->
                list.removeAll { it.name == cookie.name }
                list.add(cookie)
            }
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies[url.host].orEmpty()
    }

    companion object {
        private const val USER_AGENT = "NetSchoolAPI/5.0.3"

        fun normalizeHost(raw: String): String {
            var host = raw.trim()
            require(host.isNotEmpty()) { "Укажите адрес сайта" }
            if (!host.startsWith("http://", ignoreCase = true) &&
                !host.startsWith("https://", ignoreCase = true)
            ) {
                host = "https://$host"
            }
            host = host.trimEnd('/')
            if (host.endsWith("/webapi", ignoreCase = true)) {
                host = host.dropLast(7)
            }
            return host
        }

        private fun originOf(url: String): String {
            val parsed = url.toHttpUrlOrNull() ?: return url
            val isDefaultPort = (parsed.scheme == "http" && parsed.port == 80) ||
                (parsed.scheme == "https" && parsed.port == 443)
            val port = if (isDefaultPort) "" else ":${parsed.port}"
            return "${parsed.scheme}://${parsed.host}$port"
        }
    }
}

private fun Any.asArray(): JSONArray = when (this) {
    is JSONArray -> this
    is JSONObject -> optJSONArray("schools") ?: optJSONArray("data") ?: JSONArray()
    else -> JSONArray()
}

private fun JSONObject.stringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).takeIf { it.isNotBlank() }
}
