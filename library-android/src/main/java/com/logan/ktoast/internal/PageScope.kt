package com.logan.ktoast.internal

import com.logan.ktoast.LoadingOptions
import com.logan.ktoast.CustomContent
import com.logan.ktoast.ToastViewFactory
import com.logan.ktoast.ToastViewOptions
import com.logan.ktoast.LoadingSpec
import com.logan.ktoast.PreparedSender
import com.logan.ktoast.ToastScope
import com.logan.ktoast.loadingSpec
import java.util.concurrent.Executor

/** 宿主和可选 Owner 必须同时启动。生命周期事件串行，close 可从任意线程调用。 */
internal class PageScope(
    private val gate: SubmissionGate,
    private val main: Executor,
    hostStarted: Boolean,
    ownerStarted: Boolean,
    private val onInactive: (Long) -> Unit = {},
    private val detach: (Long) -> Unit
) : ToastScope, PreparedSender by gate {
    private var hostActive = hostStarted
    private var ownerActive = ownerStarted
    private var observer: AutoCloseable? = null
    private var detached = false
    override val isClosed get() = gate.isClosed
    val id get() = gate.scopeId

    init { sync() }

    override fun showView(description: String, options: ToastViewOptions, factory: ToastViewFactory) =
        gate.custom { CustomContent(description, options, factory) }

    override fun showView(description: String, options: ToastViewOptions.() -> Unit, factory: ToastViewFactory) =
        gate.custom { CustomContent(description, ToastViewOptions().apply(options), factory) }

    override fun loading(spec: LoadingSpec) = gate.loading { spec }
    override fun loading(message: String, block: LoadingOptions.() -> Unit) = gate.loading { loadingSpec(message, block) }
    override fun loading(messageRes: Int, block: LoadingOptions.() -> Unit) = gate.loading { loadingSpec(messageRes, block) }

    fun observe(subscription: AutoCloseable) {
        // addObserver 可能同步回放销毁，返回时页面已被关闭。
        if (isClosed) subscription.close() else observer = subscription
    }

    fun hostStarted(value: Boolean) {
        hostActive = value
        sync()
    }

    fun ownerStarted(value: Boolean) {
        ownerActive = value
        sync()
    }

    private fun sync() {
        if (hostActive && ownerActive) gate.start() else {
            gate.stop()
            onInactive(id)
        }
    }

    override fun cancelAll() = gate.cancelAll()
    override fun cancelGroup(group: String) = gate.cancelGroup(group)
    override fun close() = finish(destroyed = false)
    fun destroy() = finish(destroyed = true)

    private fun finish(destroyed: Boolean) {
        if (isClosed) return
        gate.close(destroyed)
        main.execute {
            if (!detached) {
                detached = true
                val previous = observer
                observer = null
                onInactive(id)
                detach(id)
                previous?.close()
            }
        }
    }
}
