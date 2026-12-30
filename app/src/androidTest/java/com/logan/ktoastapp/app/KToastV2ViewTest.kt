package com.logan.ktoastapp.app

import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.AndroidToastRuntime
import com.logan.ktoastapp.LifecycleDemoActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class KToastV2ViewTest {
    @get:org.junit.Rule val runtimeFixture = RuntimeFixture()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var runtime: AndroidToastRuntime
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun launch() = ActivityScenario.launch(LifecycleDemoActivity::class.java)
    @Before fun install() = main {
        runtime = AndroidToastRuntime.install(instrumentation.targetContext.applicationContext as android.app.Application)
    }
    @After fun cleanup() = main {
        try {
            assertEquals(0, runtime.scopeCount)
            assertTrue(runtime.isIdle)
        } finally { runtime.close() }
    }

    private fun await(detail: () -> String = { "" }, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8000
        do {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(16)
        } while (SystemClock.uptimeMillis() < end)
        fail("Custom panel did not settle: " + detail())
    }

    @Test fun workerSubmissionCreatesOnlyAtMountAndReleasesBeforeNextFactory() {
        launch().use { scenario ->
            lateinit var host: LifecycleDemoActivity
            lateinit var page: ToastScope
            scenario.onActivity { host = it; page = ToastScope.create(it) }
            val blocker = page.info("blocker") { duration = 60.seconds }
            val events = mutableListOf<String>()
            lateinit var child: TextView
            val factory = object : ToastViewFactory {
                override fun create(context: Context): View {
                    assertSame(host, context)
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    events.add("create")
                    child = TextView(context).apply { text = "短消息" }
                    return child
                }
                override fun release(view: View) {
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    assertSame(child, view)
                    assertNull(view.parent)
                    assertFalse(view.isAttachedToWindow)
                    events.add("release")
                }
            }
            val options = ToastViewOptions().apply {
                delivery = Delivery.Queue
                duration = 30.seconds
                animated = false
                maxWidthRatio = 0.5f
            }
            val canceled = page.showView("never", options, factory)
            canceled.cancel()
            val handle = page.showView("保存完成", options, factory)
            val next = page.showView("next", options, factory)
            main {
                assertEquals(CANCELED, canceled.result?.reason)
                assertTrue(events.isEmpty())
                blocker.cancel()
            }
            val safe = Rect()
            val box = Rect()
            val pos = IntArray(2)
            fun awaitPanel(previousWidth: Int) {
                await({ "state=${handle.state} previousWidth=$previousWidth box=$box safe=$safe" }) {
                    if (handle.state != ToastState.SHOWING || !child.isAttachedToWindow) return@await false
                    val root = child.rootView
                    host.window.decorView.getWindowVisibleDisplayFrame(safe)
                    root.getLocationOnScreen(pos)
                    box.set(pos[0], pos[1], pos[0] + root.width, pos[1] + root.height)
                    !root.isLayoutRequested && root.height > 0 && root.width > previousWidth &&
                        root.width <= safe.width() / 2 + 1 &&
                        kotlin.math.abs(box.centerX() - safe.centerX()) <= 1 && safe.contains(box)
                }
            }
            // SHOWING 表示已附着。先确认短文本的实际位置，改文案后再按同一帧的可见区域验收。
            awaitPanel(0)
            val initialWidth = box.width()
            main {
                val root = child.rootView
                assertEquals("保存完成", root.contentDescription)
                val flags = (root.layoutParams as WindowManager.LayoutParams).flags
                assertTrue(flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
                child.text = "重新测量后的自定义内容".repeat(4)
            }
            awaitPanel(initialWidth)
            handle.cancel()
            await { next.state == ToastState.SHOWING }
            main {
                assertEquals(listOf("create", "release", "create"), events)
                host.windowManager.removeViewImmediate(child.rootView)
            }
            await { next.isFinished }
            assertEquals(HOST_UNAVAILABLE, next.result?.reason)
            assertEquals(listOf("create", "release", "create", "release"), events)
        }
    }

    @Test fun factoryAndMeasurementFailuresReturnOnlyOwnedViewsAndKeepQueueUsable() {
        launch().use { scenario ->
            scenario.onActivity { host ->
                val page = ToastScope.create(host)
                val parent = FrameLayout(host)
                val borrowed = TextView(host).also { parent.addView(it) }
                val invalid = page.showView("borrowed") { borrowed }
                assertEquals(RENDER_FAILED, invalid.result?.reason)
                assertSame(parent, borrowed.parent)
                assertEquals(RENDER_FAILED, page.showView("error") { error("create") }.result?.reason)
                var releases = 0
                val bad = page.showView("measure", object : ToastViewFactory {
                    override fun create(context: Context) = object : View(context) {
                        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = error("measure")
                    }
                    override fun release(view: View) {
                        assertNull(view.parent)
                        releases++
                        error("release")
                    }
                })
                assertEquals(RENDER_FAILED, bad.result?.reason)
                assertEquals(ToastPresentation.NONE, bad.result?.presentation)
                assertEquals(1, releases)
                assertTrue(runtime.isIdle)
                val valid = page.showView("after error") { TextView(it).apply { text = "ok" } }
                assertTrue(valid.cancel())
                assertEquals(CANCELED, valid.result?.reason)
            }
        }
    }
}
