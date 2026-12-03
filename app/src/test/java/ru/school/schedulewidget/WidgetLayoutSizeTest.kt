package ru.school.schedulewidget

import android.app.Application
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "xxhdpi")
class WidgetLayoutSizeTest {

    @Test
    fun measureWidgetHeight() {
        val context = RuntimeEnvironment.getApplication()
        val density = context.resources.displayMetrics.density

        val root = LayoutInflater.from(context).inflate(R.layout.widget_schedule, null)
        root.findViewById<View>(R.id.widget_prev).visibility = View.VISIBLE
        root.findViewById<View>(R.id.widget_next).visibility = View.VISIBLE
        root.findViewById<View>(R.id.widget_rows).visibility = View.VISIBLE
        root.findViewById<View>(R.id.widget_empty).visibility = View.GONE

        val rowIds = intArrayOf(
            R.id.row1, R.id.row2, R.id.row3, R.id.row4,
            R.id.row5, R.id.row6, R.id.row7
        )
        rowIds.forEachIndexed { index, id ->
            root.findViewById<View>(id).visibility =
                if (index < 2) View.VISIBLE else View.GONE
        }

        val subjectIds = intArrayOf(R.id.row1Subject, R.id.row2Subject)
        val timeIds = intArrayOf(R.id.row1Time, R.id.row2Time)
        val markIds = intArrayOf(R.id.row1Mark, R.id.row2Mark)

        repeat(2) { i ->
            root.findViewById<TextView>(timeIds[i]).text = "1 ч 10 мин"
            root.findViewById<TextView>(subjectIds[i]).text = "Математика"
            root.findViewById<TextView>(markIds[i]).apply {
                text = "5·4"
                visibility = View.VISIBLE
            }
        }
        root.findViewById<TextView>(R.id.widget_title).text = "Сегодня, 2 декабря"
        root.findViewById<TextView>(R.id.widget_subtitle).text = "1/4 · Сейчас: Математика"

        val widthPx = (250 * density).toInt()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        println("WIDGET_HEIGHT_DP_2ROWS=" + (root.measuredHeight / density))

        root.findViewById<View>(R.id.row3).visibility = View.VISIBLE
        root.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        println("WIDGET_HEIGHT_DP_3ROWS=" + (root.measuredHeight / density))
    }
}
