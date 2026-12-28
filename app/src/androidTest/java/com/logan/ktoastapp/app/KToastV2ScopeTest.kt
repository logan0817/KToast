package com.logan.ktoastapp.app

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.AndroidToastRuntime
import com.logan.ktoast.internal.Command
import com.logan.ktoast.internal.LoadingFrame
import com.logan.ktoast.internal.PagePresentation
import com.logan.ktoast.internal.SessionRef
import com.logan.ktoast.lifecycle.toastScope
import com.logan.ktoastapp.LifecycleDemoActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** 真实 Activity、View Owner、主线程和 Handler，展示只记录会话，不添加窗口。 */
@RunWith(AndroidJUnit4::class)
class KToastV2ScopeTest {
    @get:org.junit.Rule val runtimeFixture = RuntimeFixture()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var runtime: AndroidToastRuntime
    private val mounts = mutableListOf<Long>()
    private var active: SessionRef? = null
    private var expectedHost: Activity? = null

    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)

    @Before fun install() = main {
        runtime = AndroidToastRuntime.install(instrumentation.targetContext.applicationContext as Application,
            object : PagePresentation {
                override fun mount(host: Activity, session: SessionRef, spec: ToastSpec, theme: ToastTheme,
                                   pageTheme: ToastTheme, loading: LoadingFrame?, custom: CustomContent?, emit: (Command) -> Unit) {
                    assertNull(custom)
                    assertNull(loading)
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    assertSame(expectedHost, host)
                    assertNull(active)
                    active = session
                    mounts.add(session.id)
                    emit(Command.WindowAttached(session))
                }

                override fun progress(session: SessionRef, percent: Int) = error("Unexpected progress")
                override fun showResult(session: SessionRef, spec: ToastSpec) = error("Unexpected result")

                override fun release(session: SessionRef) {
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    assertEquals(active, session)
                    active = null
                }
            })
    }

    @After fun cleanup() = main {
        if (::runtime.isInitialized) {
            try {
                assertEquals(0, runtime.scopeCount)
                assertTrue(runtime.isIdle)
                assertNull(active)
            } finally {
                runtime.close()
            }
        }
    }

    private fun launch() = ActivityScenario.launch(LifecycleDemoActivity::class.java)
        .onActivity { expectedHost = it }

    @Test fun stopClearsAllHostQueuesAndResumeAcceptsOnlyFreshWork() {
        launch().use { scenario ->
            lateinit var page: ToastScope
            lateinit var sibling: ToastScope
            lateinit var requests: List<ToastHandle>
            scenario.onActivity { host ->
                val delegated by host.toastScope()
                page = delegated
                assertSame(page, delegated)
                sibling = ToastScope.create(host)
                requests = listOf(
                    page.show("active") { duration = 60.seconds },
                    sibling.show("queued") { delivery = Delivery.Queue; maxWait = 60.seconds },
                    page.show("later") { key = "later"; delay = 60.seconds },
                    sibling.show("debounce") { key = "search"; delivery = Delivery.Debounce(60.seconds) }
                )
                assertEquals(ToastState.SHOWING, requests.first().state)
                assertTrue(requests.drop(1).all { it.state == ToastState.PENDING })
            }
            scenario.whileActivityStopped {
                main {
                    assertTrue(requests.all { it.result?.reason == OWNER_STOPPED })
                    assertEquals(listOf(requests.first().id), mounts)
                    assertEquals(OWNER_STOPPED, page.show("stopped").result?.reason)
                    assertFalse(page.isClosed)
                    assertTrue(runtime.isIdle)
                }
            }
            scenario.onActivity {
                val fresh = sibling.success("new")
                assertEquals(listOf(requests.first().id, fresh.id), mounts)
            }
        }
    }

    @Test fun fragmentViewRebuildAndReplacementCloseOnlyTheOldView() {
        launch().use { scenario ->
            scenario.onActivity { host ->
                val oldOwner = host.page.viewLifecycleOwner
                val old = host.toastScope(oldOwner)
                val request = old.show("view A") { delay = 60.seconds }
                host.rebuildPageView()
                assertNotSame(oldOwner, host.page.viewLifecycleOwner)
                assertTrue(old.isClosed)
                assertEquals(OWNER_STOPPED, request.result?.reason)
                assertEquals(SCOPE_CLOSED, old.error("late").result?.reason)
                assertThrows(IllegalStateException::class.java) { host.toastScope(oldOwner) }
                assertEquals(0, runtime.scopeCount)
                val fresh = host.toastScope(host.page.viewLifecycleOwner)
                val shown = fresh.show("new view")
                assertEquals(listOf(shown.id), mounts)
                host.switchPage("B")
                assertTrue(fresh.isClosed)
                assertTrue(shown.isFinished)
                assertEquals(0, runtime.scopeCount)
                assertEquals(ToastState.SHOWING, host.toastScope(host.page.viewLifecycleOwner).show("B").state)
            }
        }
    }

    @Test fun hostRecreationRemovesObserverEvenWhenIndependentOwnerStaysStarted() {
        launch().use { scenario ->
            lateinit var old: ToastScope
            lateinit var owner: TestOwner
            scenario.onActivity { host ->
                owner = TestOwner()
                owner.registry.currentState = Lifecycle.State.CREATED
                old = host.toastScope(owner)
                assertEquals(1, owner.registry.observerCount)
                assertEquals(OWNER_STOPPED, old.info("before").result?.reason)
                owner.registry.currentState = Lifecycle.State.STARTED
                val active = old.show("active")
                owner.registry.currentState = Lifecycle.State.CREATED
                assertEquals(OWNER_STOPPED, active.result?.reason)
                owner.registry.currentState = Lifecycle.State.STARTED
                assertEquals(ToastState.SHOWING, old.show("again").state)
            }
            scenario.recreate()
            scenario.onActivity { host ->
                expectedHost = host
                assertTrue(old.isClosed)
                assertEquals(0, owner.registry.observerCount)
                assertEquals(SCOPE_CLOSED, old.success("old host").result?.reason)
                assertEquals(ToastState.SHOWING, ToastScope.create(host).show("new host").state)
            }
        }
    }

    @Test fun oldWorkerCannotPublishAcrossStopAndStart() {
        launch().use { scenario ->
            lateinit var scope: ToastScope
            scenario.onActivity { scope = it.toastScope(it.page.viewLifecycleOwner) }
            val entered = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val worker = Executors.newSingleThreadExecutor()
            try {
                val future = worker.submit<ToastHandle> {
                    scope.success("old") {
                        entered.countDown()
                        resume.await()
                    }
                }
                assertTrue(entered.await(10, SECONDS))
                scenario.whileActivityStopped { }
                resume.countDown()
                val stale = future.get(10, SECONDS)
                instrumentation.waitForIdleSync()
                assertEquals(OWNER_STOPPED, stale.result?.reason)
                scenario.onActivity {
                    val fresh = scope.success("fresh")
                    assertEquals(listOf(fresh.id), mounts)
                }
            } finally {
                resume.countDown()
                worker.shutdownNow()
            }
        }
    }

    @Test fun handlerUsesUptimeAndWorkerCloseDetachesOnMain() {
        launch().use { scenario ->
            lateinit var scope: ToastScope
            lateinit var owner: TestOwner
            scenario.onActivity { host ->
                owner = TestOwner()
                owner.registry.currentState = Lifecycle.State.STARTED
                scope = host.toastScope(owner)
            }
            assertThrows(IllegalStateException::class.java) { ToastScope.create(expectedHost!!) }
            val received = CountDownLatch(1)
            val start = SystemClock.uptimeMillis()
            var callbackOnMain = false
            val request = scope.info("worker") {
                delay = 40.milliseconds
                duration = 60.milliseconds
            }.onFinished {
                callbackOnMain = Looper.myLooper() === Looper.getMainLooper()
                received.countDown()
            }
            assertTrue(received.await(15, SECONDS))
            assertTrue(callbackOnMain)
            assertTrue(SystemClock.uptimeMillis() - start >= 100)
            assertEquals(COMPLETED, request.result?.reason)
            assertEquals(listOf(request.id), mounts)
            scope.close()
            scope.close()
            assertTrue(scope.isClosed)
            val late = scope.show("late")
            instrumentation.waitForIdleSync()
            assertEquals(SCOPE_CLOSED, late.result?.reason)
            main { assertEquals(0, owner.registry.observerCount) }
        }
    }

    @Test fun busyMainAndGroupCancelDoNotFlashQueuedRequests() {
        launch().use { scenario ->
            val worker = Executors.newSingleThreadExecutor()
            try {
                lateinit var handles: List<ToastHandle>
                scenario.onActivity { host ->
                    val scope = host.toastScope(host.page.viewLifecycleOwner)
                    // 主线程返回前积压一批跨线程请求，随后撤销整组。
                    handles = worker.submit<List<ToastHandle>> {
                        List(128) { scope.show("queued") { group = "save"; delivery = Delivery.Queue } }
                            .also { scope.cancelGroup("save") }
                    }.get(5, SECONDS)
                }
                instrumentation.waitForIdleSync()
                assertTrue(handles.all { it.result?.reason == CANCELED })
                assertTrue(mounts.isEmpty())
            } finally {
                worker.shutdownNow()
            }
        }
    }

    private class TestOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
}
