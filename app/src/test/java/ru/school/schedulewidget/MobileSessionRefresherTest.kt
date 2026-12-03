package ru.school.schedulewidget

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MobileSessionRefresherTest {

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
    fun `fresh session is returned without a network request`() = runBlocking {
        val session = session(expiresAt = 400_000L)
        val store = FakeStore(session)
        val refresher = refresher(store, now = 0L)

        val result = refresher.ensureFresh(session)

        assertEquals("access-1", result.accessToken)
        assertEquals(0, server.requestCount)
        assertEquals(0, store.saveCount)
    }

    @Test
    fun `expired session is refreshed and the rotated token is stored`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":3600}"""
            )
        )
        val session = session(expiresAt = 1L)
        val store = FakeStore(session)
        val refresher = refresher(store, now = 10_000L)

        val result = refresher.ensureFresh(session)

        assertEquals("access-2", result.accessToken)
        assertEquals("refresh-2", result.refreshToken)
        assertEquals("refresh-2", store.session?.refreshToken)
        assertEquals(1, store.saveCount)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `server may omit refresh token and the old one is kept`() = runBlocking {
        server.enqueue(
            MockResponse().setBody("""{"access_token":"access-2","expires_in":3600}""")
        )
        val session = session(expiresAt = 1L)
        val store = FakeStore(session)
        val refresher = refresher(store, now = 10_000L)

        val result = refresher.ensureFresh(session)

        assertEquals("access-2", result.accessToken)
        assertEquals("refresh-1", result.refreshToken)
        assertEquals("refresh-1", store.session?.refreshToken)
    }

    @Test
    fun `parallel syncs rotate the one-time token only once`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                Thread.sleep(150)
                return MockResponse().setBody(
                    """{"access_token":"access-2","refresh_token":"refresh-2","expires_in":3600}"""
                )
            }
        }
        val session = session(expiresAt = 1L)
        val store = FakeStore(session)
        val refresher = refresher(store, now = 10_000L)

        val results = coroutineScope {
            listOf(
                async { refresher.ensureFresh(session) },
                async { refresher.ensureFresh(session) }
            ).awaitAll()
        }

        assertEquals(1, server.requestCount)
        assertEquals(1, store.saveCount)
        assertTrue(results.all { it.refreshToken == "refresh-2" })
    }

    @Test
    fun `unauthorized refresh reuses a token rotated by another sync`() = runBlocking {
        val stale = session(accessToken = "access-1", refreshToken = "refresh-1", expiresAt = 1L)
        val rotated = session(
            accessToken = "access-2",
            refreshToken = "refresh-2",
            expiresAt = Long.MAX_VALUE
        )
        val store = FakeStore(rotated)
        val refresher = refresher(store, now = 10_000L)

        val result = refresher.refreshAfterUnauthorized(stale)

        assertEquals("access-2", result.accessToken)
        assertEquals("refresh-2", result.refreshToken)
        assertEquals(0, server.requestCount)
        assertEquals(0, store.saveCount)
    }

    @Test
    fun `unauthorized refresh reuses a new access token with the same refresh token`() =
        runBlocking {
            val stale = session(accessToken = "access-1", refreshToken = "refresh-1", expiresAt = 1L)
            val renewed = session(
                accessToken = "access-2",
                refreshToken = "refresh-1",
                expiresAt = Long.MAX_VALUE
            )
            val store = FakeStore(renewed)
            val refresher = refresher(store, now = 10_000L)

            val result = refresher.refreshAfterUnauthorized(stale)

            assertEquals("access-2", result.accessToken)
            assertEquals(0, server.requestCount)
        }

    @Test
    fun `invalid grant is reported as an expired session`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":"invalid_grant"}""")
        )
        val client = MobileDiaryClient(server.url("/connect/token").toString())
        val error = runCatching {
            client.refreshSession(session(expiresAt = 1L))
        }.exceptionOrNull()

        assertTrue(error is MobileSessionExpiredException)
    }

    private fun refresher(store: FakeStore, now: Long): MobileSessionRefresher =
        MobileSessionRefresher(
            client = MobileDiaryClient(server.url("/connect/token").toString()),
            store = store,
            now = { now }
        )

    private fun session(
        accessToken: String = "access-1",
        refreshToken: String = "refresh-1",
        expiresAt: Long
    ): MobileSession = MobileSession(
        host = "https://sgo1.edu71.ru",
        accessToken = accessToken,
        refreshToken = refreshToken,
        expiresAt = expiresAt,
        studentId = 1L,
        studentName = "Ученик"
    )

    private class FakeStore(var session: MobileSession?) : MobileSessionStore {
        var saveCount = 0
            private set

        override fun loadMobileSession(): MobileSession? = session

        override fun saveMobileSession(session: MobileSession) {
            this.session = session
            saveCount++
        }
    }
}
