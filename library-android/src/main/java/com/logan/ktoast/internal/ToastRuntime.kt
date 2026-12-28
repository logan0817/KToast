package com.logan.ktoast.internal

import com.logan.ktoast.LoadingHandle
import com.logan.ktoast.CustomContent
import com.logan.ktoast.LoadingSpec
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.ToastHandle
import com.logan.ktoast.ToastPresentation
import com.logan.ktoast.ToastResult
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastTheme
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

/** 即使执行器或平台在调用栈内同步回调，也只追加操作，不递归进入引擎。 */
internal class SerialLoop(private val executor: Executor, private val report: (String) -> Unit) {
    private val queue = ArrayDeque<() -> Unit>()
    private var scheduled = false

    fun post(action: () -> Unit) {
        synchronized(queue) {
            queue.addLast(action)
            if (scheduled) return
            scheduled = true
        }
        executor.execute {
            while (true) {
                val next = synchronized(queue) {
                    queue.pollFirst().also { if (it == null) scheduled = false }
                } ?: break
                next()
            }
        }
    }

    fun report(error: Exception) {
        try {
            report(error.javaClass.name)
        } catch (_: Exception) {
            // 诊断监听器不得中断收尾，也不能用自身递归报告错误。
        }
    }
}

internal interface LoadingPresentation {
    fun progress(session: SessionRef, percent: Int)
    fun showResult(session: SessionRef, spec: ToastSpec): Long
}

internal interface PresentationPort : LoadingPresentation {
    fun mount(scope: ScopeRef, session: SessionRef, spec: ToastSpec, theme: ToastTheme,
              loading: LoadingFrame?, custom: CustomContent?, emit: (Command) -> Unit)
    /** 可以异步退场。确认释放之前 Engine 保留原展示位置。 */
    fun release(session: SessionRef, reason: ToastEndReason?, released: () -> Unit)
    /** 替换原有唤醒，at 为空时撤销。 */
    fun arm(at: Long?, wake: () -> Unit)
}

internal class ToastRuntime(
    executor: Executor,
    val now: () -> Long,
    private val port: PresentationPort,
    policy: RuntimePolicy = RuntimePolicy(),
    report: (String) -> Unit = {}
) {
    private val loop = SerialLoop(executor, report)
    private val engine = ToastEngine(policy)
    private val ids = AtomicLong()
    @Volatile var theme = ToastTheme.Default
    private class Binding(val owner: SubmissionGate, val scope: ScopeRef, val handle: ToastHandleImpl,
                          val theme: ToastTheme, val custom: CustomContent?) {
        var attempted: SessionRef? = null
    }
    private val bindings = mutableMapOf<Long, Binding>()
    val size get() = engine.size
    val bindingCount get() = bindings.size

    fun nextId() = ids.incrementAndGet()
    fun report(error: Exception) = loop.report(error)
    fun newScope() = SubmissionGate(this, nextId())
    fun dispatch(command: Command) = loop.post { run(command) }

    fun submit(owner: SubmissionGate, stamp: Stamp, spec: ToastSpec, custom: CustomContent? = null): ToastHandle {
        val handle = ToastHandleImpl(stamp.id, loop) { dispatch(Command.Cancel(stamp.id)) }
        enqueue(owner, stamp, Submission(stamp.id, stamp.scope, stamp.at, spec), handle, custom)
        return handle
    }

    fun loading(owner: SubmissionGate, stamp: Stamp, spec: LoadingSpec): LoadingHandle {
        val handle = LoadingHandleImpl(stamp.id, loop, spec, ids, ::run) { dispatch(Command.Cancel(stamp.id)) }
        enqueue(owner, stamp, Submission(stamp.id, stamp.scope, stamp.at, spec.content(), spec), handle)
        return handle
    }

    private fun enqueue(owner: SubmissionGate, stamp: Stamp, request: Submission, handle: ToastHandleImpl,
                        custom: CustomContent? = null) {
        val id = stamp.id
        loop.post {
            val rejected = owner.checkSubmission(stamp, request)
            if (rejected != null || handle.cancellationRequested) {
                handle.finish(ToastResult(rejected ?: ToastEndReason.CANCELED, ToastPresentation.NONE))
            } else {
                bindings[id] = Binding(owner, stamp.scope, handle, stamp.theme, custom)
                val effects = engine.accept(Command.Submit(request), now())
                if (engine.contains(id)) owner.accepted(request)
                effects.forEach(::execute)
            }
        }
    }

    private fun run(command: Command) = engine.accept(command, now()).forEach(::execute)

    private inline fun present(ref: SessionRef, action: (Binding) -> Unit) {
        val binding = bindings.getValue(ref.id)
        val unavailable = binding.owner.unavailableAt(binding.scope)
        if (unavailable != null || binding.handle.cancellationRequested) {
            dispatch(Command.End(ref, unavailable ?: ToastEndReason.CANCELED))
            return
        }
        try {
            action(binding)
        } catch (error: Exception) {
            loop.report(error)
            dispatch(Command.End(ref, ToastEndReason.RENDER_FAILED))
        }
    }

    private fun execute(effect: Effect) {
        when (effect) {
            is Effect.Finish -> bindings.remove(effect.id)?.handle?.finish(effect.result)
            is Effect.Showing -> bindings.getValue(effect.id).handle.markShowing()
            is Effect.Suspended -> bindings.getValue(effect.id).handle.markSuspended()
            is Effect.Mount -> present(effect.session) { binding ->
                // 主线程拥塞时完成请求可能已排在提交之后，等其转换为结果，避免创建过时的窗口。
                if (effect.loading != null && (binding.handle as LoadingHandleImpl).completionRequested) return@present
                binding.attempted = effect.session
                port.mount(binding.scope, effect.session, effect.spec, binding.theme, effect.loading, binding.custom, ::dispatch)
            }
            is Effect.Progress -> present(effect.session) {
                if (it.attempted == effect.session) port.progress(effect.session, effect.percent)
            }
            is Effect.ShowResult -> present(effect.session) {
                val recommended = port.showResult(effect.session, effect.spec)
                dispatch(Command.ResultApplied(effect.session, recommended))
            }
            is Effect.Release -> try {
                val binding = bindings.getValue(effect.session.id)
                if (binding.attempted == effect.session) {
                    binding.attempted = null
                    port.release(effect.session, effect.reason) { dispatch(Command.Released(effect.session)) }
                } else dispatch(Command.Released(effect.session))
            } catch (error: Exception) {
                loop.report(error)
                dispatch(Command.Released(effect.session))
            }
            is Effect.Arm -> try {
                port.arm(effect.at) { dispatch(Command.Wake(effect.revision)) }
            } catch (error: Exception) {
                loop.report(error)
                if (effect.at != null) dispatch(Command.AlarmFailed(effect.revision))
            }
        }
    }
}
