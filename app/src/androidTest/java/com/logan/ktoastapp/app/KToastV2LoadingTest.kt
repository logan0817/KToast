package com.logan.ktoastapp.app

import android.app.Application
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.ToastState.*
import com.logan.ktoast.internal.AndroidToastRuntime
import com.logan.ktoast.internal.WindowHost
import com.logan.ktoast.lifecycle.toastScope
import com.logan.ktoastapp.LifecycleDemoActivity
import com.logan.ktoastapp.R
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.text.NumberFormat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class KToastV2LoadingTest {
    @get:org.junit.Rule val runtimeFixture = RuntimeFixture()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val window = WindowHost()
    private lateinit var runtime: AndroidToastRuntime
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun launch() = ActivityScenario.launch(LifecycleDemoActivity::class.java)

    @Before fun install() = main { runtime = AndroidToastRuntime.install(app, window) }

    @After fun cleanup() = main {
        try {
            assertNull(window.content)
            assertTrue(runtime.isIdle)
            assertEquals(0, runtime.scopeCount)
        } finally { runtime.close() }
    }

    private fun await(description: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10000
        do {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(16)
        } while (SystemClock.uptimeMillis() < end)
        fail(description)
    }

    private fun showing(handle: ToastHandle) = await("Missing panel for " + handle.id) {
        val root = window.content?.content
        handle.state == SHOWING && root != null && root.isAttachedToWindow && root.isLaidOut && root.alpha == 1f
    }

    private fun checkPositionAndCapture(name: String) {
        val xy = IntArray(2)
        val safe = Rect()
        await("Panel is not centered in the safe area after " + name) {
            val root = checkNotNull(window.content).content
            (root.context as LifecycleDemoActivity).window.decorView.getWindowVisibleDisplayFrame(safe)
            root.getLocationOnScreen(xy)
            !root.isLayoutRequested && root.width > 0 && root.height > 0 &&
                kotlin.math.abs(safe.centerX() - (xy[0] + root.width / 2)) <= 1 &&
                safe.contains(xy[0], xy[1], xy[0] + root.width, xy[1] + root.height)
        }
        capturePanel(name, window)
    }

    @Test fun percentageAndSuccessUseTheSameAttachedWindow() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            scenario.onActivity { page = ToastScope.create(it) }
            val op = page.loading("正在上传文件") { timeout = 60.seconds; resultDuration = 30.seconds }
            showing(op)
            lateinit var root: View
            var detached = 0
            main {
                root = window.content!!.content
                root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = Unit
                    override fun onViewDetachedFromWindow(v: View) { detached++ }
                })
                assertTrue(window.content!!.indicator!!.isShown)
                assertFalse(window.content!!.percentLabel!!.isShown)
            }
            checkPositionAndCapture("loading")
            repeat(500) { op.progress(it % 100) }
            op.progress(68)
            val label = NumberFormat.getPercentInstance().format(0.68)
            await("Percentage not rendered") { window.content?.percentLabel?.text?.toString() == label }
            main {
                assertSame(root, window.content!!.content)
                assertFalse(window.content!!.indicator!!.isShown)
                assertTrue(root.contentDescription.toString().contains(label))
            }
            checkPositionAndCapture("progress")
            main {
                op.progress(100)
                op.success("上传完成")
                op.error("迟到的失败")
                assertSame(root, window.content!!.content)
                assertEquals(0, detached)
                assertNotNull(window.content!!.icon)
                assertNull(window.content!!.indicator)
                assertEquals("上传完成", root.contentDescription)
                assertEquals(CAPACITY_EXCEEDED, page.loading("重复").result?.reason)
            }
            checkPositionAndCapture("result")
            main {
                assertEquals("上传完成", window.content!!.title.text.toString())
                op.cancel()
                assertEquals(1, detached)
                assertEquals(CANCELED, op.result?.reason)
                assertEquals(ToastPresentation.WINDOW, op.result?.presentation)
            }
        }
    }

    @Test fun quickResultBypassesDelayAndTerminatesNaturally() {
        launch().use { scenario ->
            lateinit var op: LoadingHandle
            val done = CountDownLatch(1)
            scenario.onActivity { host ->
                op = ToastScope.create(host).loading(R.string.app_name) {
                    showAfter = 20.seconds
                    timeout = 30.seconds
                    resultDuration = 800.milliseconds
                }.onFinished { done.countDown() }
                assertNull(window.content)
                op.error("网络异常")
                assertEquals("网络异常", window.content!!.title.text.toString())
                assertNull(window.content!!.indicator)
            }
            assertTrue(done.await(65, SECONDS))
            assertEquals(COMPLETED, op.result?.reason)
            assertEquals(ToastPresentation.WINDOW, op.result?.presentation)
        }
    }

    @Test fun suspensionRestoresLatestProgressAndCompletionWhileSuspendedShowsOnlyResult() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            scenario.onActivity { page = ToastScope.create(it) }
            val op = page.loading("上传") { showAfter = Duration.ZERO; timeout = 60.seconds; resultDuration = 20.seconds }
            showing(op)
            lateinit var original: View
            main { original = window.content!!.content }
            val first = page.info("通知") { duration = 30.seconds }
            showing(first)
            assertEquals(SUSPENDED, op.state)
            main { assertFalse(original.isAttachedToWindow) }
            op.progress(90)
            first.cancel()
            showing(op)
            main {
                assertNotSame(original, window.content!!.content)
                assertEquals(NumberFormat.getPercentInstance().format(0.9), window.content!!.percentLabel!!.text.toString())
            }
            val second = page.show("稍等") { duration = 30.seconds }
            showing(second)
            op.success(R.string.app_name)
            main {
                assertEquals("稍等", window.content!!.title.text.toString())
                second.cancel()
                assertNull(window.content!!.indicator)
            }
            showing(op)
            main {
                assertEquals(app.getString(R.string.app_name), window.content!!.title.text.toString())
                assertNotNull(window.content!!.icon)
            }
        }
    }

    @Test fun viewDestructionAndLateCallbacksCannotAffectANewOperation() {
        launch().use { scenario ->
            lateinit var old: LoadingHandle
            lateinit var fresh: LoadingHandle
            lateinit var host: LifecycleDemoActivity
            scenario.onActivity {
                host = it
                old = host.toastScope(host.page.viewLifecycleOwner).loading("旧任务") { timeout = 60.seconds }
            }
            showing(old)
            main {
                host.rebuildPageView()
                assertEquals(OWNER_STOPPED, old.result?.reason)
                assertNull(window.content)
                fresh = host.toastScope(host.page.viewLifecycleOwner).loading("新任务") { timeout = 60.seconds }
            }
            old.progress(85)
            old.success("过期结果")
            showing(fresh)
            main { assertEquals("新任务", window.content!!.title.text.toString()) }
            fresh.progress(50)
            await("Expected a determinate progress label") { window.content?.percentLabel?.isShown == true }
            scenario.whileActivityStopped {
                assertEquals(OWNER_STOPPED, fresh.result?.reason)
                fresh.error("过期错误")
                main { assertNull(window.content) }
            }
            main { assertNull(window.content) }
        }
    }

    @Test fun timeoutReleasesWithoutFinishingBusinessAndBadResultDoesNotPoisonQueue() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            scenario.onActivity { page = ToastScope.create(it) }
            val done = CountDownLatch(1)
            val op = page.loading("即将超时") { showAfter = Duration.ZERO; timeout = 700.milliseconds }
                .onFinished { done.countDown() }
            assertTrue(done.await(15, SECONDS))
            assertEquals(TIMED_OUT, op.result?.reason)
            op.success("超时后返回")
            val second = page.loading("校验") { timeout = 30.seconds }
            showing(second)
            main {
                second.error(Int.MAX_VALUE)
                assertEquals(RENDER_FAILED, second.result?.reason)
                assertNull(window.content)
            }
            showing(page.success("可用") { duration = 20.seconds })
        }
    }
}
