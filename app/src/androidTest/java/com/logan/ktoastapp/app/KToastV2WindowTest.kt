package com.logan.ktoastapp.app

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.*
import com.logan.ktoast.lifecycle.toastScope
import com.logan.ktoastapp.LifecycleDemoActivity
import com.logan.ktoastapp.R
import org.hamcrest.Matchers.sameInstance
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class KToastV2WindowTest {
    @get:org.junit.Rule val runtimeFixture = RuntimeFixture()
    @get:Rule val testName = TestName()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val window = WindowHost()
    private lateinit var runtime: AndroidToastRuntime
    private val args get() = InstrumentationRegistry.getArguments()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun launch() = ActivityScenario.launch(LifecycleDemoActivity::class.java)

    // RESUMED 时系统转场可能尚未交付输入焦点。先建立基线，失败时在关闭宿主前保留窗口快照。
    private fun withFocusedHost(test: (ActivityScenario<LifecycleDemoActivity>) -> Unit) {
        launch().use { scenario ->
            try {
                lateinit var host: Activity
                scenario.onActivity { host = it }
                awaitFrame("Host did not receive input focus before submission") {
                    host.hasWindowFocus() && host.window.decorView.isLaidOut
                }
                test(scenario)
            } catch (failure: Throwable) {
                WindowFailureDiagnosticsRule().capture(failure, Description.createTestDescription(javaClass, testName.methodName))
                throw failure
            }
        }
    }

    @Before fun install() = main { runtime = AndroidToastRuntime.install(app, window) }

    @After fun cleanup() = main {
        try {
            assertNull(window.content)
            assertTrue(runtime.isIdle)
            assertEquals(0, runtime.scopeCount)
        } finally {
            runtime.close()
        }
    }

    private fun awaitFrame(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(16)
        } while (SystemClock.uptimeMillis() < deadline)
        fail(description)
    }

    private fun showing(handle: ToastHandle) {
        awaitFrame("No window for request "+handle.id) {
            handle.isFinished || (handle.state == ToastState.SHOWING && window.content?.content?.isLaidOut == true)
        }
        assertEquals("Ended with "+handle.result?.reason, ToastState.SHOWING, handle.state)
    }

    private fun View.bounds(): Rect {
        val pos = IntArray(2)
        getLocationOnScreen(pos)
        return Rect(pos[0], pos[1], pos[0] + width, pos[1] + height)
    }

    @Test fun semanticPanelUsesHostResourcesAndDoesNotStealFocus() {
        withFocusedHost { scenario ->
            lateinit var page: ToastScope
            scenario.onActivity { page = ToastScope.create(it) }
            for (kind in ToastType.values()) {
                val handle = page.show(R.string.app_name) {
                    type = kind
                    animated = false
                    duration = 10.seconds
                    if (kind != ToastType.NORMAL) description = "更改已保存到本机"
                }
                showing(handle)
                scenario.onActivity { host ->
                    val ui = checkNotNull(window.content)
                    val title = host.getString(R.string.app_name)
                    assertEquals(title, ui.title.text.toString())
                    assertEquals(kind == ToastType.NORMAL, ui.icon == null)
                    assertEquals(kind == ToastType.NORMAL, ui.detail == null)
                    ui.icon?.let { assertNotNull(it.drawable) }
                    assertEquals(if (kind == ToastType.NORMAL) title else "$title. 更改已保存到本机",
                        ui.content.contentDescription)
                    val params = ui.content.layoutParams as WindowManager.LayoutParams
                    assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_PANEL, params.type)
                    assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
                    assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
                    assertTrue(host.hasWindowFocus())
                    assertFalse(ui.content.hasWindowFocus())
                    assertEquals(1, ui.title.lineCount)
                }
                handle.cancel()
                instrumentation.waitForIdleSync()
                assertEquals(CANCELED, handle.result?.reason)
                assertEquals(ToastPresentation.WINDOW, handle.result?.presentation)
            }
        }
    }

    @Test fun brandNightAndPerMessageOverridesResolveInOrder() {
        launch().use { scenario ->
            lateinit var handle: ToastHandle
            scenario.onActivity { host ->
                val brand = toastTheme {
                    defaults { styleRes = R.style.KToastTestBrand }
                    style(ToastType.SUCCESS) { textColor = Color.BLUE }
                }
                val page = toastTheme {
                    defaults { textColor = Color.GRAY }
                    style(ToastType.SUCCESS) { textColor = Color.GREEN }
                }
                val spec = toastSpec("Title") { type = ToastType.SUCCESS }
                val night = Configuration(host.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                }
                val dark = host.createConfigurationContext(night)
                val view = ViewRenderer(dark, spec, brand, page)
                val sample = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                view.content.background.setBounds(0, 0, 128, 128)
                view.content.background.draw(Canvas(sample))
                assertEquals(0xFFDDEEFF.toInt(), sample.getPixel(64, 64))
                sample.recycle()
                assertEquals(Color.GREEN, view.title.currentTextColor)
                assertEquals(0.65f, view.widthRatio, 0.001f)
                assertEquals(Color.BLUE, ViewRenderer(host, spec, brand, ToastTheme.Default).title.currentTextColor)
                runtime.theme = brand
                val preset = toastPreset {
                    type = ToastType.SUCCESS
                    style { textColor = Color.MAGENTA; maxLines = 1 }
                }
                val sender = host.toastScope(host.page.viewLifecycleOwner, page)
                handle = sender.show("Saved", preset) {
                    descriptionResource(R.string.app_name)
                    style { textColor = Color.YELLOW; hideIcon() }
                }
            }
            showing(handle)
            scenario.onActivity {
                val ui = checkNotNull(window.content)
                assertEquals(Color.YELLOW, ui.title.currentTextColor)
                assertEquals(1, ui.title.maxLines)
                assertEquals(it.getString(R.string.app_name), ui.detail!!.text.toString())
                assertNull(ui.icon)
            }
        }
    }

    @Test fun clampedPositionUsesSystemBarsAndCutout() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            scenario.onActivity { page = ToastScope.create(it) }
            for (anchor in ToastPosition.values()) {
                val handle = page.warning("请检查网络连接".repeat(24)) {
                    position = anchor
                    offsetYDp = if (anchor == ToastPosition.CENTER) 0f else -1000000f
                    animated = false
                    style { maxWidthRatio = 0.75f; maxLines = 2 }
                }
                showing(handle)
                scenario.onActivity { host ->
                    val decor = host.window.decorView
                    val safe = Rect()
                    if (Build.VERSION.SDK_INT >= 30) {
                        safe.set(host.windowManager.currentWindowMetrics.bounds)
                        val insets = decor.rootWindowInsets
                        // Rect.inset(Insets) 从 API 31 起可用，API 30 也要校验每侧的安全距离。
                        val edges = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                        safe.set(safe.left + edges.left, safe.top + edges.top,
                            safe.right - edges.right, safe.bottom - edges.bottom)
                        if (args.getString("displayCutoutFixture") == "true") {
                            assertTrue(checkNotNull(insets.displayCutout).safeInsetTop > 0)
                        }
                    } else decor.getWindowVisibleDisplayFrame(safe)
                    val ui = checkNotNull(window.content)
                    val box = ui.content.bounds()
                    val geometry = "anchor=$anchor box=$box safe=$safe"
                    assertTrue(geometry, safe.contains(box))
                    assertEquals(geometry, safe.centerX().toDouble(), box.centerX().toDouble(), 1.0)
                    assertTrue(geometry, box.width() <= safe.width() * 0.75f + 1)
                    assertEquals(2, ui.title.lineCount)
                    assertTrue(ui.title.layout.getEllipsisCount(1) > 0)
                    when (anchor) {
                        ToastPosition.TOP -> assertEquals(geometry, safe.top, box.top)
                        ToastPosition.CENTER -> assertEquals(geometry, safe.centerY().toDouble(), box.centerY().toDouble(), 1.0)
                        ToastPosition.BOTTOM -> assertEquals(geometry, safe.bottom, box.bottom)
                    }
                }
                if (anchor == ToastPosition.TOP && args.getString("displayCutoutFixture") == "true") capturePanel("cutout", window)
            }
        }
    }

    @Test fun badResourcesAndExternalRemovalDoNotBlockNextWindow() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            scenario.onActivity { host ->
                page = ToastScope.create(host)
                val bad = page.show("unavailable") { style { styleRes = R.string.app_name } }
                assertEquals(RENDER_FAILED, bad.result?.reason)
                assertEquals(ToastPresentation.NONE, bad.result?.presentation)
                assertTrue(runtime.isIdle)
            }
            val visible = page.error("连接失败")
            showing(visible)
            val next = page.info("重新连接") { delivery = Delivery.Queue }
            scenario.onActivity { it.windowManager.removeViewImmediate(window.content!!.content) }
            showing(next)
            assertEquals(HOST_UNAVAILABLE, visible.result?.reason)
            assertEquals(ToastPresentation.WINDOW, visible.result?.presentation)
            scenario.onActivity { assertEquals("重新连接", window.content!!.title.text.toString()) }
        }
    }

    @Test fun replacementAndRecreationDetachOldViews() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            lateinit var root: View
            scenario.onActivity { page = ToastScope.create(it) }
            val first = page.info("正在同步")
            showing(first)
            scenario.onActivity { root = window.content!!.content }
            val current = page.success("同步完成") { description = "已更新 12 条记录"; duration = 10.seconds }
            showing(current)
            assertEquals(REPLACED, first.result?.reason)
            scenario.onActivity {
                assertFalse(root.isAttachedToWindow)
                root = window.content!!.content
            }
            awaitFrame("Entry animation did not finish") { root.alpha == 1f && root.scaleX == 1f }
            capturePanel("success", window)
            scenario.recreate()
            scenario.onActivity {
                assertFalse(root.isAttachedToWindow)
                assertTrue(page.isClosed)
                assertEquals(OWNER_STOPPED, current.result?.reason)
                assertNull(window.content)
                page = ToastScope.create(it)
            }
            // 覆盖页面启动可能慢于默认的两秒。让生命周期停止先于自然到期。
            val after = page.show("新页面") { duration = 60.seconds }
            showing(after)
            scenario.whileActivityStopped {
                assertEquals(OWNER_STOPPED, after.result?.reason)
                main { assertNull(window.content) }
            }
        }
    }

    @Test fun rotatingTheHostClosesTheOldPageAndUsesNewBounds() {
        launch().use { scenario ->
            lateinit var original: Activity
            lateinit var page: ToastScope
            var initialOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            scenario.onActivity {
                original = it
                initialOrientation = it.requestedOrientation
                page = ToastScope.create(it)
            }
            val old = page.show("旋转前") { duration = 30.seconds }
            showing(old)
            lateinit var oldRoot: View
            var fromPortrait = false
            scenario.onActivity {
                oldRoot = window.content!!.content
                fromPortrait = it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                it.requestedOrientation = if (fromPortrait) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            awaitFrame("Activity did not rotate") {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any {
                    val decor = it.window.decorView
                    it is LifecycleDemoActivity && it !== original && it.hasWindowFocus() &&
                        (if (fromPortrait) decor.width > decor.height else decor.width < decor.height)
                }
            }
            scenario.onActivity {
                assertFalse(oldRoot.isAttachedToWindow)
                assertTrue(page.isClosed)
                assertEquals(OWNER_STOPPED, old.result?.reason)
                page = ToastScope.create(it)
            }
            val fresh = page.success("旋转后") { animated = false; duration = 30.seconds }
            showing(fresh)
            scenario.onActivity {
                val visible = Rect()
                it.window.decorView.getWindowVisibleDisplayFrame(visible)
                val panel = window.content!!.content.bounds()
                assertTrue("rotated panel=$panel visible=$visible", visible.contains(panel))
                // 结束 Activity 后才恢复方向可能导致下个测试刚创建的宿主被配置变更销毁。
                it.requestedOrientation = initialOrientation
            }
            awaitFrame("Host orientation was not restored") {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any {
                    val decor = it.window.decorView
                    it is LifecycleDemoActivity && it.hasWindowFocus() &&
                        (if (fromPortrait) decor.width < decor.height else decor.width > decor.height)
                }
            }
            assertTrue(page.isClosed)
            assertEquals(OWNER_STOPPED, fresh.result?.reason)
        }
    }

    @Test fun naturalExitReleasesBeforeNextMountAndHonorsRecommendedTimeout() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            val extended = args.getString("accessibilityTimeoutFixture") == "true"
            scenario.onActivity {
                if (extended) {
                    check(Build.VERSION.SDK_INT >= 29)
                    val manager = it.getSystemService(AccessibilityManager::class.java)
                    assertTrue(manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_TEXT) >= 5000)
                }
                page = ToastScope.create(it)
            }
            val first = page.show("短提示") { duration = if (extended) 2.seconds else 600.milliseconds }
            val ended = CountDownLatch(1)
            first.onFinished { ended.countDown() }
            showing(first)
            lateinit var old: View
            scenario.onActivity { old = window.content!!.content }
            val next = page.info("继续") { delivery = Delivery.Queue; maxWait = 60.seconds }
            if (extended) {
                assertFalse(ended.await(2500, java.util.concurrent.TimeUnit.MILLISECONDS))
                assertEquals(ToastState.SHOWING, first.state)
                assertEquals(ToastState.PENDING, next.state)
            }
            assertTrue(ended.await(65, SECONDS))
            showing(next)
            assertEquals(COMPLETED, first.result?.reason)
            scenario.onActivity { assertFalse(old.isAttachedToWindow) }
        }
    }

    @Test fun lostExitCallbackAndReleaseFailureCannotEndTheNextSession() {
        lateinit var late: () -> Unit
        var releases = 0
        val delayed = object : PagePresentation by window {
            override fun exit(session: SessionRef, done: () -> Unit) { late = done }
            override fun release(session: SessionRef) {
                window.release(session)
                if (++releases == 1) throw IllegalStateException("release failed")
            }
        }
        main {
            runtime.close()
            runtime = AndroidToastRuntime.install(app, delayed)
        }
        launch().use { scenario ->
            lateinit var page: ToastScope
            scenario.onActivity { page = ToastScope.create(it) }
            val first = page.success("完成") { duration = 300.milliseconds }
            val second = page.info("下一条") { delivery = Delivery.Queue; duration = 10.seconds; maxWait = 60.seconds }
            val ended = CountDownLatch(1)
            first.onFinished { ended.countDown() }
            assertTrue(ended.await(65, SECONDS))
            assertEquals(COMPLETED, first.result?.reason)
            showing(second)
            scenario.onActivity {
                late()
                assertEquals(1, releases)
                assertEquals(ToastState.SHOWING, second.state)
                assertEquals("下一条", window.content!!.title.text.toString())
            }
        }
        assertEquals(2, releases)
    }

    @Test @SdkSuppress(minSdkVersion = 30)
    fun liveImeMovesExistingPanelAndKeepsEditorFocused() {
        withFocusedHost { scenario ->
            lateinit var editor: EditText
            lateinit var host: Activity
            lateinit var page: ToastScope
            scenario.onActivity {
                host = it
                editor = EditText(it).apply { hint = "输入收件人" }
                it.setContentView(FrameLayout(it).apply {
                    setBackgroundColor(Color.WHITE)
                    setPadding(32, 160, 32, 0)
                    addView(editor, FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
                })
                it.window.insetsController!!.hide(WindowInsets.Type.ime())
                page = ToastScope.create(it)
            }
            awaitFrame("Editor window lacks focus or IME is still visible before submission") {
                editor.hasWindowFocus() && editor.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == false
            }
            val handle = page.warning("收件人不能为空") { avoidIme = true; animated = false; duration = 30.seconds }
            showing(handle)
            lateinit var panel: View
            var bottom = 0
            main {
                panel = window.content!!.content
                bottom = panel.bounds().bottom
            }
            onView(sameInstance(editor)).perform(click())
            main { host.window.insetsController!!.show(WindowInsets.Type.ime()) }
            awaitFrame("Panel overlaps keyboard") {
                val height = editor.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom
                val y = panel.bounds().bottom
                height > 0 && y < bottom && y <= host.windowManager.currentWindowMetrics.bounds.bottom - height
            }
            capturePanel("ime", window)
            main {
                assertTrue(editor.hasWindowFocus() && editor.hasFocus())
                assertSame(panel, window.content!!.content)
                assertEquals(ToastState.SHOWING, handle.state)
                host.window.insetsController!!.hide(WindowInsets.Type.ime())
            }
            awaitFrame("Panel did not return to original position") { panel.bounds().bottom == bottom }
        }
    }
}
