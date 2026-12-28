package com.logan.ktoast.v2

import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ToastEngineTest {
    @Test fun replaceKeepsReadyQueueOrder() {
        val h = Fixture()
        val a = h.sender.show("A1") { key = "a" }
        val b = h.sender.show("B") { delivery = Delivery.Queue; key = "a" }
        val c = h.sender.show("A2") { key = "a" }
        assertEquals(REPLACED, a.result?.reason)
        assertEquals(ToastState.SHOWING, b.state)
        assertEquals(ToastState.PENDING, c.state)
        h.advance(2000)
        assertEquals(listOf("A1", "B", "A2"), h.mounted)
        h.advance(2000)
        h.assertEmpty()
    }

    @Test fun delayedReplacementWaitsAndExpiredReplacementDoesNotRemoveCurrentPresentation() {
        val h = Fixture()
        val old = h.sender.show("old")
        val expired = h.sender.show("expired") { delay = 100.milliseconds; maxWait = 1.milliseconds }
        h.advance(101)
        assertEquals(EXPIRED, expired.result?.reason)
        assertEquals(ToastState.SHOWING, old.state)
        val fresh = h.sender.show("fresh") { delay = 100.milliseconds }
        h.advance(99)
        assertNull(old.result)
        h.advance(1)
        assertEquals(REPLACED, old.result?.reason)
        assertEquals(ToastState.SHOWING, fresh.state)
        assertEquals(listOf("old", "fresh"), h.mounted)
    }

    @Test fun sameKeyWaitingRequestIsReplacedAtomically() {
        val h = Fixture(RuntimePolicy(maxPendingRequests = 1))
        val first = h.sender.show("a") { delivery = Delivery.Debounce(100.milliseconds) }
        val stale = h.wake!!
        h.advance(50)
        assertThrows(IllegalArgumentException::class.java) { h.sender.show("invalid") { duration = 0.seconds } }
        assertNull(first.result)
        val latest = h.sender.show("ab") { delivery = Delivery.Debounce(100.milliseconds) }
        val other = h.sender.show("other") { key = "other" }
        assertEquals(REPLACED, first.result?.reason)
        assertEquals(CAPACITY_EXCEEDED, other.result?.reason)
        h.advance(99)
        stale()
        assertTrue(h.mounted.isEmpty())
        h.advance(1)
        assertEquals(listOf("ab"), h.mounted)
        assertEquals(ToastState.SHOWING, latest.state)
        val delayed = h.sender.show("delayed") { delay = 100.milliseconds }
        val next = h.sender.success("now")
        assertEquals(REPLACED, delayed.result?.reason)
        assertEquals(REPLACED, latest.result?.reason)
        h.advance(100)
        assertEquals(ToastState.SHOWING, next.state)
    }

    @Test fun expiredAtAdmissionLeavesOldWaitingRequest() {
        val h = Fixture(RuntimePolicy(maxPendingRequests = 1))
        val old = h.sender.show("old") { delay = 1.seconds }
        val late = h.sender.show("late") { maxWait = 1.milliseconds; h.now++ }
        assertEquals(EXPIRED, late.result?.reason)
        assertNull(old.result)
        h.advance(999)
        assertEquals(listOf("old"), h.mounted)
    }

    @Test fun dedupeRecordsAfterSuccessfulMount() {
        val h = Fixture()
        val spec = toastSpec("same") { delivery = Delivery.Dedupe(1.seconds) }
        h.failMount = true
        val failed = h.sender.submit(spec)
        assertEquals(RENDER_FAILED, failed.result?.reason)
        assertEquals(ToastPresentation.NONE, failed.result?.presentation)
        h.failMount = false
        val first = h.sender.submit(spec)
        assertEquals(ToastState.SHOWING, first.state)
        assertEquals(DUPLICATE, h.sender.submit(spec).result?.reason)
        h.runtime.dispatch(Command.End(h.active!!, RENDER_FAILED))
        assertEquals(ToastPresentation.WINDOW, first.result?.presentation)
        assertEquals(DUPLICATE, h.sender.submit(spec).result?.reason)
        h.advance(1000)
        assertEquals(ToastState.SHOWING, h.sender.submit(spec).state)
    }

    @Test fun dedupeUsesStructuralContentOrExplicitKeyAndAccessOrder() {
        val h = Fixture(RuntimePolicy(maxDedupeEntries = 2))
        fun submit(message: String, explicit: String? = null, detail: String? = null) = h.sender.show(message) {
            delivery = Delivery.Dedupe(1.seconds)
            key = explicit
            description = detail
        }
        submit("a", "file").cancel()
        submit("a").cancel()
        assertEquals(DUPLICATE, submit("other", "file").result?.reason)
        submit("a", detail = "other").cancel()
        assertEquals(ToastState.SHOWING, submit("a").state)
    }

    @Test fun waitingDuplicateExpiresWithoutHistoryAndDelayAndDebounceAreAdditive() {
        val h = Fixture()
        val blocker = h.sender.show("blocker")
        val spec = toastSpec("dup") { delivery = Delivery.Dedupe(1.seconds); maxWait = 5.milliseconds }
        val waiting = h.sender.submit(spec)
        assertEquals(DUPLICATE, h.sender.submit(spec).result?.reason)
        h.advance(5)
        assertEquals(EXPIRED, waiting.result?.reason)
        blocker.cancel()
        assertTrue(h.sender.submit(spec).cancel())
        val next = h.sender.show("next") {
            delay = 10.milliseconds
            delivery = Delivery.Debounce(20.milliseconds)
            maxWait = 1.milliseconds
        }
        h.advance(29)
        assertEquals(ToastState.PENDING, next.state)
        h.advance(1)
        assertEquals(ToastState.SHOWING, next.state)
    }

    @Test fun staleWakeAndSessionTokenCannotFinishNewPresentation() {
        val h = Fixture()
        val first = h.sender.show("first")
        val stale = h.wake!!
        val old = h.active!!
        first.cancel()
        val second = h.sender.show("second")
        val current = h.active!!
        h.runtime.dispatch(Command.Released(old))
        h.runtime.dispatch(Command.End(current.copy(token = old.token), COMPLETED))
        h.now = 2000
        stale()
        assertNull(second.result)
        h.advance(0)
        assertEquals(COMPLETED, second.result?.reason)
        h.assertEmpty()
    }

    @Test fun mountingExpiresAndReleaseOrAlarmFailureCannotStrandQueue() {
        val h = Fixture()
        h.confirm = false
        val old = h.sender.show("old") { maxWait = 1.milliseconds }
        val ref = h.active!!
        val next = h.sender.show("next") { delivery = Delivery.Queue }
        h.failRelease = true
        h.confirm = true
        h.advance(1)
        h.runtime.dispatch(Command.WindowAttached(ref))
        assertEquals(EXPIRED, old.result?.reason)
        assertEquals(ToastPresentation.NONE, old.result?.presentation)
        assertEquals(ToastState.SHOWING, next.state)
        next.cancel()
        h.failTimer = true
        assertEquals(CANCELED, h.sender.show("error") { delay = 1.seconds }.result?.reason)
        h.assertEmpty()
    }

    @Test fun releaseAcknowledgementGatesNextMountAndLocksFirstReason() {
        val e = ToastEngine(RuntimePolicy())
        fun submit(id: Long) = Command.Submit(Submission(id, ScopeRef(1, 1), 0, toastSpec("test")))
        val session = e.accept(submit(1), 0).filterIsInstance<Effect.Mount>().single().session
        e.accept(Command.WindowAttached(session), 0)
        val effects = e.accept(submit(2), 0)
        assertEquals(1, effects.filterIsInstance<Effect.Release>().size)
        assertTrue(effects.none { it is Effect.Mount || it is Effect.Finish })
        assertTrue(e.accept(Command.End(session, COMPLETED), 0).isEmpty())
        val after = e.accept(Command.Released(session), 0)
        assertEquals(REPLACED, after.filterIsInstance<Effect.Finish>().single().result.reason)
        assertEquals(2L, after.filterIsInstance<Effect.Mount>().single().session.id)
        assertTrue(e.accept(Command.Released(session), 0).isEmpty())
    }

    @Test fun saturatedDeadlineDoesNotWrap() {
        val h = Fixture()
        h.now = Long.MAX_VALUE - 5
        val handle = h.sender.show("later") { delay = 1.seconds }
        assertEquals(Long.MAX_VALUE, h.deadline)
        h.advance(5)
        assertEquals(EXPIRED, handle.result?.reason)
        h.assertEmpty()
    }
}
