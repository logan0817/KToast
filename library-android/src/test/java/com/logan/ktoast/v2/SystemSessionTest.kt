package com.logan.ktoast.v2

import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.*
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.*
import org.junit.Test

class SystemSessionTest {
    private class Native(override val callbacks: Boolean = true, override val displayMillis: Long = 2000) : SystemToast {
        lateinit var onShown: () -> Unit
        lateinit var onHidden: () -> Unit
        var synchronous = false
        var fail = false
        val cancellations = mutableListOf<Boolean>()
        override fun show(shown: () -> Unit, hidden: () -> Unit) {
            onShown = shown
            onHidden = hidden
            if (synchronous) { shown(); hidden() }
            if (fail) error("platform failed")
        }
        override fun release(cancel: Boolean) {
            cancellations.add(cancel)
            onHidden()
        }
    }

    private fun Fixture.mountSystem(native: Native): SystemSession {
        val session = SystemSession(checkNotNull(active), native, runtime::dispatch)
        onExit = { finish -> session.release(); finish() }
        session.mount()
        return session
    }

    @Test fun oldPlatformUsesPlatformDurationEvenWhenSpecIsMuchLonger() {
        val h = Fixture().apply { confirm = false }
        val handle = h.sender.show("legacy") { duration = 60.seconds }
        val native = Native(callbacks = false, displayMillis = 3500)
        h.mountSystem(native)
        h.advance(3499)
        assertEquals(ToastState.SHOWING, handle.state)
        h.advance(1)
        assertEquals(COMPLETED, handle.result?.reason)
        assertEquals(ToastPresentation.SYSTEM, handle.result?.presentation)
        assertEquals(listOf(true), native.cancellations)
        h.assertEmpty()
    }

    @Test fun missingShownTimesOutOnceAndLateEventsCannotAffectNextWindow() {
        val h = Fixture().apply { confirm = false }
        val native = Native()
        val handle = h.sender.info("first")
        val stale = checkNotNull(h.active)
        val session = h.mountSystem(native)
        val second = h.sender.show("next") { delivery = Delivery.Queue; maxWait = 60.seconds }
        h.confirm = true
        h.advance(31999)
        assertEquals(ToastState.PENDING, second.state)
        h.advance(1)
        assertEquals(SYSTEM_TIMEOUT, handle.result?.reason)
        assertEquals(ToastPresentation.SYSTEM, handle.result?.presentation)
        native.onShown()
        native.onHidden()
        session.release()
        h.runtime.dispatch(Command.SystemShown(stale))
        h.runtime.dispatch(Command.End(stale, COMPLETED))
        assertEquals(listOf(true), native.cancellations)
        assertEquals(ToastState.SHOWING, second.state)
        assertEquals(34000L, h.deadline)
        second.cancel()
        h.assertEmpty()
    }

    @Test fun firstShownReplacesWakeButDuplicateShownCannotExtendAgain() {
        val h = Fixture().apply { confirm = false }
        val handle = h.sender.info("a")
        val native = Native(displayMillis = 5000)
        h.mountSystem(native)
        val old = checkNotNull(h.wake)
        h.advance(29000)
        native.onShown()
        assertEquals(39000L, h.deadline)
        h.advance(6000)
        old()
        native.onShown()
        assertEquals(39000L, h.deadline)
        h.now = 39000
        native.onHidden()
        assertEquals(SYSTEM_TIMEOUT, handle.result?.reason)
        assertEquals(1, native.cancellations.size)
        h.assertEmpty()
    }

    @Test fun missingHiddenRevokesToastAtRecommendedTimePlusGrace() {
        val h = Fixture().apply { confirm = false }
        val request = h.sender.success("posted")
        val native = Native(displayMillis = 8000)
        h.mountSystem(native)
        native.onShown()
        h.advance(12999)
        assertFalse(request.isFinished)
        h.advance(1)
        assertEquals(SYSTEM_TIMEOUT, request.result?.reason)
        assertEquals(listOf(true), native.cancellations)
        h.assertEmpty()
    }

    @Test fun hiddenWithoutShownFinishesAndKeepsSubmissionInHistory() {
        val h = Fixture().apply { confirm = false }
        val spec = toastSpec("a") { delivery = Delivery.Dedupe(2.seconds) }
        val handle = h.sender.submit(spec)
        val native = Native()
        h.mountSystem(native)
        native.onHidden()
        native.onHidden()
        assertEquals(COMPLETED, handle.result?.reason)
        assertEquals(listOf(false), native.cancellations)
        assertEquals(DUPLICATE, h.sender.submit(spec).result?.reason)
        h.assertEmpty()
    }

    @Test fun synchronousEventsArePublishedOnlyAfterSuccessfulShow() {
        for (fail in listOf(true, false)) {
            val native = Native().apply { synchronous = true; this.fail = fail }
            val commands = mutableListOf<Command>()
            val session = SystemSession(SessionRef(1, 1), native) { commands.add(it) }
            if (fail) {
                assertThrows(IllegalStateException::class.java) { session.mount() }
                assertTrue(commands.isEmpty())
            } else {
                session.mount()
                assertEquals(listOf(Command.SystemSubmitted::class, Command.SystemShown::class,
                    Command.End::class), commands.map { it::class })
            }
            session.release()
            assertEquals(listOf(fail), native.cancellations)
        }
    }

    @Test fun cancelWhileWaitingForShownDoesNotLeaveTimerOrReviveHandle() {
        val h = Fixture().apply { confirm = false }
        val handle = h.sender.warning("cancel")
        val native = Native()
        h.mountSystem(native)
        assertTrue(handle.cancel())
        native.onHidden()
        native.onShown()
        assertEquals(CANCELED, handle.result?.reason)
        assertEquals(listOf(true), native.cancellations)
        h.assertEmpty()
    }
}
