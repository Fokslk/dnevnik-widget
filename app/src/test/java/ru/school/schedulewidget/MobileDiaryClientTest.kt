package ru.school.schedulewidget

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class MobileDiaryClientTest {

    @Test
    fun `parses classmeetings and skips extra activities`() {
        val array = JSONArray(
            """
            [
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T08:30:00",
                "endTime": "2026-12-02T09:15:00",
                "order": 1,
                "subjectName": "Математика",
                "roomName": "12",
                "extraActivity": false
              },
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T09:25:00",
                "endTime": "2026-12-02T10:10:00",
                "order": 2,
                "subjectName": "Русский язык",
                "roomName": "7",
                "extraActivity": false
              },
              {
                "day": "2026-12-03T00:00:00",
                "startTime": "2026-12-03T10:00:00",
                "endTime": "2026-12-03T10:45:00",
                "order": 1,
                "subjectName": "Кружок",
                "roomName": "",
                "extraActivity": true
              }
            ]
            """.trimIndent()
        )

        val days = parseClassmeetings(array)

        assertEquals(1, days.size)
        assertEquals(LocalDate.of(2026, 12, 2), days[0].date)
        assertEquals(2, days[0].lessons.size)
        assertEquals("Математика", days[0].lessons[0].subject)
        assertEquals("12", days[0].lessons[0].room)
        assertEquals(LocalTime.of(8, 30), days[0].lessons[0].start)
        assertEquals(LocalTime.of(9, 15), days[0].lessons[0].end)
        assertEquals(1, days[0].lessons[0].number)
        assertEquals("Русский язык", days[0].lessons[1].subject)
        assertEquals(2, days[0].lessons[1].number)
    }

    @Test
    fun `parses iso date and time`() {
        assertEquals(
            LocalDate.of(2026, 12, 2),
            parseIsoDate("2026-12-02T00:00:00")
        )
        assertEquals(
            LocalTime.of(8, 30),
            parseIsoTime("2026-12-02T08:30:00")
        )
        assertEquals(LocalTime.of(9, 5), parseIsoTime("09:05"))
        assertTrue(parseIsoTime("") == null)
    }

    @Test
    fun `lesson number falls back to order when schedule time number is missing`() {
        val array = JSONArray(
            """
            [
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T08:30:00",
                "endTime": "2026-12-02T09:15:00",
                "subjectName": "Математика",
                "roomName": "12"
              },
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T09:25:00",
                "endTime": "2026-12-02T10:10:00",
                "subjectName": "Русский язык",
                "roomName": "7"
              }
            ]
            """.trimIndent()
        )

        val lessons = parseClassmeetings(array).single().lessons
        assertEquals(1, lessons[0].number)
        assertEquals(2, lessons[1].number)
    }

    @Test
    fun `lesson number uses schedule time number when the first lesson is missing`() {
        val array = JSONArray(
            """
            [
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T09:25:00",
                "endTime": "2026-12-02T10:10:00",
                "order": 1,
                "scheduleTimeNumber": 2,
                "subjectName": "Русский язык",
                "roomName": "7"
              },
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T10:25:00",
                "endTime": "2026-12-02T11:10:00",
                "order": 2,
                "scheduleTimeNumber": 3,
                "subjectName": "История",
                "roomName": "9"
              }
            ]
            """.trimIndent()
        )

        val lessons = parseClassmeetings(array).single().lessons
        assertEquals(2, lessons[0].number)
        assertEquals(3, lessons[1].number)
    }

    @Test
    fun `lesson number falls back to order when schedule time number is zero`() {
        val array = JSONArray(
            """
            [
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T09:25:00",
                "endTime": "2026-12-02T10:10:00",
                "order": 2,
                "scheduleTimeNumber": 0,
                "subjectName": "Русский язык",
                "roomName": "7"
              }
            ]
            """.trimIndent()
        )

        val lesson = parseClassmeetings(array).single().lessons.single()
        assertEquals(2, lesson.number)
    }

    @Test
    fun `parses classmeeting id`() {
        val array = JSONArray(
            """
            [
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T08:30:00",
                "endTime": "2026-12-02T09:15:00",
                "classmeetingId": 123456,
                "subjectName": "Математика",
                "roomName": "12"
              }
            ]
            """.trimIndent()
        )

        val lesson = parseClassmeetings(array).single().lessons.single()
        assertEquals(123456L, lesson.classmeetingId)
    }

    @Test
    fun `parses marks grouped by classmeeting`() {
        val assignments = JSONArray(
            """
            [
              {"classMeetingId": 111, "mark": {"mark": 5}},
              {"classMeetingId": 111, "mark": {"mark": 4}},
              {"classMeetingId": 222, "mark": null},
              {"classMeetingId": 333, "mark": {"mark": 3}}
            ]
            """.trimIndent()
        )

        val marks = parseAssignmentMarks(assignments)

        assertEquals(listOf(5, 4), marks[111L])
        assertNull(marks[222L])
        assertEquals(listOf(3), marks[333L])
    }

    @Test
    fun `parses mark from number and string`() {
        assertEquals(5, parseMark(5))
        assertEquals(4, parseMark("4"))
        assertEquals(3, parseMark(3.0))
        assertNull(parseMark("нет"))
        assertNull(parseMark(0))
    }

    @Test
    fun `parses assignment ids from classmeeting`() {
        val array = JSONArray(
            """
            [
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T08:30:00",
                "endTime": "2026-12-02T09:15:00",
                "assignmentId": [10, 11],
                "subjectName": "Алгебра",
                "roomName": "4"
              },
              {
                "day": "2026-12-02T00:00:00",
                "startTime": "2026-12-02T09:25:00",
                "endTime": "2026-12-02T10:10:00",
                "assignmentId": 20,
                "subjectName": "История",
                "roomName": "7"
              }
            ]
            """.trimIndent()
        )

        val lessons = parseClassmeetings(array).single().lessons
        assertEquals(listOf(10L, 11L), lessons[0].assignmentIds)
        assertEquals(listOf(20L), lessons[1].assignmentIds)
    }

    @Test
    fun `parses mobile assignment results`() {
        val assignments = JSONArray(
            """
            [
              {"classmeetingId": 111, "assignmentId": 10, "result": 5.0},
              {"classmeetingId": 111, "assignmentId": 11, "result": "4"},
              {"classmeetingId": 222, "assignmentId": 12, "result": null},
              {"classmeetingId": 333, "assignmentId": 13, "result": 3}
            ]
            """.trimIndent()
        )

        val marks = parseAssignmentMarks(assignments)

        assertEquals(listOf(5, 4), marks[111L])
        assertNull(marks[222L])
        assertEquals(listOf(3), marks[333L])
    }

    @Test
    fun `fetchSchedule requests assignments by assignment id and attaches marks`() =
        runBlocking {
            val today = LocalDate.now()
            val day = "${today}T00:00:00"
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse().setBody(
                        """
                        [
                          {
                            "day": "$day",
                            "startTime": "${today}T08:30:00",
                            "endTime": "${today}T09:15:00",
                            "classmeetingId": 111,
                            "assignmentId": [10, 11],
                            "scheduleTimeNumber": 1,
                            "subjectName": "Алгебра",
                            "roomName": "4"
                          }
                        ]
                        """.trimIndent()
                    )
                )
                server.enqueue(MockResponse().setBody("[]"))
                server.enqueue(
                    MockResponse().setBody(
                        """
                        [
                          {"classmeetingId": 111, "assignmentId": 10, "result": 5.0},
                          {"classmeetingId": 111, "assignmentId": 11, "result": 4}
                        ]
                        """.trimIndent()
                    )
                )
                server.start()

                val host = server.url("/").toString().removeSuffix("/")
                val result = MobileDiaryClient(httpClient = OkHttpClient())
                    .fetchSchedule(host, "TOKEN", 42L, "Ученик")

                val lesson = result.days.single().lessons.single()
                assertEquals(listOf(5, 4), lesson.marks)

                server.takeRequest()
                server.takeRequest()
                val assignmentsRequest = server.takeRequest()
                assertEquals(
                    "/api/mobile/assignments",
                    assignmentsRequest.requestUrl?.encodedPath
                )
                assertEquals(
                    listOf("10", "11"),
                    assignmentsRequest.requestUrl?.queryParameterValues("assignmentId")
                )
                assertEquals(
                    "42",
                    assignmentsRequest.requestUrl?.queryParameter("studentId")
                )
            }
        }
}
