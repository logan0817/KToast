package com.logan.ktoast.internal

import com.logan.ktoast.LoadingOptions
import com.logan.ktoast.LoadingSpec
import com.logan.ktoast.PreparedSender
import com.logan.ktoast.ToastScope
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastViewFactory
import com.logan.ktoast.ToastViewOptions

/** 只有提交 Composition 后才能绑定。快捷调用仍由实际页面在执行 DSL 前登记。 */
fun deferredScope(page: () -> ToastScope): ToastScope = object : ToastScope, PreparedSender {
    override val isClosed get() = page().isClosed
    override fun submit(spec: ToastSpec) = page().submit(spec)
    override fun submitPrepared(build: () -> ToastSpec) = page().let { sender ->
        if (sender is PreparedSender) sender.submitPrepared(build) else sender.submit(build())
    }
    override fun loading(spec: LoadingSpec) = page().loading(spec)
    override fun loading(message: String, block: LoadingOptions.() -> Unit) = page().loading(message, block)
    override fun loading(messageRes: Int, block: LoadingOptions.() -> Unit) = page().loading(messageRes, block)
    override fun showView(description: String, options: ToastViewOptions, factory: ToastViewFactory) =
        page().showView(description, options, factory)
    override fun showView(description: String, options: ToastViewOptions.() -> Unit, factory: ToastViewFactory) =
        page().showView(description, options, factory)
    override fun cancelGroup(group: String) = page().cancelGroup(group)
    override fun cancelAll() = page().cancelAll()
    override fun close() = page().close()
}
