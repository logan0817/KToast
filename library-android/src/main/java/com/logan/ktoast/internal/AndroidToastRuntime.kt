package com.logan.ktoast.internal

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.CustomContent
import com.logan.ktoast.ToastScope
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastTheme
import java.lang.ref.WeakReference
import java.util.concurrent.Executor

/** 窗口层在此接收已经确认有效的宿主。挂载失败也可能需要释放部分资源。 */
internal interface PagePresentation : LoadingPresentation {
    fun mount(host: Activity, session: SessionRef, spec: ToastSpec, theme: ToastTheme, pageTheme: ToastTheme,
              loading: LoadingFrame?, custom: CustomContent?, emit: (Command) -> Unit)
    fun exit(session: SessionRef, done: () -> Unit) = done()
    fun release(session: SessionRef)
}

/** 在 Application 启动时安装，早于首次 Activity 启动。一个进程共享一条展示队列。 */
internal class AndroidToastRuntime private constructor(
    private val app: Application,
    private val presentation: PagePresentation,
    private val systemFactory: SystemToastFactory
) : Application.ActivityLifecycleCallbacks, PresentationPort, AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private val main = Executor { task ->
        if (Looper.myLooper() === handler.looper) task.run() else check(handler.post(task))
    }
    private val runtime = ToastRuntime(main, SystemClock::uptimeMillis, this)
    val global = runtime.newScope()
    var theme: ToastTheme
        get() = runtime.theme
        set(value) { checkMain(); runtime.theme = value }
    private class Binding(host: Activity, val page: PageScope, val theme: ToastTheme) {
        val activity = WeakReference(host)
    }
    private val bindings = mutableMapOf<Long, Binding>()
    private val started = mutableListOf<WeakReference<Activity>>()
    private var alarm: Runnable? = null
    private sealed class Mounted(val ref: SessionRef) {
        class Panel(ref: SessionRef, val scopeId: Long, host: Activity) : Mounted(ref) {
            val activity = WeakReference(host)
        }
        class Native(ref: SessionRef, val session: SystemSession) : Mounted(ref)
    }
    private var mounted: Mounted? = null
    private var exitFallback: Runnable? = null
    val scopeCount get() = bindings.size
    val isIdle get() = runtime.size == 0 && runtime.bindingCount == 0 && mounted == null && alarm == null

    fun bind(host: Activity, owner: ScopeOwner? = null, theme: ToastTheme = ToastTheme.Default): ToastScope {
        checkMain()
        check(installed === this && host.application === app && !host.isFinishing && !host.isDestroyed) {
            "Cannot bind an unavailable Activity"
        }
        val page = PageScope(runtime.newScope(), main, isStarted(host), owner == null,
            onInactive = { if ((mounted as? Mounted.Panel)?.scopeId == it) exitFallback?.run() }) { bindings.remove(it) }
        bindings[page.id] = Binding(host, page, theme)
        try {
            if (owner != null) page.observe(owner.observe(page::ownerStarted, page::destroy))
        } catch (failure: Throwable) {
            page.close()
            throw failure
        }
        return page
    }

    override fun mount(scope: ScopeRef, session: SessionRef, spec: ToastSpec, theme: ToastTheme,
                       loading: LoadingFrame?, custom: CustomContent?, emit: (Command) -> Unit) {
        checkMain()
        check(mounted == null)
        if (installed !== this) return emit(Command.End(session, ToastEndReason.SCOPE_CLOSED))
        if (scope.id == global.scopeId) {
            check(loading == null && custom == null)
            val host = foregroundHost()
            if (host == null) {
                val next = SystemSession(session, systemFactory.create(app, spec), emit)
                mounted = Mounted.Native(session, next)
                next.mount()
            } else {
                mounted = Mounted.Panel(session, scope.id, host)
                presentation.mount(host, session, spec, theme, ToastTheme.Default, null, null, emit)
            }
            return
        }
        val binding = bindings[scope.id]
        val host = binding?.activity?.get()
        if (host == null || host.isFinishing || host.isDestroyed) {
            emit(Command.End(session, ToastEndReason.HOST_UNAVAILABLE))
        } else if (!isStarted(host)) {
            emit(Command.End(session, ToastEndReason.OWNER_STOPPED))
        } else {
            mounted = Mounted.Panel(session, scope.id, host)
            presentation.mount(host, session, spec, theme, binding.theme, loading, custom, emit)
        }
    }

    override fun progress(session: SessionRef, percent: Int) {
        checkMain()
        check((mounted as? Mounted.Panel)?.ref == session)
        presentation.progress(session, percent)
    }

    override fun showResult(session: SessionRef, spec: ToastSpec): Long {
        checkMain()
        check((mounted as? Mounted.Panel)?.ref == session)
        return presentation.showResult(session, spec)
    }

    override fun release(session: SessionRef, reason: ToastEndReason?, released: () -> Unit) {
        checkMain()
        val active = mounted?.takeIf { it.ref == session } ?: return released()
        val finish = Runnable {
            if (mounted !== active) return@Runnable
            exitFallback?.let(handler::removeCallbacks)
            exitFallback = null
            mounted = null
            try {
                when (active) {
                    is Mounted.Panel -> presentation.release(session)
                    is Mounted.Native -> active.session.release()
                }
            } catch (error: Exception) {
                // 动画回调可能在原来的串行任务结束后触发，必须在这里隔离异常。
                runtime.report(error)
            } finally {
                released()
            }
        }
        if (active !is Mounted.Panel || reason != ToastEndReason.COMPLETED) return finish.run()
        // 动画被系统中断时也必须归还展示位置。旧动画回调不能结束下一会话。
        exitFallback = finish
        if (!handler.postDelayed(finish, 500L)) return finish.run()
        try {
            presentation.exit(session, finish::run)
        } catch (error: Exception) {
            runtime.report(error)
            finish.run()
        }
    }

    override fun arm(at: Long?, wake: () -> Unit) {
        checkMain()
        alarm?.let(handler::removeCallbacks)
        alarm = null
        if (at != null) {
            val task = Runnable { alarm = null; wake() }
            check(handler.postAtTime(task, at))
            alarm = task
        }
    }

    private fun isStarted(host: Activity) = started.any { it.get() === host }
    private fun foregroundHost(): Activity? {
        var latest: Activity? = null
        for (reference in started.asReversed()) {
            val host = reference.get() ?: continue
            if (host.isFinishing || host.isDestroyed) continue
            val decor = host.window.peekDecorView() ?: continue
            if (!decor.isAttachedToWindow || decor.windowToken == null || !decor.isShown) continue
            if (decor.hasWindowFocus()) return host
            if (latest == null) latest = host
        }
        return latest
    }

    private fun removeHost(activity: Activity) {
        started.removeAll { it.get() == null || it.get() === activity }
        val panel = mounted as? Mounted.Panel ?: return
        if (panel.scopeId != global.scopeId || panel.activity.get() !== activity) return
        runtime.dispatch(Command.End(panel.ref, ToastEndReason.HOST_UNAVAILABLE))
        if (mounted === panel) exitFallback?.run()
    }

    private fun pages(host: Activity) = bindings.values.filter { it.activity.get() === host }.map { it.page }

    override fun onActivityStarted(activity: Activity) {
        started.removeAll { it.get() == null || it.get() === activity }
        started.add(WeakReference(activity))
        pages(activity).forEach { it.hostStarted(true) }
    }

    override fun onActivityStopped(activity: Activity) {
        // 先关闭宿主展示资格，避免取消第一个作用域时把第二个作用域的消息挂到旧窗口。
        removeHost(activity)
        pages(activity).forEach { it.hostStarted(false) }
    }

    override fun onActivityDestroyed(activity: Activity) {
        removeHost(activity)
        pages(activity).forEach { it.destroy() }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) {
        if (isStarted(activity)) {
            started.removeAll { it.get() == null || it.get() === activity }
            started.add(WeakReference(activity))
        }
    }
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

    override fun close() {
        checkMain()
        if (installed !== this) return
        installed = null
        app.unregisterActivityLifecycleCallbacks(this)
        started.clear()
        global.close()
        exitFallback?.run()
        bindings.values.toList().forEach { it.page.close() }
        arm(null) {}
    }

    companion object {
        @Volatile private var installed: AndroidToastRuntime? = null
        private fun checkMain() = check(Looper.myLooper() === Looper.getMainLooper()) {
            "Page binding requires the Android main thread"
        }

        fun current() = checkNotNull(installed) { "Install the toast runtime before starting activities" }

        fun initialize(app: Application) {
            checkMain()
            val existing = installed
            if (existing == null) install(app) else check(existing.app === app)
        }

        fun install(app: Application, presentation: PagePresentation = WindowHost(),
                    systemFactory: SystemToastFactory = AndroidSystemToast): AndroidToastRuntime {
            checkMain()
            check(installed == null) { "The toast runtime is already installed" }
            val runtime = AndroidToastRuntime(app, presentation, systemFactory)
            app.registerActivityLifecycleCallbacks(runtime)
            installed = runtime
            return runtime
        }
    }
}
