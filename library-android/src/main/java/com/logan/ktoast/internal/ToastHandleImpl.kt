package com.logan.ktoast.internal

import com.logan.ktoast.OnToastFinished
import com.logan.ktoast.ToastHandle
import com.logan.ktoast.ToastResult
import com.logan.ktoast.ToastState

internal open class ToastHandleImpl(
    override val id: Long,
    protected val loop: SerialLoop,
    cancel: () -> Unit
) : ToastHandle {
    private class Snapshot(val state: ToastState, val result: ToastResult? = null)

    @Volatile private var snapshot = Snapshot(ToastState.PENDING)
    private var requestCancel: (() -> Unit)? = cancel
    private val listeners = mutableListOf<OnToastFinished>()
    override val state get() = snapshot.state
    override val result get() = snapshot.result
    @Volatile var cancellationRequested = false
        private set

    override fun cancel(): Boolean {
        val action = synchronized(this) {
            val action = requestCancel ?: return false
            requestCancel = null
            cancellationRequested = true
            action
        }
        action()
        return true
    }

    override fun onFinished(listener: OnToastFinished): ToastHandle {
        // 注册和终态发布共用串行队列，避免并发注册时漏发或重复通知。
        loop.post {
            val completed = result
            if (completed == null) listeners.add(listener) else notify(listener, completed)
        }
        return this
    }

    fun markShowing() {
        if (!isFinished) snapshot = Snapshot(ToastState.SHOWING)
    }

    fun markSuspended() {
        if (!isFinished) snapshot = Snapshot(ToastState.SUSPENDED)
    }

    protected open fun onTerminal() = Unit

    fun finish(result: ToastResult) {
        synchronized(this) {
            if (isFinished) return
            requestCancel = null
            snapshot = Snapshot(ToastState.FINISHED, result)
            onTerminal()
        }
        listeners.forEach { notify(it, result) }
        listeners.clear()
    }

    private fun notify(listener: OnToastFinished, result: ToastResult) {
        loop.post {
            try {
                listener.onFinished(result)
            } catch (error: Exception) {
                loop.report(error)
            }
        }
    }
}
