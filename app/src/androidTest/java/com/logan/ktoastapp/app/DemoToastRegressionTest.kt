package com.logan.ktoastapp.app

import android.os.Build
import android.os.Handler
import android.view.View
import androidx.test.ext.junit.rules.activityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoastapp.MainActivity
import com.logan.ktoastapp.R
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class DemoToastRegressionTest {
    @get:Rule val rule = activityScenarioRule<MainActivity>()

    @After fun cleanup() = InstrumentationRegistry.getInstrumentation().runOnMainSync { KToast.cancelAll() }

    @Test fun repeatedClickOnlyCurrentRoundCanReportSuccess() {
        rule.scenario.onActivity { host ->
            val business = KToast.show("business") { delay = 60.seconds; group = "unrelated" }
            val (first, stale) = startRound(host)
            val (second, current) = startRound(host)
            assertEquals(ToastEndReason.CANCELED, first.result?.reason)
            assertCallbackRemoved(host, stale)
            stale.run()
            assertSame(second, field(host, "delayedTask"))
            assertSame(current, field(host, "delayedCancelCallback"))
            current.run()
            assertEquals(ToastEndReason.CANCELED, second.result?.reason)
            stale.run()
            assertRoundCleared(host)
            assertEquals(ToastState.PENDING, business.state)
        }
    }

    @Test fun clearIncludesBothScopesAndPendingFeedback() {
        rule.scenario.onActivity { host ->
            val global = KToast.show("global") { delay = 60.seconds }
            val (task, callback) = startRound(host)
            host.findViewById<View>(R.id.btnCancelAll).performClick()
            assertCallbackRemoved(host, callback)
            callback.run()
            assertRoundCleared(host)
            assertEquals(ToastEndReason.CANCELED, task.result?.reason)
            assertEquals(ToastEndReason.CANCELED, global.result?.reason)
        }
    }

    @Test fun recreationDoesNotCancelOtherBusiness() {
        lateinit var task: ToastHandle
        lateinit var global: ToastHandle
        rule.scenario.onActivity { host ->
            task = startRound(host).first
            global = KToast.info("global") { delay = 60.seconds }
        }
        rule.scenario.recreate()
        rule.scenario.onActivity {
            assertRoundCleared(it)
            assertTrue(task.isFinished)
            assertEquals(ToastState.PENDING, global.state)
        }
    }

    @Test fun demoButtonsUseTheProductionRuntime() {
        rule.scenario.onActivity { host ->
            val scope = field(host, "pageToastScope") as ToastScope
            for (id in listOf(R.id.btnJava, R.id.btnCustomFactory, R.id.btnCustomFactoryXml,
                    R.id.btnAppExtSuccess, R.id.btnAppExtError, R.id.btnAppExtWarning)) {
                assertTrue(host.findViewById<View>(id).performClick())
                val next = scope.show("queued") { delivery = Delivery.Queue }
                assertEquals(ToastState.PENDING, next.state)
                scope.cancelAll()
                assertEquals(ToastEndReason.CANCELED, next.result?.reason)
            }
        }
    }

    private fun startRound(activity: MainActivity): Pair<ToastHandle, Runnable> {
        activity.findViewById<View>(R.id.btnDelayedCancel).performClick()
        return (field(activity, "delayedTask") as ToastHandle) to
            (field(activity, "delayedCancelCallback") as Runnable)
    }

    private fun assertRoundCleared(activity: MainActivity) {
        assertNull(field(activity, "delayedTask"))
        assertNull(field(activity, "delayedCancelCallback"))
    }

    private fun assertCallbackRemoved(activity: MainActivity, callback: Runnable) {
        if (Build.VERSION.SDK_INT >= 29) {
            assertFalse((field(activity, "demoHandler") as Handler).hasCallbacks(callback))
        }
    }

    // 仅测试访问演示轮次，避免为驱动延时回归给 Activity 增加公开接口。
    private fun field(activity: MainActivity, name: String): Any? =
        MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(activity)
}
