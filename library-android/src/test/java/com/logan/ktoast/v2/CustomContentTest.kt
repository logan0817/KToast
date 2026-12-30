package com.logan.ktoast.v2

import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.deferredScope
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.*
import org.junit.Test

class CustomContentTest {
    private val unused = ToastViewFactory { error("The JVM scheduler must not create a View") }

    @Test fun validatesBeforeReplacementAndFreezesOptions() {
        val h = Fixture()
        val page = h.pageScope()
        val active = page.success("original")
        assertThrows(IllegalArgumentException::class.java) { page.showView(" ", unused) }
        assertThrows(IllegalArgumentException::class.java) {
            page.showView("bad", { maxWidthRatio = Float.NaN }, unused)
        }
        assertThrows(IllegalStateException::class.java) { page.showView("bad", { error("DSL") }, unused) }
        assertEquals(ToastState.SHOWING, active.state)
        val options = ToastViewOptions().apply { duration = 4.seconds; delay = 1.seconds }
        val view = page.showView("updated", options, unused)
        options.delay = 9.seconds
        options.duration = 10.seconds
        h.advance(1000)
        assertEquals(REPLACED, active.result?.reason)
        assertEquals(ToastState.SHOWING, view.state)
        h.advance(4000)
        assertEquals(COMPLETED, view.result?.reason)
        h.assertEmpty()
    }

    @Test fun customAndPlainTextShareDeduplicationAndPreparationBoundary() {
        val h = Fixture()
        val page = h.pageScope()
        val scope = deferredScope { page }
        assertEquals(CANCELED, scope.showView("late", { scope.cancelGroup("a"); group = "a" }, unused).result?.reason)
        assertEquals(CANCELED, scope.success("late") { scope.cancelAll() }.result?.reason)
        val first = scope.showView("saved", { delivery = Delivery.Dedupe(3.seconds) }, unused)
        val duplicate = scope.show("saved") { delivery = Delivery.Dedupe(3.seconds) }
        assertEquals(DUPLICATE, duplicate.result?.reason)
        assertTrue(first.cancel())
        scope.close()
        assertEquals(SCOPE_CLOSED, scope.showView("after close", unused).result?.reason)
        h.assertEmpty()
    }

    @Test fun viewRequestYieldsLoadingAndUsesExistingQueue() {
        val h = Fixture()
        val page = h.pageScope()
        val op = page.loading("upload")
        h.advance(300)
        val message = page.showView("action", { delivery = Delivery.Queue }, unused)
        assertEquals(ToastState.SUSPENDED, op.state)
        op.success("done")
        assertEquals(ToastState.SHOWING, message.state)
        message.cancel()
        assertEquals(listOf("upload", "action", "done"), h.mounted)
        page.close()
        h.assertEmpty()
    }
}
