package com.logan.ktoast.v2

import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.ToastState.*
import com.logan.ktoast.internal.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.*
import org.junit.Test

class LoadingTest {
    private fun Fixture.page(gate: SubmissionGate = sender) = PageScope(gate, Executor { it.run() }, true, true) {}

    @Test fun frozenSpecAndInvalidOptionsDoNotConsumeSlots() {
        val h = Fixture()
        val page = h.page()
        lateinit var retained: LoadingOptions
        val spec = loadingSpec(123) { retained = this }
        retained.timeout = 1.seconds
        assertEquals(15000L, spec.timeoutMillis)
        assertEquals(300L, spec.showAfterMillis)
        assertEquals(2000L, spec.resultDurationMillis)
        assertThrows(IllegalArgumentException::class.java) { page.loading("bad") { timeout = showAfter } }
        assertThrows(IllegalArgumentException::class.java) { page.loading("bad") { showAfter = (-1).seconds } }
        assertThrows(IllegalArgumentException::class.java) { page.loading("bad") { timeout = Duration.INFINITE } }
        assertThrows(IllegalArgumentException::class.java) { page.loading("bad") { resultDuration = Duration.ZERO } }
        assertThrows(IllegalArgumentException::class.java) { page.loading(0) }
        assertThrows(IllegalArgumentException::class.java) { page.loading("bad") { group = " " } }
        h.assertEmpty()
        val op = page.loading(spec)
        assertThrows(IllegalArgumentException::class.java) { op.progress(-1) }
        assertThrows(IllegalArgumentException::class.java) { op.progress(101) }
        assertThrows(IllegalArgumentException::class.java) { op.success(" ") }
        op.progress(0)
        h.advance(299)
        assertTrue(h.mounted.isEmpty())
        h.advance(1)
        assertEquals(0, h.frames.single()?.percent)
        op.cancel()
        h.assertEmpty()
    }

    @Test fun quickCompletionOnlyMountsResultAndDoesNotRestartAtOldDeadline() {
        val h = Fixture()
        val page = h.page()
        var calls = 0
        val op: LoadingHandle = page.loading("upload").onFinished { calls++ }
        val stale = checkNotNull(h.wake)
        h.advance(100)
        op.success("done")
        op.error("ignored")
        op.progress(39)
        stale()
        assertEquals(listOf("done"), h.mounted)
        assertNull(h.frames.single())
        assertEquals(CAPACITY_EXCEEDED, page.loading("busy").result?.reason)
        h.advance(1999)
        assertEquals(SHOWING, op.state)
        h.advance(1)
        assertEquals(COMPLETED, op.result?.reason)
        assertEquals(1, calls)
        op.success("late")
        assertFalse(op.cancel())
        h.assertEmpty()
    }

    @Test fun resultReusesSessionCancelsTimeoutAndHonorsAccessibility() {
        val h = Fixture()
        val op = h.page().loading("upload") { timeout = 2.seconds; resultDuration = 1.seconds }
        h.advance(300)
        val session = h.active
        op.progress(100)
        op.progress(100)
        h.advance(1699)
        assertEquals(listOf(100), h.updates)
        assertEquals(2000L, h.deadline)
        h.recommendedMillis = 5000
        op.error(123)
        op.success(124)
        assertEquals(session, h.active)
        assertEquals(0, h.releases)
        assertEquals(ToastType.ERROR, h.results.single().type)
        assertEquals(ToastMessage.Resource(123), h.results.single().message)
        assertEquals(6999L, h.deadline)
        h.advance(4999)
        assertEquals(SHOWING, op.state)
        h.advance(1)
        assertEquals(COMPLETED, op.result?.reason)
        h.assertEmpty()
    }

    @Test fun deadlinesWinAtEqualityEvenDuringPreparationAndWhileSuspended() {
        val h = Fixture()
        val page = h.page()
        val expired = page.loading("late") { h.now = 15000 }
        assertEquals(TIMED_OUT, expired.result?.reason)
        assertTrue(h.mounted.isEmpty())
        val op = page.loading("a")
        h.advance(300)
        h.now = 30000
        op.success("too late")
        assertEquals(TIMED_OUT, op.result?.reason)
        assertTrue(h.results.isEmpty())
        val next = page.loading("b")
        h.advance(300)
        val normal = page.info("other") { duration = 30.seconds }
        assertEquals(SUSPENDED, next.state)
        h.advance(14700)
        next.error("late")
        assertEquals(TIMED_OUT, next.result?.reason)
        assertEquals(SHOWING, normal.state)
        normal.cancel()
        h.assertEmpty()
    }

    @Test fun ordinaryWorkPreemptsOnlyWhenReadyAndRestoresLatestProgressWithFreshToken() {
        val h = Fixture()
        val page = h.page()
        val op = page.loading("a") { showAfter = Duration.ZERO }
        val original = checkNotNull(h.active)
        op.progress(23)
        val message = page.info("b") { delay = 1.seconds }
        h.advance(999)
        assertSame(original, h.active)
        h.advance(1)
        assertEquals(SUSPENDED, op.state)
        assertEquals(SHOWING, message.state)
        op.progress(60)
        op.progress(77)
        h.advance(2000)
        assertEquals(SHOWING, op.state)
        assertEquals(listOf("a", "b", "a"), h.mounted)
        assertEquals(77, h.frames.last()?.percent)
        assertNotEquals(original.token, h.active!!.token)
        h.runtime.dispatch(Command.End(original, RENDER_FAILED))
        h.runtime.dispatch(Command.Released(original))
        assertEquals(15000L, h.deadline)
        op.success("ok")
        op.cancel()
        assertEquals(CANCELED, op.result?.reason)
        h.assertEmpty()
    }

    @Test fun completingDuringReleaseCannotRemountSpinnerOrJumpAhead() {
        val h = Fixture()
        val page = h.page()
        val op = page.loading("a") { showAfter = Duration.ZERO }
        lateinit var release: () -> Unit
        h.onExit = { release = it }
        val normal = page.show("b")
        op.success("done")
        assertEquals(1, h.releases)
        assertEquals(listOf("a"), h.mounted)
        h.onExit = null
        release()
        assertEquals(SHOWING, normal.state)
        assertEquals(SUSPENDED, op.state)
        normal.cancel()
        assertEquals(listOf("a", "b", "done"), h.mounted)
        assertNull(h.frames.last())
        h.advance(2000)
        assertEquals(COMPLETED, op.result?.reason)
        h.assertEmpty()
    }

    @Test fun timeoutOrStopDuringReleaseLocksFirstCauseAndReleasesOnce() {
        for (stop in listOf(true, false)) {
            val h = Fixture()
            val page = h.page()
            val op = page.loading("op") { showAfter = Duration.ZERO; timeout = 1.seconds }
            lateinit var release: () -> Unit
            h.onExit = { release = it }
            val normal = h.runtime.newScope().show("wait")
            if (stop) page.hostStarted(false)
            h.advance(1000)
            op.error("stale")
            assertFalse(op.isFinished)
            h.onExit = null
            release()
            assertEquals(if (stop) OWNER_STOPPED else TIMED_OUT, op.result?.reason)
            assertEquals(1, h.releases)
            assertEquals(SHOWING, normal.state)
            normal.cancel()
            h.assertEmpty()
        }
    }

    @Test fun mountingCompletionIgnoresLateAttachmentAndKeepsResultCancelable() {
        val h = Fixture().apply { confirm = false }
        val op = h.page().loading("busy") { showAfter = Duration.ZERO }
        val initial = checkNotNull(h.active)
        op.success("ok")
        assertEquals(listOf("busy", "ok"), h.mounted)
        h.runtime.dispatch(Command.WindowAttached(initial))
        assertEquals(PENDING, op.state)
        h.runtime.dispatch(Command.WindowAttached(checkNotNull(h.active)))
        assertEquals(SHOWING, op.state)
        op.cancel()
        assertEquals(CANCELED, op.result?.reason)
        h.assertEmpty()
    }

    @Test fun quotasIncludeSuspendedAndFeedbackWithoutUsingNormalCapacity() {
        val h = Fixture(RuntimePolicy(maxPendingRequests = 1))
        val pages = List(5) { h.page(h.runtime.newScope()) }
        val first = pages[0].loading("a") { showAfter = Duration.ZERO }
        val ordinary = h.sender.show("ordinary")
        assertEquals(SUSPENDED, first.state)
        val delayed = h.sender.info("delayed") { delay = 30.seconds }
        val rest = pages.subList(1, 4).map { it.loading("b") }
        assertTrue(rest.none { it.isFinished })
        first.success("done")
        assertEquals(CAPACITY_EXCEEDED, pages[4].loading("overflow").result?.reason)
        assertEquals(CAPACITY_EXCEEDED, pages[0].loading("same").result?.reason)
        ordinary.cancel()
        assertEquals(SHOWING, first.state)
        assertEquals(PENDING, delayed.state)
        h.advance(2000)
        assertEquals(COMPLETED, first.result?.reason)
        assertFalse(pages[4].loading("freed").isFinished)
        pages.forEach { it.close() }
        delayed.cancel()
        h.assertEmpty()
    }

    @Test fun activeOperationsYieldToResultsAndQueuedFeedbackExpiresIndependently() {
        val h = Fixture()
        val a = h.page().loading("a") { showAfter = Duration.ZERO; timeout = 30.seconds }
        val b = h.page(h.runtime.newScope()).loading("b")
        b.error("b failed")
        assertEquals(SUSPENDED, a.state)
        assertEquals(SHOWING, b.state)
        h.advance(2000)
        assertEquals(SHOWING, a.state)
        val blocker = h.sender.show("block") { duration = 30.seconds }
        a.success("a done")
        h.advance(10000)
        assertEquals(EXPIRED, a.result?.reason)
        assertEquals(ToastPresentation.WINDOW, a.result?.presentation)
        blocker.cancel()
        h.assertEmpty()
    }

    @Test fun groupAndOwnerInvalidatePreparingOrSuspendedOperation() {
        val h = Fixture()
        val page = h.page()
        val canceled = page.loading("before") { page.cancelGroup("upload"); group = "upload" }
        assertEquals(CANCELED, canceled.result?.reason)
        val stale = page.loading("before") { page.ownerStarted(false); page.ownerStarted(true) }
        assertEquals(OWNER_STOPPED, stale.result?.reason)
        val op = page.loading("valid") { showAfter = Duration.ZERO; group = "upload" }
        val other = page.info("normal")
        page.cancelGroup("upload")
        assertEquals(CANCELED, op.result?.reason)
        op.progress(99)
        op.success("ignored")
        assertEquals(SHOWING, other.state)
        page.destroy()
        assertEquals(OWNER_DESTROYED, other.result?.reason)
        assertEquals(SCOPE_CLOSED, page.loading("closed").result?.reason)
        h.assertEmpty()
    }

    @Test fun concurrentProgressCoalescesAndOnlyOneResultCanWin() {
        val pending = java.util.concurrent.LinkedBlockingQueue<Runnable>()
        val h = Fixture(executor = Executor { pending.add(it) })
        val op = h.page().loading("work") { showAfter = Duration.ZERO }
        pending.remove().run()
        val workers = Executors.newFixedThreadPool(4)
        try {
            val start = CountDownLatch(1)
            val jobs = List(4) { workers.submit { start.await(); repeat(10000) { op.progress(it % 100) } } }
            start.countDown()
            jobs.forEach { it.get(10, SECONDS) }
            op.progress(100)
            pending.remove().run()
            assertEquals(listOf(100), h.updates)
            val competing = List(4) { n -> workers.submit { if (n % 2 == 0) op.success("ok") else op.error("fail") } }
            competing.forEach { it.get(10, SECONDS) }
            pending.remove().run()
            assertEquals(1, h.results.size)
            op.cancel()
            pending.remove().run()
            assertTrue(pending.isEmpty())
            h.assertEmpty()
        } finally { workers.shutdownNow() }
    }

    @Test fun failedInPlaceResultDoesNotLeakSlotOrBlockFollowingWork() {
        val h = Fixture().apply { failResult = true }
        val page = h.page()
        val op = page.loading("work") { showAfter = Duration.ZERO }
        op.success("result")
        assertEquals(RENDER_FAILED, op.result?.reason)
        assertEquals(ToastPresentation.WINDOW, op.result?.presentation)
        assertEquals(1, h.releases)
        val next = page.loading("again")
        assertFalse(next.isFinished)
        next.cancel()
        h.assertEmpty()
    }

    @Test fun blockedExecutorDoesNotFlashCompletedLoadingWhenDelayAlreadyElapsed() {
        val tasks = java.util.ArrayDeque<Runnable>()
        val h = Fixture(executor = Executor { tasks.add(it) })
        val op = h.page().loading("stale")
        op.progress(34)
        op.success("done")
        h.now = 400
        tasks.remove().run()
        assertEquals(listOf("done"), h.mounted)
        assertEquals(0, h.releases)
        op.cancel()
        tasks.remove().run()
        h.assertEmpty()
    }
}
