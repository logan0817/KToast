package com.logan.ktoastapp.app

import android.view.View
import android.view.WindowInsets
import android.widget.TextView
import androidx.test.ext.junit.rules.activityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoastapp.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KToastWindowTest {
    val rule = activityScenarioRule<MainActivity>()
    @get:Rule val rules = RuleChain.outerRule(rule).around(WindowFailureDiagnosticsRule())
    private var scope: ToastScope? = null

    @After fun cleanup() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { scope?.close() }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun cutoutFixtureKeepsEntireContentInsideSafeArea() {
        org.junit.Assume.assumeTrue(
            InstrumentationRegistry.getArguments().getString("displayCutoutFixture") == "true"
        )
        lateinit var content: View
        rule.scenario.onActivity { host ->
            val cutout = host.window.decorView.rootWindowInsets.displayCutout
            assertNotNull("Dedicated cutout fixture is missing", cutout)
            assertTrue(cutout!!.safeInsetTop > 0)
            scope = ToastScope.create(host)
            scope!!.showView("cutout", {
                position = ToastPosition.TOP
                offsetYDp = -10000f
                animated = false
            }) { context -> TextView(context).apply { text = "cutout" }.also { content = it } }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        rule.scenario.onActivity { host ->
            val root = content.rootView
            val bounds = host.windowManager.currentWindowMetrics.bounds
            val safe = host.window.decorView.rootWindowInsets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            val location = IntArray(2)
            root.getLocationOnScreen(location)
            assertTrue(root.isAttachedToWindow)
            assertEquals(bounds.left + safe.left + (bounds.width() - safe.left - safe.right - root.width) / 2, location[0])
            assertEquals(bounds.top + safe.top, location[1])
            assertTrue(location[0] + root.width <= bounds.right - safe.right)
            assertTrue(location[1] + root.height <= bounds.bottom - safe.bottom)
        }
    }

}
