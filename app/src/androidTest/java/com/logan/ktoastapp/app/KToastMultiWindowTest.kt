package com.logan.ktoastapp.app

import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import androidx.test.ext.junit.rules.activityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import kotlin.time.Duration.Companion.seconds
import com.logan.ktoastapp.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KToastMultiWindowTest {
    @get:Rule val rule = activityScenarioRule<MainActivity>()
    private var scope: ToastScope? = null
    private var enteredFreeform = false
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }.also {
                check(!it.contains("Error:") && !it.contains("Exception")) { it }
            }

    private fun windowMode(mode: Int) {
        val packageName = instrumentation.targetContext.packageName
        require(packageName.matches(Regex("[A-Za-z0-9_.]+")))
        shell("am start -W --windowingMode $mode --activity-single-top -n $packageName/com.logan.ktoastapp.MainActivity")
        instrumentation.waitForIdleSync()
    }

    @After fun cleanup() {
        instrumentation.runOnMainSync { scope?.close() }
        if (enteredFreeform) windowMode(1)
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun freeformFixtureUsesHostBounds_andHandlesTaskResize() {
        // 只在显式启用自由窗口的专用模拟器运行，不修改日常设备的开发者设置。
        assumeTrue(InstrumentationRegistry.getArguments().getString("multiWindowFixture") == "true")
        enteredFreeform = true
        windowMode(5)
        var taskId = 0
        lateinit var fixtureBounds: Rect
        rule.scenario.onActivity { host ->
            taskId = host.taskId
            val maximum = host.windowManager.maximumWindowMetrics.bounds
            fixtureBounds = Rect(
                maximum.left + maximum.width() / 4,
                maximum.top + maximum.height() / 4,
                maximum.right - maximum.width() / 4,
                maximum.bottom - maximum.height() / 4
            )
        }
        // 部分系统切入自由窗口仍保留全屏大小；显式建立非全屏夹具并等待窗口指标更新。
        shell("am task resize $taskId ${fixtureBounds.left} ${fixtureBounds.top} ${fixtureBounds.right} ${fixtureBounds.bottom}")
        val fixtureDeadline = SystemClock.uptimeMillis() + 5_000L
        var fixtureReady = false
        while (!fixtureReady && SystemClock.uptimeMillis() < fixtureDeadline) {
            rule.scenario.onActivity { host ->
                val bounds = host.windowManager.currentWindowMetrics.bounds
                val maximum = host.windowManager.maximumWindowMetrics.bounds
                // 初始自由窗口也可能小于全屏。等显式 resize 及随后的 Activity 重建、布局完成。
                // 系统会按最小窗口宽度扩展右边缘，不能用请求宽度判断是否完成。
                val decor = host.window.decorView
                fixtureReady = host.isInMultiWindowMode && bounds.width() < maximum.width() &&
                    bounds.left > maximum.left && bounds.top == fixtureBounds.top &&
                    bounds.height() == fixtureBounds.height() && decor.isAttachedToWindow &&
                    decor.width == bounds.width() && decor.height == bounds.height()
            }
            if (!fixtureReady) SystemClock.sleep(16L)
        }
        assertTrue("Fixture did not establish non-fullscreen task bounds", fixtureReady)
        lateinit var content: View
        lateinit var originalHost: MainActivity
        lateinit var originalBounds: Rect
        lateinit var originalScope: ToastScope
        fun show(page: ToastScope) = page.showView("freeform", {
            duration = 30.seconds
            position = ToastPosition.TOP
            offsetYDp = -10000f
            maxWidthRatio = 0.8f
            animated = false
        }) { context ->
            View(context).apply { minimumWidth = 2000; minimumHeight = 2000 }.also { content = it }
        }
        lateinit var handle: ToastHandle
        rule.scenario.onActivity { host ->
            originalHost = host
            assertTrue("Fixture did not enter multi-window", host.isInMultiWindowMode)
            originalBounds = Rect(host.windowManager.currentWindowMetrics.bounds)
            val maximum = host.windowManager.maximumWindowMetrics.bounds
            assertTrue(originalBounds.width() < maximum.width())
            assertTrue(originalBounds.left > maximum.left)
            originalScope = ToastScope.create(host).also { scope = it }
            handle = show(originalScope)
        }
        awaitPanel(handle) { content }
        rule.scenario.onActivity {
            assertSame(originalHost, it)
            assertInsideHost(it, content)
        }

        shell("am task resize $taskId 60 200 1020 1600")
        val deadline = SystemClock.uptimeMillis() + 5_000L
        var resized = false
        while (!resized && SystemClock.uptimeMillis() < deadline) {
            rule.scenario.onActivity { host ->
                resized = host.windowManager.currentWindowMetrics.bounds.width() != originalBounds.width()
            }
            if (!resized) SystemClock.sleep(16L)
        }
        assertTrue("Task did not resize", resized)
        rule.scenario.onActivity { host ->
            assertTrue(host.isInMultiWindowMode)
            if (host !== originalHost) {
                assertTrue(originalScope.isClosed)
                assertTrue(handle.result?.reason in setOf(ToastEndReason.OWNER_STOPPED, ToastEndReason.OWNER_DESTROYED, ToastEndReason.HOST_UNAVAILABLE))
                scope = ToastScope.create(host)
                handle = show(checkNotNull(scope))
            } else {
                assertFalse(originalScope.isClosed)
                assertEquals(ToastState.SHOWING, handle.state)
            }
        }
        awaitPanel(handle) { content }
        rule.scenario.onActivity {
            assertEquals(ToastState.SHOWING, handle.state)
            assertInsideHost(it, content)
        }
    }

    private fun awaitPanel(handle: ToastHandle, content: () -> View) {
        val deadline = SystemClock.uptimeMillis() + 5_000L
        do {
            var ready = false
            instrumentation.runOnMainSync {
                assertFalse("Panel ended before layout: " + handle.result?.reason, handle.isFinished)
                if (handle.state == ToastState.SHOWING) {
                    val root = content().rootView
                    ready = root.isAttachedToWindow && root.isLaidOut && !root.isLayoutRequested
                }
            }
            if (ready) return
            SystemClock.sleep(16L)
        } while (SystemClock.uptimeMillis() < deadline)
        fail("Panel did not attach and finish layout: " + handle.state)
    }

    private fun assertInsideHost(host: MainActivity, content: View) {
        val root = content.rootView
        val bounds = host.windowManager.currentWindowMetrics.bounds
        val safe = host.window.decorView.rootWindowInsets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        assertTrue(root.isAttachedToWindow)
        assertTrue(root.width > 0 && root.width <= ((bounds.width() - safe.left - safe.right) * 0.8f + 0.5f).toInt())
        assertEquals(bounds.left + safe.left + (bounds.width() - safe.left - safe.right - root.width) / 2, location[0])
        assertEquals(bounds.top + safe.top, location[1])
        assertTrue(location[0] + root.width <= bounds.right - safe.right)
        assertTrue(location[1] + root.height <= bounds.bottom - safe.bottom)
    }
}
