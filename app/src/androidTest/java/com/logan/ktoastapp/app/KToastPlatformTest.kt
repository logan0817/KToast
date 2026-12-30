package com.logan.ktoastapp.app

import android.content.Context
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.rules.activityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoastapp.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.hamcrest.Matchers.sameInstance
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class KToastPlatformTest {
    val rule = activityScenarioRule<MainActivity>()
    @get:Rule val rules = RuleChain.outerRule(rule).around(WindowFailureDiagnosticsRule())
    private var scope: ToastScope? = null

    @After fun cleanup() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            scope?.close()
            KToast.cancelAll()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun imeAvoidancePlacesEntireContentAboveVisibleKeyboard() {
        val imeVisible = CountDownLatch(1)
        lateinit var editor: EditText
        lateinit var content: View
        lateinit var observer: ViewTreeObserver.OnPreDrawListener
        val imeState = AtomicReference("No editor frame")
        rule.scenario.onActivity { host ->
            editor = EditText(host)
            host.setContentView(FrameLayout(host).apply { addView(editor) })
            editor.requestFocus()
            observer = ViewTreeObserver.OnPreDrawListener {
                val keyboard = editor.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
                imeState.set("attached=${editor.isAttachedToWindow} windowFocus=${editor.hasWindowFocus()} editorFocus=${editor.hasFocus()} ime=$keyboard")
                if (keyboard > 0) {
                    imeVisible.countDown()
                }
                true
            }
            editor.viewTreeObserver.addOnPreDrawListener(observer)
        }
        val visible = try {
            // ActivityScenario 的 RESUMED 不保证窗口已有焦点；过早 show 会被系统取消。
            // Espresso 等待可交互窗口后点击；点击本身不保证系统发起 IME 显示请求。
            onView(sameInstance(editor)).perform(click())
            rule.scenario.onActivity { host ->
                assertTrue("IME fixture requires an attached, focused editor",
                    editor.isAttachedToWindow && editor.hasWindowFocus() && editor.hasFocus())
                host.window.insetsController!!.show(WindowInsets.Type.ime())
            }
            imeVisible.await(5L, TimeUnit.SECONDS)
        } finally {
            rule.scenario.onActivity {
                val keyboard = editor.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
                imeState.set("${imeState.get()}; finalAttached=${editor.isAttachedToWindow} finalWindowFocus=${editor.hasWindowFocus()} finalEditorFocus=${editor.hasFocus()} finalIme=$keyboard")
                editor.viewTreeObserver.removeOnPreDrawListener(observer)
            }
        }
        assertTrue("IME did not become visible: ${imeState.get()}", visible)
        rule.scenario.onActivity { host ->
            scope = ToastScope.create(host)
            scope!!.showView("above IME", { animated = false; avoidIme = true }) { context ->
                TextView(context).apply { text = "above IME" }.also { content = it }
            }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        rule.scenario.onActivity { host ->
            val root = content.rootView
            assertTrue(root.isAttachedToWindow)
            val location = IntArray(2)
            root.getLocationOnScreen(location)
            val keyboard = host.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom
            assertTrue("IME disappeared before content geometry was checked", keyboard > 0)
            val bottom = host.windowManager.currentWindowMetrics.bounds.bottom
            assertTrue("Content overlaps IME", location[1] + root.height <= bottom - keyboard)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun recommendedTimeoutKeepsScopeVisibleBeyondLegacyShortDuration() {
        // 仅在显式配置的专用模拟器上执行；不修改使用方手机的无障碍设置。
        assumeTrue(InstrumentationRegistry.getArguments().getString("accessibilityTimeoutFixture") == "true")
        val dismissed = CountDownLatch(1)
        lateinit var handle: ToastHandle
        rule.scenario.onActivity { host ->
            val manager = host.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            assertTrue(manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_TEXT) >= 5000)
            scope = ToastScope.create(host)
            handle = scope!!.show("recommended timeout") { animated = false }.onFinished { dismissed.countDown() }
        }
        assertFalse("Scope ignored recommended timeout", dismissed.await(2500L, TimeUnit.MILLISECONDS))
        rule.scenario.onActivity {
            assertEquals(ToastState.SHOWING, handle.state)
            assertTrue(handle.cancel())
            assertEquals(0L, dismissed.count)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun extendedSystemToastRemainsCancelableUntilPlatformDismissal() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("accessibilityTimeoutFixture") == "true")
        val dismissed = CountDownLatch(1)
        val manager = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(AccessibilityManager::class.java)
        assertTrue(manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_TEXT) >= 5000)
        // 2.0 只在无前台宿主时走系统端口。显式创建真实系统 Toast，在前台验证延长时长和取消。
        lateinit var native: com.logan.ktoast.internal.SystemToast
        val shown = CountDownLatch(1)
        rule.scenario.onActivity { host ->
            native = com.logan.ktoast.internal.AndroidSystemToast.create(host.application, toastSpec("extended system toast"))
            assertTrue(native.displayMillis >= 5000)
            native.show(shown::countDown, dismissed::countDown)
        }
        try {
            assertTrue(shown.await(10, TimeUnit.SECONDS))
            assertFalse(dismissed.await(2500, TimeUnit.MILLISECONDS))
        } finally { rule.scenario.onActivity { native.release(true) } }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun customButtonUsesInteractiveRecommendedTimeout_withoutBubbleCancel() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("interactiveTimeoutFixture") == "true")
        val dismissed = CountDownLatch(1)
        lateinit var handle: ToastHandle
        lateinit var button: Button
        var clicks = 0
        rule.scenario.onActivity { host ->
            val manager = host.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            // 只延长交互提示，确保普通文字时长不会掩盖控件标记缺失。
            assertEquals(2000, manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_TEXT))
            assertTrue(manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_CONTROLS) >= 5000)
            scope = ToastScope.create(host)
            handle = scope!!.showView("custom action", { animated = false; interactive = true }) { context ->
                Button(context).apply { text = "操作"; setOnClickListener { clicks++ } }.also { button = it }
            }.onFinished { dismissed.countDown() }
        }
        assertFalse("Custom button ignored interactive timeout", dismissed.await(2500L, TimeUnit.MILLISECONDS))
        rule.scenario.onActivity {
            assertEquals(ToastState.SHOWING, handle.state)
            assertTrue(button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
            assertEquals(1, clicks)
            assertFalse(handle.isFinished)
            assertTrue(handle.cancel())
            assertEquals(0L, dismissed.count)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun customPlainTextDoesNotUseInteractiveTimeout() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("interactiveTimeoutFixture") == "true")
        val dismissed = CountDownLatch(1)
        lateinit var handle: ToastHandle
        rule.scenario.onActivity { host ->
            val manager = host.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            assertEquals(2000, manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_TEXT))
            assertTrue(manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_CONTROLS) >= 5000)
            scope = ToastScope.create(host)
            handle = scope!!.showView("plain custom", { animated = false }) { context ->
                TextView(context).apply { text = "plain custom" }
            }.onFinished { dismissed.countDown() }
        }
        assertTrue("Plain text incorrectly used interactive timeout", dismissed.await(5L, TimeUnit.SECONDS))
        assertEquals(ToastEndReason.COMPLETED, handle.result?.reason)
    }
}
