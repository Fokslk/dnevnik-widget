package ru.school.schedulewidget

import android.app.Application
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.widget.RemoteViews
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UiSmokeTest {

    @Test
    fun `main activity starts`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertNotNull(activity)
    }

    @Test
    fun `widget layout inflates`() {
        val context = RuntimeEnvironment.getApplication()
        val view = LayoutInflater.from(context)
            .inflate(R.layout.widget_schedule, null)
        assertNotNull(view)
    }

    @Test
    fun `remote views apply`() {
        val context = RuntimeEnvironment.getApplication()
        val remoteViews = RemoteViews(context.packageName, R.layout.widget_schedule)
        val view = remoteViews.apply(context, FrameLayout(context))
        assertNotNull(view)
    }
}
