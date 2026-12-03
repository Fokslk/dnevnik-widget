package ru.school.schedulewidget

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ScheduleStore(this).migrateThemeIfNeeded()
        SyncWorker.schedulePeriodic(this)
        AlarmScheduler.schedule(this)
        ScheduleWidgetProvider.updateAll(this)
    }
}
