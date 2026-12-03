package ru.school.schedulewidget

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = ScheduleStore(applicationContext)
        val mobile = store.loadMobileSession()
        val config = if (mobile == null) store.loadConfig() else null
        if (mobile == null && config == null) return Result.failure()

        store.markSyncAttempt()
        store.setRefreshing(true)
        ScheduleWidgetProvider.updateAll(applicationContext)
        return try {
            val result = if (mobile != null) {
                syncMobile(store, mobile)
            } else {
                val cfg = config!!
                val result = NetSchoolClient().fetchSchedule(
                    host = cfg.host,
                    schoolId = cfg.schoolId,
                    login = cfg.login,
                    password = cfg.password,
                    schoolName = cfg.schoolName
                )
                val correctedId = result.schoolId
                if (correctedId != null && correctedId != cfg.schoolId) {
                    runCatching { store.saveConfig(cfg.copy(schoolId = correctedId)) }
                }
                result
            }
            store.saveSnapshot(
                ScheduleSnapshot(
                    studentName = result.studentName,
                    days = result.days,
                    syncedAt = System.currentTimeMillis()
                )
            )
            store.saveError(null)
            store.setRefreshing(false)
            ScheduleWidgetProvider.updateAll(applicationContext)
            AlarmScheduler.schedule(applicationContext)
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            store.saveError(Errors.message(e))
            store.setRefreshing(false)
            ScheduleWidgetProvider.updateAll(applicationContext)
            Result.failure()
        }
    }

    private suspend fun syncMobile(
        store: ScheduleStore,
        stored: MobileSession
    ): LoginResult {
        val client = MobileDiaryClient()
        val refresher = MobileSessionRefresher(client, store)
        var session = refresher.ensureFresh(stored)

        return try {
            fetchSchedule(client, session)
        } catch (e: MobileUnauthorizedException) {
            session = refresher.refreshAfterUnauthorized(session)
            fetchSchedule(client, session)
        }
    }

    private suspend fun fetchSchedule(
        client: MobileDiaryClient,
        session: MobileSession
    ): LoginResult = client.fetchSchedule(
        host = session.host,
        accessToken = session.accessToken,
        studentId = session.studentId,
        studentName = session.studentName
    )

    companion object {
        private const val PERIODIC_WORK = "schedule_periodic_sync"
        private const val ONE_TIME_WORK = "schedule_sync_now"

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                // KEEP preserves the existing 30-minute schedule. UPDATE would
                // restart the countdown on every app launch, so a frequently
                // opened app could postpone sync (and token refresh) forever.
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun enqueueNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_TIME_WORK,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
