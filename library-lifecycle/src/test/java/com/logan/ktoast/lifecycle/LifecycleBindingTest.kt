package com.logan.ktoast.lifecycle

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.junit.Assert.*
import org.junit.Test

class LifecycleBindingTest {
    private class Owner(initial: Lifecycle.State = Lifecycle.State.CREATED) : LifecycleOwner {
        val observers = mutableListOf<DefaultLifecycleObserver>()
        private var state = initial
        private val registry = object : Lifecycle() {
            override fun getCurrentState() = state
            override fun addObserver(observer: LifecycleObserver) { observers.add(observer as DefaultLifecycleObserver) }
            override fun removeObserver(observer: LifecycleObserver) { observers.remove(observer) }
        }
        override fun getLifecycle() = registry
        fun start() { state = Lifecycle.State.STARTED; observers.toList().forEach { it.onStart(this) } }
        fun stop() { state = Lifecycle.State.CREATED; observers.toList().forEach { it.onStop(this) } }
        fun destroy() { state = Lifecycle.State.DESTROYED; observers.toList().forEach { it.onDestroy(this) } }
    }

    @Test fun reportsInitialStateAndEachNewRound() {
        val owner = Owner()
        val states = mutableListOf<Boolean>()
        val sub = LifecycleBinding(owner).observe({ states += it }, { fail() })
        owner.start()
        owner.stop()
        owner.start()
        sub.close()
        owner.stop()
        assertEquals(listOf(false, true, false, true), states)
        assertTrue(owner.observers.isEmpty())
    }

    @Test fun startedOwnerCanCloseDuringDestruction() {
        val owner = Owner(Lifecycle.State.STARTED)
        var events = 0
        lateinit var sub: AutoCloseable
        sub = LifecycleBinding(owner).observe({ assertTrue(it) }, { events++; sub.close() })
        owner.destroy()
        sub.close()
        assertEquals(1, events)
        assertTrue(owner.observers.isEmpty())
    }

    @Test fun rejectedOrFailedObservationDoesNotLeaveAnObserver() {
        val owner = Owner()
        assertThrows(IllegalArgumentException::class.java) {
            LifecycleBinding(owner).observe({ throw IllegalArgumentException() }, {})
        }
        assertTrue(owner.observers.isEmpty())
        owner.destroy()
        assertThrows(IllegalStateException::class.java) { LifecycleBinding(owner).observe({}, {}) }
        assertTrue(owner.observers.isEmpty())
    }
}
