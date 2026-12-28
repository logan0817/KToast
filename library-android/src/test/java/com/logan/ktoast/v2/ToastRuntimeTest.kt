package com.logan.ktoast.v2

import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.internal.RuntimePolicy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.*
import org.junit.Test

class ToastRuntimeTest {
    @Test fun freezesSpecAndChecksInputsBeforeAdmission() {
        val h = Fixture()
        lateinit var saved: ShowOptions
        val spec = toastSpec(123) {
            saved = this
            key = "save"
            description = "original"
            duration = 3.seconds
        }
        saved.key = "other"
        saved.description = "mutated"
        saved.duration = 1.seconds
        assertEquals(ToastMessage.Resource(123), spec.message)
        assertEquals(ToastMessage.Text("original"), spec.description)
        assertEquals("save", spec.key)
        assertEquals(3000L, spec.durationMillis)
        val first = h.sender.submit(spec)
        val second = h.sender.submit(spec)
        assertNotEquals(first.id, second.id)
        assertEquals(REPLACED, first.result?.reason)
        assertThrows(IllegalArgumentException::class.java) { h.sender.show(0) }
        assertThrows(IllegalArgumentException::class.java) { h.sender.show(" ") }
        assertThrows(IllegalArgumentException::class.java) { h.sender.info("x") { key = " " } }
        assertThrows(IllegalArgumentException::class.java) { h.sender.success("x") { delay = (-1).seconds } }
        assertThrows(IllegalArgumentException::class.java) { h.sender.warning("x") { maxWait = Duration.INFINITE } }
        assertThrows(IllegalArgumentException::class.java) { Delivery.Dedupe(Duration.ZERO) }
        assertThrows(IllegalArgumentException::class.java) { Delivery.Debounce(Duration.ZERO) }
        assertThrows(IllegalStateException::class.java) { h.sender.error("x") { error("dsl") } }
        assertTrue(second.cancel())
        assertFalse(second.cancel())
        h.assertEmpty()
    }

    @Test fun slowDslCannotCrossStopOrOverwriteNewerFinishedRequest() {
        val h = Fixture()
        val worker = Executors.newSingleThreadExecutor()
        fun overlap(during: () -> Unit): ToastHandle {
            val entered = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val sender: ToastSender = h.sender
            val pending = worker.submit<ToastHandle> {
                sender.show("old") {
                    entered.countDown()
                    assertTrue(resume.await(5, SECONDS))
                    group = "save"
                }
            }
            try {
                assertTrue(entered.await(5, SECONDS))
                during()
            } finally {
                resume.countDown()
            }
            return pending.get(5, SECONDS)
        }
        try {
            assertEquals(OWNER_STOPPED, overlap { h.sender.stop(); h.sender.start() }.result?.reason)
            assertEquals(CANCELED, overlap { h.sender.cancelGroup("save") }.result?.reason)
            assertEquals(CANCELED, overlap { h.sender.cancelAll() }.result?.reason)
            val old = overlap { h.sender.success("new") { group = "save" }.cancel() }
            assertEquals(REPLACED, old.result?.reason)
            assertEquals(listOf("new"), h.mounted)
            val kept = overlap { h.sender.cancelGroup("search") }
            assertEquals(ToastState.SHOWING, kept.state)
            kept.cancel()
            h.assertEmpty()
        } finally {
            worker.shutdownNow()
        }
    }

    @Test fun rejectedOrAbortedNestedReplacementDoesNotSuppressOlderPreparation() {
        val h = Fixture(RuntimePolicy(maxPendingRequests = 1))
        val waiting = h.sender.show("waiting") { key = "other"; delay = 2.seconds }
        val old = h.sender.show("old") {
            assertEquals(CAPACITY_EXCEEDED, h.sender.success("new").result?.reason)
            assertThrows(IllegalArgumentException::class.java) { h.sender.show(" ") }
            waiting.cancel()
        }
        assertEquals(ToastState.SHOWING, old.state)
        old.cancel()
        h.assertEmpty()
    }

    @Test fun cancellationBeforeDrainAndWhileStoppedDoesNotMount() {
        val pending = ArrayDeque<Runnable>()
        val h = Fixture(executor = Executor { pending.addLast(it) })
        val first = h.sender.show("pending")
        assertTrue(first.cancel())
        assertFalse(first.cancel())
        while (pending.isNotEmpty()) pending.removeFirst().run()
        assertEquals(CANCELED, first.result?.reason)
        h.assertEmpty()
        h.sender.stop()
        val second = h.sender.show("stopped")
        h.sender.start()
        val third = h.sender.show("new epoch")
        while (pending.isNotEmpty()) pending.removeFirst().run()
        assertEquals(OWNER_STOPPED, second.result?.reason)
        assertEquals(listOf("new epoch"), h.mounted)
        h.sender.close(destroyed = true)
        val closed = h.sender.show("closed")
        while (pending.isNotEmpty()) pending.removeFirst().run()
        assertEquals(OWNER_DESTROYED, third.result?.reason)
        assertEquals(SCOPE_CLOSED, closed.result?.reason)
        h.assertEmpty()
    }

    @Test fun groupCancellationRemovesAllMatchesBeforePromotionAndAllowsCallbackSubmission() {
        val h = Fixture()
        val first = h.sender.show("first") { group = "saving" }
        val queued = h.sender.show("queued") { group = "saving"; delivery = Delivery.Queue }
        val waiting = h.sender.show("debouncing") {
            group = "saving"
            key = "other"
            delivery = Delivery.Debounce(1.seconds)
        }
        lateinit var next: ToastHandle
        first.onFinished { next = h.sender.show("callback") { group = "saving" } }
        h.sender.cancelGroup("saving")
        assertTrue(listOf(first, queued, waiting).all { it.result?.reason == CANCELED })
        assertEquals(listOf("first", "callback"), h.mounted)
        assertEquals(ToastState.SHOWING, next.state)
        h.sender.close()
        h.sender.close()
        assertEquals(SCOPE_CLOSED, next.result?.reason)
        h.assertEmpty()
    }

    @Test fun nestedNewerRequestAndResourceDescriptionSurviveSlowOuterDsl() {
        val h = Fixture()
        val first = h.sender.show("outer") {
            h.sender.info(123) { descriptionResource(456) }
        }
        assertEquals(REPLACED, first.result?.reason)
        assertEquals(listOf("resource"), h.mounted)
        val spec = toastSpec("resource detail") { descriptionResource(456) }
        assertEquals(ToastMessage.Resource(456), spec.description)
        h.sender.cancelAll()
        h.assertEmpty()
    }

    @Test fun independentScopesAndGroupsHaveIndependentQueuesAndCancellation() {
        val h = Fixture()
        val other = h.runtime.newScope()
        val a = h.sender.show("a") { group = "x" }
        val b = other.show("b") { group = "x" }
        val c = h.sender.show("c") { group = "y" }
        val d = h.sender.show("d") { group = "x"; key = "different" }
        assertEquals(listOf("a"), h.mounted)
        h.sender.cancelGroup("x")
        assertEquals(CANCELED, a.result?.reason)
        assertEquals(CANCELED, d.result?.reason)
        assertEquals(ToastState.SHOWING, b.state)
        assertEquals(ToastState.PENDING, c.state)
        h.sender.cancelAll()
        assertEquals(CANCELED, c.result?.reason)
        assertTrue(b.cancel())
        assertEquals(listOf("a", "b"), h.mounted)
        h.assertEmpty()
    }

    @Test fun orderedCallbacksCanThrowAndReenterWithoutRecursion() {
        var errors = 0
        val h = Fixture(RuntimePolicy(maxPendingRequests = 1), report = { errors++; error("diagnostics") })
        val first = h.sender.show("first") { delay = 1.seconds }
        val seen = mutableListOf<Int>()
        val listener = OnToastFinished { seen.add(1) }
        first.onFinished(listener).onFinished(listener).onFinished { error("callback") }.onFinished {
            assertTrue(first.isFinished)
            assertSame(first.result, it)
            seen.add(2)
            h.sender.show("reentered").onFinished { seen.add(4) }.cancel()
            seen.add(3)
        }
        h.sender.cancelAll()
        first.onFinished { seen.add(5) }
        assertEquals(listOf(1, 1, 2, 3, 4, 5), seen)
        assertEquals(1, errors)
        h.assertEmpty()
    }

    @Test fun racingCompletionAndRegistrationDeliverExactlyOncePerRegistration() {
        val executor = Executors.newSingleThreadExecutor()
        val workers = Executors.newFixedThreadPool(4)
        val h = Fixture(executor = executor)
        val done = CountDownLatch(400)
        val count = AtomicInteger()
        val handle = h.sender.show("race")
        val listener = OnToastFinished {
            count.incrementAndGet()
            done.countDown()
        }
        try {
            val futures = List(4) { index ->
                workers.submit {
                    repeat(100) {
                        handle.onFinished(listener)
                        if (it == 50 && index == 0) handle.cancel()
                    }
                }
            }
            futures.forEach { it.get(5, SECONDS) }
            assertTrue(done.await(5, SECONDS))
            executor.submit { h.assertEmpty() }.get(5, SECONDS)
            assertEquals(400, count.get())
            assertEquals(CANCELED, handle.result?.reason)
        } finally {
            workers.shutdownNow()
            executor.shutdownNow()
        }
    }

    @Test fun mixedBurstEndsEveryHandleAndDoesNotLeakTimersOrBindings() {
        val h = Fixture(RuntimePolicy(maxPendingRequests = 7))
        val handles = mutableListOf<ToastHandle>()
        val results = mutableMapOf<Long, Int>()
        repeat(1000) { i ->
            val item = h.sender.show("message " + (i % 11)) {
                key = "key" + (i % 5)
                group = "group" + (i % 3)
                duration = 5.milliseconds
                maxWait = 21.milliseconds
                delay = (i % 4).milliseconds
                delivery = when (i % 4) {
                    0 -> Delivery.Queue
                    1 -> Delivery.Dedupe(9.milliseconds)
                    2 -> Delivery.Debounce(3.milliseconds)
                    else -> Delivery.Replace
                }
            }
            handles.add(item)
            item.onFinished { results[item.id] = 1 + (results[item.id] ?: 0) }
            if (i % 9 == 0) item.cancel()
            if (i % 17 == 0) h.sender.cancelGroup("group0")
            if (i % 2 == 0) h.advance(1)
            assertTrue(h.runtime.size <= 8)
        }
        repeat(40) { h.advance(1) }
        assertTrue(handles.all { it.isFinished && it.result != null })
        assertEquals(1000, results.size)
        assertTrue(results.values.all { it == 1 })
        h.assertEmpty()
    }
}
