package dev.groceryledger

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import dev.groceryledger.domain.money.Money
import dev.groceryledger.widget.GroceryWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GroceryWidgetProviderTest {
    @Test
    fun buildsTheWidgetViewsWithAddAndScanActionsAndThemeColors() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shadowApp = shadowOf(context as Application)

        val views = GroceryWidgetProvider.buildViews(context, todayTotalPaise = 12_345)
        assertNotNull(views)

        val root = views.apply(context, FrameLayout(context))
        val titleView = root.findViewById<TextView>(R.id.widget_title)
        val totalView = root.findViewById<TextView>(R.id.widget_total)
        val addView = root.findViewById<TextView>(R.id.widget_add)
        val scanView = root.findViewById<TextView>(R.id.widget_scan)
        val background = root.background as GradientDrawable

        assertEquals(context.getString(R.string.app_name), titleView.text.toString())
        assertTrue(totalView.text.toString().contains(Money.format(12_345)))
        assertEquals(context.getString(R.string.widget_add_item), addView.text.toString())
        assertEquals(context.getString(R.string.widget_scan_bill), scanView.text.toString())
        assertEquals(context.getString(R.string.widget_description), root.contentDescription.toString())
        assertEquals(context.getString(R.string.widget_add_description), addView.contentDescription.toString())
        assertEquals(context.getString(R.string.widget_scan_description), scanView.contentDescription.toString())
        assertTrue(root.hasOnClickListeners())
        assertTrue(addView.hasOnClickListeners())
        assertTrue(scanView.hasOnClickListeners())

        val surfaceColor = background.color?.defaultColor
        assertEquals(context.getColor(R.color.widget_surface), surfaceColor)
        assertEquals(context.getColor(R.color.widget_title), titleView.currentTextColor)
        assertEquals(context.getColor(R.color.widget_body), totalView.currentTextColor)
        assertEquals(context.getColor(R.color.widget_accent), addView.currentTextColor)
        assertEquals(context.getColor(R.color.widget_accent), scanView.currentTextColor)

        // Guard against regressions back to the old hardcoded Material purple palette.
        assertNotEquals(0xFFF3EDF7.toInt(), surfaceColor)
        assertNotEquals(0xFF1D1B20.toInt(), titleView.currentTextColor)
        assertNotEquals(0xFF49454F.toInt(), totalView.currentTextColor)
        assertNotEquals(0xFF6750A4.toInt(), addView.currentTextColor)

        assertTrue(root.performClick())
        val rootIntent = shadowApp.nextStartedActivity
        assertNotNull(rootIntent)
        assertEquals(MainActivity::class.java.name, rootIntent.component?.className)
        assertEquals(MainActivity.ACTION_QUICK_ADD, rootIntent.action)
        assertTrue(rootIntent.getBooleanExtra(MainActivity.EXTRA_QUICK_ADD, false))

        assertTrue(addView.performClick())
        val addIntent = shadowApp.nextStartedActivity
        assertNotNull(addIntent)
        assertEquals(MainActivity::class.java.name, addIntent.component?.className)
        assertEquals(MainActivity.ACTION_QUICK_ADD, addIntent.action)
        assertTrue(addIntent.getBooleanExtra(MainActivity.EXTRA_QUICK_ADD, false))

        assertTrue(scanView.performClick())
        val scanIntent = shadowApp.nextStartedActivity
        assertNotNull(scanIntent)
        assertEquals(MainActivity::class.java.name, scanIntent.component?.className)
        assertEquals(MainActivity.ACTION_OPEN_BILL_SCAN, scanIntent.action)
        assertTrue(scanIntent.getBooleanExtra(MainActivity.EXTRA_OPEN_BILL_SCAN, false))
    }

    @Test
    fun resolvesDarkPaletteInNightMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nightConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val nightContext = context.createConfigurationContext(nightConfig)

        val views = GroceryWidgetProvider.buildViews(nightContext, todayTotalPaise = 500)
        val root = views.apply(nightContext, FrameLayout(nightContext))
        val background = root.background as GradientDrawable

        assertEquals(0xFF1A251E.toInt(), background.color?.defaultColor)
        assertEquals(0xFFDFE4DD.toInt(), root.findViewById<TextView>(R.id.widget_title).currentTextColor)
        assertEquals(0xFFC0C9C0.toInt(), root.findViewById<TextView>(R.id.widget_total).currentTextColor)
        assertEquals(0xFF98D5B3.toInt(), root.findViewById<TextView>(R.id.widget_add).currentTextColor)
        assertEquals(0xFF98D5B3.toInt(), root.findViewById<TextView>(R.id.widget_scan).currentTextColor)
    }
}
