package com.logan.ktoast.v2

import com.logan.ktoast.Delivery
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.ToastScope
import com.logan.ktoast.ToastState
import com.logan.ktoast.internal.PageScope
import java.util.concurrent.Executor
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.*
import org.junit.Test

class PageScopeTest {
    @Test fun hostAndOwnerMustBothStartAndEveryStopInvalidatesPendingWork() {
        val fixture = Fixture()
        val gate = fixture.sender
        val page = PageScope(gate, Executor { it.run() }, false, false) {}
        val api: ToastScope = page
        page.ownerStarted(true)
        assertEquals(OWNER_STOPPED, api.show("host pending").result?.reason)
        page.hostStarted(true)
        val first = api.success("first")
        val queued = api.show("queue") { delivery = Delivery.Queue }
        val delayed = api.show("delay") { key = "delayed"; delay = 5.seconds }
        page.ownerStarted(false)
        assertTrue(listOf(first, queued, delayed).all { it.result?.reason == OWNER_STOPPED })
        page.hostStarted(false)
        page.hostStarted(true)
        assertEquals(OWNER_STOPPED, api.info("owner pending").result?.reason)
        page.ownerStarted(true)
        fixture.advance(6000)
        assertEquals(listOf("first"), fixture.mounted)
        assertEquals(ToastState.SHOWING, api.success("fresh").state)
        page.destroy()
        assertTrue(api.isClosed)
        page.hostStarted(true)
        page.ownerStarted(true)
        assertEquals(SCOPE_CLOSED, api.show("late").result?.reason)
        fixture.assertEmpty()
    }

    @Test fun publicScopeKeepsDslBoundaryAndSupportsCancellationDuringPreparation() {
        val h = Fixture()
        val page = PageScope(h.sender, Executor { it.run() }, true, true) {}
        val scope: ToastScope = page
        val first = scope.warning("obsolete") {
            page.ownerStarted(false)
            page.ownerStarted(true)
        }
        val second = scope.show(123) {
            scope.cancelGroup("upload")
            group = "upload"
        }
        assertEquals(OWNER_STOPPED, first.result?.reason)
        assertEquals(CANCELED, second.result?.reason)
        assertTrue(h.mounted.isEmpty())
        val fresh = scope.show("new")
        scope.cancelAll()
        assertEquals(CANCELED, fresh.result?.reason)
        assertFalse(scope.isClosed)
        h.assertEmpty()
    }

    @Test fun closeRejectsImmediatelyAndDetachesOnceOnMainEvenWithLateSubscription() {
        val h = Fixture()
        val main = ArrayDeque<Runnable>()
        var detached = 0
        var removed = 0
        val page = PageScope(h.sender, Executor { main.addLast(it) }, true, true) { detached++ }
        page.observe(AutoCloseable { removed++ })
        page.close()
        page.destroy()
        assertTrue(page.isClosed)
        assertEquals(SCOPE_CLOSED, page.show("late").result?.reason)
        assertEquals(0, removed)
        main.removeFirst().run()
        assertEquals(1, detached)
        assertEquals(1, removed)
        assertTrue(main.isEmpty())
        page.observe(AutoCloseable { removed++ })
        assertEquals(2, removed)
        h.assertEmpty()
    }
}
