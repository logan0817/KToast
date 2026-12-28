package com.logan.ktoast.v2

import com.logan.ktoast.ToastHandle
import com.logan.ktoast.CustomContent
import com.logan.ktoast.ToastMessage
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastTheme
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.internal.*
import java.util.concurrent.Executor
import org.junit.Assert.*

internal class Fixture(
    policy: RuntimePolicy = RuntimePolicy(),
    executor: Executor = Executor { it.run() },
    report: (String) -> Unit = {}
) : PresentationPort {
    var now = 0L
    val runtime = ToastRuntime(executor, { now }, this, policy, report)
    val sender = runtime.newScope()
    val mounted = mutableListOf<String>()
    var active: SessionRef? = null
    var releases = 0
    var confirm = true
    var failMount = false
    var failRelease = false
    var failTimer = false
    var deadline: Long? = null
    var wake: (() -> Unit)? = null

    var lastTheme: ToastTheme? = null
    var recommendedMillis = 0L
    var onExit: ((() -> Unit) -> Unit)? = null

    val frames = mutableListOf<LoadingFrame?>()
    val updates = mutableListOf<Int>()
    val results = mutableListOf<ToastSpec>()
    var failResult = false

    override fun mount(scope: ScopeRef, session: SessionRef, spec: ToastSpec, theme: ToastTheme,
                       loading: LoadingFrame?, custom: CustomContent?, emit: (Command) -> Unit) {
        frames.add(loading)
        lastTheme = theme
        assertNull(active)
        active = session
        mounted.add((spec.message as? ToastMessage.Text)?.value ?: "resource")
        if (failMount) error("mount")
        if (confirm) emit(Command.WindowAttached(session, recommendedMillis))
    }

    override fun progress(session: SessionRef, percent: Int) {
        assertEquals(session, active)
        updates.add(percent)
    }

    override fun showResult(session: SessionRef, spec: ToastSpec): Long {
        assertEquals(session, active)
        if (failResult) error("result")
        results.add(spec)
        return recommendedMillis
    }

    override fun release(session: SessionRef, reason: ToastEndReason?, released: () -> Unit) {
        assertEquals(session, active)
        releases++
        if (failRelease) {
            active = null
            error("release")
        }
        val finish = { active = null; released() }
        onExit?.invoke(finish) ?: finish()
    }

    override fun arm(at: Long?, wake: () -> Unit) {
        if (failTimer && at != null) error("timer")
        deadline = at
        this.wake = if (at == null) null else wake
    }

    fun advance(delta: Long) {
        now = Math.addExact(now, delta)
        if (deadline?.let { it <= now } == true) {
            val task = checkNotNull(wake)
            deadline = null
            wake = null
            task()
        }
    }

    fun assertEmpty() {
        assertNull(active)
        assertNull(deadline)
        assertNull(wake)
        assertEquals(0, runtime.size)
        assertEquals(0, runtime.bindingCount)
        assertEquals(0, sender.preparingCount)
    }

    fun javaSubmit(spec: ToastSpec): ToastHandle = sender.submit(spec)
    fun pageScope(): com.logan.ktoast.ToastScope = PageScope(sender, Executor { it.run() }, true, true) {}
}
