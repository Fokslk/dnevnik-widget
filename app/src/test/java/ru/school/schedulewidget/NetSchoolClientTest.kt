package ru.school.schedulewidget

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

class NetSchoolClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `fetchSchedule logs in and parses lessons`() = runBlocking {
        val monday = LocalDate.now()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val date = "$monday" + "T00:00:00"

        server.enqueue(
            MockResponse()
                .setHeader("Set-Cookie", "NSSESSIONID=abc123; Path=/")
                .setBody("{}")
        )
        server.enqueue(
            MockResponse().setBody("""{"salt":"salt123","cid":"1"}""")
        )
        server.enqueue(
            MockResponse().setBody("""{"at":"token-1"}""")
        )
        server.enqueue(
            MockResponse().setBody(
                """{"students":[{"studentId":42,"nickName":"Иван"}],"currentStudentId":0}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"id":7}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"weekStart":"$monday","weekEnd":"$monday","weekDays":[
                    {"date":"$date","lessons":[
                        {"startTime":"08:30:00","endTime":"09:15:00","number":1,
                         "subjectName":"Математика","room":"12","classmeetingId":321,
                         "assignments":[{"mark":{"mark":5}},{"mark":{"mark":4}}]}
                    ]}
                ]}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"weekDays":[]}"""))

        val client = NetSchoolClient()
        val host = server.url("/").toString().trimEnd('/')
        val result = client.fetchSchedule(host, 99, "login", "pass123")

        assertEquals("Иван", result.studentName)
        assertEquals(1, result.days.size)
        assertEquals("Математика", result.days[0].lessons[0].subject)
        assertEquals("12", result.days[0].lessons[0].room)
        assertEquals(321L, result.days[0].lessons[0].classmeetingId)
        assertEquals(listOf(5, 4), result.days[0].lessons[0].marks)

        val logindata = server.takeRequest()
        assertEquals("/webapi/logindata", logindata.path)

        val authData = server.takeRequest()
        assertEquals("/webapi/auth/getdata", authData.path)
        assertTrue(authData.getHeader("Cookie")?.contains("NSSESSIONID=abc123") == true)

        val login = server.takeRequest()
        assertEquals("/webapi/login", login.path)
        val params = login.body.readUtf8()
            .split("&")
            .associate {
                val parts = it.split("=", limit = 2)
                URLDecoder.decode(parts[0], "UTF-8") to
                    URLDecoder.decode(parts.getOrElse(1) { "" }, "UTF-8")
            }
        assertEquals("1", params["loginType"])
        assertEquals("99", params["scid"])
        assertEquals("login", params["un"])

        val passwordHash = md5Hex("pass123".toByteArray(Charset.forName("windows-1251")))
        val expectedPw2 = md5Hex(("salt123" + passwordHash).toByteArray(Charsets.UTF_8))
        assertEquals(expectedPw2, params["pw2"])
        assertEquals(expectedPw2.take("pass123".length), params["pw"])

        val init = server.takeRequest()
        assertEquals("/webapi/student/diary/init", init.path)
        assertEquals("token-1", init.getHeader("at"))
    }

    @Test
    fun `password login disabled in region gives a clear message`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"schoolLogin":false}"""))

        val client = NetSchoolClient()
        val host = server.url("/").toString().trimEnd('/')
        val error = runCatching {
            client.fetchSchedule(host, 99, "login", "pass123")
        }.exceptionOrNull()

        assertTrue(error is NetSchoolException)
        assertTrue(error?.message?.contains("Госуслуги") == true)
    }

    @Test
    fun `normalizeHost handles common inputs`() {
        assertEquals(
            "https://sgo.example.ru",
            NetSchoolClient.normalizeHost("sgo.example.ru/webapi/")
        )
        assertEquals(
            "http://sgo.example.ru",
            NetSchoolClient.normalizeHost("http://sgo.example.ru/")
        )
    }

    @Test
    fun `searchSchools filters by name and reads the address`() = runBlocking {
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(
            MockResponse().setBody(
                """[
                    {"id":1,"shortName":"Школа №1","name":"МБОУ Школа №1","address":"ул. Ленина"},
                    {"id":2,"shortName":"Лицей №2","name":"Лицей №2","address":"ул. Мира"}
                ]"""
            )
        )

        val client = NetSchoolClient()
        val host = server.url("/").toString().trimEnd('/')
        val result = client.searchSchools(host, "лицей")

        assertEquals(1, result.size)
        assertEquals(2L, result[0].id)
        assertEquals("Лицей №2", result[0].shortName)
        assertEquals("ул. Мира", result[0].address)

        server.takeRequest()
        val search = server.takeRequest()
        assertTrue(search.path?.contains("withAddress=true") == true)
    }

    @Test
    fun `fetchSchedule finds the school again when its id is stale`() = runBlocking {
        val monday = LocalDate.now()
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val date = "$monday" + "T00:00:00"

        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"salt":"salt-old"}"""))
        server.enqueue(
            MockResponse().setResponseCode(409).setBody(
                """{"message":"Ошибка обращения к базе данных","details":"FK"}"""
            )
        )
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(
            MockResponse().setBody(
                """[{"id":100,"shortName":"Школа №1","name":"МБОУ Школа №1","address":"ул. Ленина"}]"""
            )
        )
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"salt":"salt-new"}"""))
        server.enqueue(MockResponse().setBody("""{"at":"token-2"}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"students":[{"studentId":42,"nickName":"Иван"}],"currentStudentId":0}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"id":7}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"weekStart":"$monday","weekEnd":"$monday","weekDays":[
                    {"date":"$date","lessons":[
                        {"startTime":"08:30:00","subjectName":"Математика","number":1}
                    ]}
                ]}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"weekDays":[]}"""))

        val client = NetSchoolClient()
        val host = server.url("/").toString().trimEnd('/')
        val result = client.fetchSchedule(
            host = host,
            schoolId = 99,
            login = "login",
            password = "pass123",
            schoolName = "Школа №1"
        )

        assertEquals(100L, result.schoolId)
        assertEquals("Математика", result.days[0].lessons[0].subject)

        server.takeRequest() // logindata
        server.takeRequest() // auth/getdata
        val staleLogin = server.takeRequest()
        assertTrue(staleLogin.body.readUtf8().contains("scid=99"))
        server.takeRequest() // logindata before school search
        server.takeRequest() // schools/search
        server.takeRequest() // logindata before the second login
        server.takeRequest() // auth/getdata with the new id
        val freshLogin = server.takeRequest()
        assertTrue(freshLogin.body.readUtf8().contains("scid=100"))
    }

    @Test
    fun `database error explains that the portal is at fault`() = runBlocking {
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setBody("""{"salt":"salt123"}"""))
        server.enqueue(
            MockResponse().setResponseCode(409).setBody(
                """{"message":"Ошибка обращения к базе данных"}"""
            )
        )

        val client = NetSchoolClient()
        val host = server.url("/").toString().trimEnd('/')
        val error = runCatching {
            client.fetchSchedule(host, 99, "login", "pass123")
        }.exceptionOrNull()

        assertTrue("type=${error?.javaClass}", error is NetSchoolDatabaseException)
        assertTrue(
            "message=${error?.message}",
            error?.message?.contains("базы данных") == true
        )
        assertTrue(
            "message=${error?.message}",
            error?.message?.contains("администратору школы") == true
        )
    }

    private fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
