package ru.school.schedulewidget

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Storage used by [MobileSessionRefresher].
 *
 * It is a separate interface so the refresh logic can be tested without
 * Android and so a fake store can simulate two parallel syncs.
 */
interface MobileSessionStore {
    fun loadMobileSession(): MobileSession?
    fun saveMobileSession(session: MobileSession)
}

/** Network part of the session refresh, extracted for tests. */
interface MobileTokenRefresher {
    suspend fun refreshSession(session: MobileSession): MobileSession
}

/**
 * Keeps the mobile session alive without asking the user to sign in again.
 *
 * The identity server rotates refresh tokens: every successful refresh returns
 * a new `refresh_token` and invalidates the previous one. Therefore a refreshed
 * session must be written back immediately, and an older in-memory session must
 * never overwrite a newer one. The mutex plus the "latest stored session wins"
 * checks handle two syncs running at the same time (for example the periodic
 * worker and the ↻ button on the widget).
 */
class MobileSessionRefresher(
    private val client: MobileTokenRefresher,
    private val store: MobileSessionStore,
    private val now: () -> Long = System::currentTimeMillis
) {

    /** Refreshes the session only when it is close to expiry. */
    suspend fun ensureFresh(session: MobileSession): MobileSession {
        if (isFresh(session)) return session
        return refreshLocked(session, force = false)
    }

    /** Refreshes after the API answered HTTP 401. */
    suspend fun refreshAfterUnauthorized(session: MobileSession): MobileSession =
        refreshLocked(session, force = true)

    private fun isFresh(session: MobileSession): Boolean =
        session.expiresAt - now() > FRESH_MARGIN_MS

    private suspend fun refreshLocked(
        stale: MobileSession,
        force: Boolean
    ): MobileSession = REFRESH_MUTEX.withLock {
        val latest = store.loadMobileSession() ?: stale

        // Another sync has already refreshed the session while we waited.
        if (!force && isFresh(latest)) return@withLock latest
        if (force && latest.accessToken != stale.accessToken && isFresh(latest)) {
            return@withLock latest
        }

        val refreshed = client.refreshSession(latest)
        store.saveMobileSession(refreshed)
        refreshed
    }

    companion object {
        internal const val FRESH_MARGIN_MS = 5 * 60 * 1000L

        /**
         * Process-wide so two [MobileSessionRefresher] instances cannot refresh
         * the same one-time token at the same time.
         */
        private val REFRESH_MUTEX = Mutex()
    }
}
