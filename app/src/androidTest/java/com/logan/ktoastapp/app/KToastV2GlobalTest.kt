package com.logan.ktoastapp.app

import android.app.Application
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.*
import com.logan.ktoast.KToast
import com.logan.ktoastapp.LifecycleCoverActivity
import com.logan.ktoastapp.LifecycleDemoActivity
import com.logan.ktoastapp.R
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class KToastV2GlobalTest {
    @get:org.junit.Rule val runtimeFixture = RuntimeFixture()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val window = WindowHost()
    private lateinit var runtime: AndroidToastRuntime
    private val platform = mutableListOf<FakeToast>()
    private class FakeToast : SystemToast {
        override val callbacks = true
        override val displayMillis = 2000L
        lateinit var onShown: () -> Unit
        lateinit var onHidden: () -> Unit
        val cancellations = mutableListOf<Boolean>()
        var failShow = false
        var failRelease = false
        override fun show(shown: () -> Unit, hidden: () -> Unit) {
            assertSame(Looper.getMainLooper(), Looper.myLooper())
            onShown = shown
            onHidden = hidden
            if (failShow) error("failed show")
        }
        override fun release(cancel: Boolean) {
            cancellations.add(cancel)
            if (failRelease) error("failed release")
        }
    }

    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun launch() = ActivityScenario.launch(LifecycleDemoActivity::class.java)
    private fun install(create: (ToastSpec) -> FakeToast = { FakeToast() }) = main {
        runtime = AndroidToastRuntime.install(app, window) { _, spec -> create(spec).also { platform.add(it) } }
        KToast.init(app)
        assertSame(runtime, AndroidToastRuntime.current())
    }

    @After fun cleanup() = main {
        if (::runtime.isInitialized) {
            try {
                assertTrue(runtime.isIdle)
                assertNull(window.content)
                assertEquals(0, runtime.scopeCount)
            } finally {
                runtime.close()
            }
        }
    }

    private fun awaitPanel(handle: ToastHandle) {
        val deadline = SystemClock.uptimeMillis() + 10000
        while (handle.state == ToastState.PENDING && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(16)
        assertEquals("result=" + handle.result?.reason, ToastState.SHOWING, handle.state)
        main { assertTrue(checkNotNull(window.content).content.isAttachedToWindow) }
    }

    @Test fun globalSenderUsesWindowAndDoesNotCancelThePage() {
        install()
        launch().use { scenario ->
            lateinit var local: ToastHandle
            scenario.onActivity { host ->
                local = ToastScope.create(host).success("page") { group = "save"; duration = 30.seconds }
            }
            awaitPanel(local)
            val sender: ToastSender = KToast
            val canceled = sender.info("cancel") { group = "save" }
            KToast.cancelGroup("save")
            val next = KToast.show(R.string.app_name, toastPreset { type = ToastType.SUCCESS }) {
                description = "worker"
                duration = 30.seconds
            }
            main {
                assertEquals(CANCELED, canceled.result?.reason)
                assertEquals(ToastState.SHOWING, local.state)
                assertEquals(ToastState.PENDING, next.state)
                local.cancel()
            }
            awaitPanel(next)
            scenario.onActivity {
                assertSame(it, window.content!!.content.context)
                assertEquals(it.getString(R.string.app_name), window.content!!.title.text.toString())
                assertEquals("worker", window.content!!.detail!!.text.toString())
                KToast.cancelAll()
                assertEquals(ToastPresentation.WINDOW, next.result?.presentation)
                assertTrue(platform.isEmpty())
            }
        }
    }

    @Test fun hostChangeEndsOnlyTheMountedGlobalAndUsesTheCurrentActivity() {
        install()
        launch().use { scenario ->
            instrumentation.waitForIdleSync()
            val first = KToast.success("first") { duration = 60.seconds }
            awaitPanel(first)
            scenario.whileActivityStopped { resume ->
                assertEquals(HOST_UNAVAILABLE, first.result?.reason)
                assertEquals(ToastPresentation.WINDOW, first.result?.presentation)
                val cover = KToast.info("cover") { duration = 30.seconds }
                awaitPanel(cover)
                main { assertTrue(window.content!!.content.context is LifecycleCoverActivity) }
                resume()
                val newer = KToast.show("resumed") { duration = 30.seconds }
                awaitPanel(newer)
                scenario.onActivity {
                    assertSame(it, window.content!!.content.context)
                    assertTrue(platform.isEmpty())
                    KToast.cancelAll()
                }
            }
        }
    }

    @Test fun queueResolvesAtMountAndOldPlatformCallbacksCannotEndThePanel() {
        install()
        val first = KToast.info("no host") { duration = 1.seconds }
        val queued = KToast.show("queued") { delivery = Delivery.Queue; maxWait = 60.seconds; duration = 30.seconds }
        main {
            assertEquals(ToastState.SHOWING, first.state)
            assertEquals(ToastState.PENDING, queued.state)
            assertEquals(1, platform.size)
        }
        launch().use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                platform.single().onShown()
                platform.single().onHidden()
                assertEquals(COMPLETED, first.result?.reason)
                assertEquals(ToastPresentation.SYSTEM, first.result?.presentation)
                assertEquals(listOf(false), platform.single().cancellations)
            }
            awaitPanel(queued)
            scenario.onActivity {
                platform.single().onShown()
                platform.single().onHidden()
                assertSame(it, window.content!!.content.context)
                assertEquals(ToastState.SHOWING, queued.state)
                queued.cancel()
            }
        }
    }

    @Test fun invalidWindowResourcesDoNotTriggerASecondDelivery() {
        install()
        launch().use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                val bad = KToast.warning("bad") { style { styleRes = R.string.app_name } }
                assertEquals(RENDER_FAILED, bad.result?.reason)
                assertEquals(ToastPresentation.NONE, bad.result?.presentation)
                assertTrue(platform.isEmpty())
                assertTrue(runtime.isIdle)
            }
        }
    }

    @Test fun failureInFactoryShowOrCancelStillReleasesTheSlot() {
        install { spec ->
            when ((spec.message as ToastMessage.Text).value) {
                "factory" -> error("factory")
                "show" -> FakeToast().apply { failShow = true }
                else -> FakeToast().apply { failRelease = true }
            }
        }
        main {
            for (name in listOf("factory", "show")) {
                val failed = KToast.show(name)
                assertEquals(RENDER_FAILED, failed.result?.reason)
                assertEquals(ToastPresentation.NONE, failed.result?.presentation)
                assertTrue(runtime.isIdle)
            }
            assertEquals(listOf(true), platform.single().cancellations)
            val first = KToast.error("error")
            val next = KToast.info("next")
            assertEquals(REPLACED, first.result?.reason)
            assertEquals(listOf(true), platform[1].cancellations)
            platform[1].onHidden()
            assertEquals(ToastState.SHOWING, next.state)
            next.cancel()
            assertEquals(CANCELED, next.result?.reason)
            assertEquals(listOf(true), platform[2].cancellations)
        }
    }

    @Test fun globalDslCapturesThemeAndCancellationBeforeItRuns() {
        install()
        launch().use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                KToast.setTheme(toastTheme { defaults { textColor = android.graphics.Color.BLUE } })
                val canceled = KToast.error("old") { KToast.cancelAll() }
                assertEquals(CANCELED, canceled.result?.reason)
                val first = KToast.success("captured") { KToast.setTheme(ToastTheme.Default) }
                assertEquals(android.graphics.Color.BLUE, window.content!!.title.currentTextColor)
                first.cancel()
                assertTrue(platform.isEmpty())
            }
        }
    }

    @Test fun noHostUsesRealSystemToastAndLegacyTimerOrExplicitCancel() {
        main {
            KToast.init(app)
            runtime = AndroidToastRuntime.current()
            assertEquals(RENDER_FAILED, KToast.show(Int.MAX_VALUE).result?.reason)
        }
        val done = CountDownLatch(1)
        val start = SystemClock.uptimeMillis()
        val handle = KToast.show(R.string.app_name) { description = "system"; duration = 60.seconds }
            .onFinished { done.countDown() }
        main {
            assertEquals(ToastState.SHOWING, handle.state)
            if (Build.VERSION.SDK_INT >= 30) assertTrue(handle.cancel())
        }
        assertTrue(done.await(15, SECONDS))
        assertEquals(ToastPresentation.SYSTEM, handle.result?.presentation)
        if (Build.VERSION.SDK_INT < 30) {
            assertEquals(COMPLETED, handle.result?.reason)
            assertTrue(SystemClock.uptimeMillis() - start >= 3500)
        } else assertEquals(CANCELED, handle.result?.reason)
    }

    @Test @SdkSuppress(minSdkVersion = 30)
    fun realPlatformEmitsShownAndHiddenInForeground() {
        main { KToast.init(app); runtime = AndroidToastRuntime.current() }
        // 前台单独验收系统端口，避免后台通知权限和限频影响回调契约。
        launch().use { scenario ->
            val shown = CountDownLatch(1)
            val hidden = CountDownLatch(1)
            lateinit var native: SystemToast
            scenario.onActivity {
                native = AndroidSystemToast.create(app, toastSpec("系统提示"))
                assertTrue(native.callbacks)
                assertTrue(native.displayMillis >= 2000)
                native.show(shown::countDown, hidden::countDown)
            }
            try {
                assertTrue("System never reported shown", shown.await(15, SECONDS))
                assertTrue("System never reported hidden", hidden.await(70, SECONDS))
            } finally {
                main { native.release(cancel = hidden.count != 0L) }
            }
        }
    }
}
