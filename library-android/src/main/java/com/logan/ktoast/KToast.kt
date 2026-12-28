package com.logan.ktoast

import android.app.Application
import com.logan.ktoast.internal.AndroidToastRuntime

/** 所有重载直接转交同一个全局作用域。 */
class KToast private constructor() {
    companion object : ToastSender {
        private val gate get() = AndroidToastRuntime.current().global

        /** 在 Application 中、首个 Activity 创建前调用。 */
        @JvmStatic fun init(application: Application) = AndroidToastRuntime.initialize(application)
        @JvmStatic fun setTheme(theme: ToastTheme) { AndroidToastRuntime.current().theme = theme }
        @JvmStatic fun cancelAll() = gate.cancelAll()
        @JvmStatic fun cancelGroup(group: String) = gate.cancelGroup(group)
        @JvmStatic override fun submit(spec: ToastSpec) = gate.submit(spec)

        @JvmStatic override fun show(message: String) = gate.show(message)
        @JvmSynthetic override fun show(message: String, block: ShowOptions.() -> Unit) =
            gate.show(message, block)
        @JvmStatic override fun show(message: String, preset: ToastPreset) = gate.show(message, preset)
        @JvmSynthetic override fun show(message: String, preset: ToastPreset, block: ShowOptions.() -> Unit) =
            gate.show(message, preset, block)
        @JvmStatic override fun show(messageRes: Int) = gate.show(messageRes)
        @JvmSynthetic override fun show(messageRes: Int, block: ShowOptions.() -> Unit) =
            gate.show(messageRes, block)
        @JvmStatic override fun show(messageRes: Int, preset: ToastPreset) = gate.show(messageRes, preset)
        @JvmSynthetic override fun show(messageRes: Int, preset: ToastPreset, block: ShowOptions.() -> Unit) =
            gate.show(messageRes, preset, block)

        @JvmStatic override fun success(message: String) = gate.success(message)
        @JvmSynthetic override fun success(message: String, block: ToastOptions.() -> Unit) =
            gate.success(message, block)
        @JvmStatic override fun success(messageRes: Int) = gate.success(messageRes)
        @JvmSynthetic override fun success(messageRes: Int, block: ToastOptions.() -> Unit) =
            gate.success(messageRes, block)

        @JvmStatic override fun error(message: String) = gate.error(message)
        @JvmSynthetic override fun error(message: String, block: ToastOptions.() -> Unit) =
            gate.error(message, block)
        @JvmStatic override fun error(messageRes: Int) = gate.error(messageRes)
        @JvmSynthetic override fun error(messageRes: Int, block: ToastOptions.() -> Unit) =
            gate.error(messageRes, block)

        @JvmStatic override fun warning(message: String) = gate.warning(message)
        @JvmSynthetic override fun warning(message: String, block: ToastOptions.() -> Unit) =
            gate.warning(message, block)
        @JvmStatic override fun warning(messageRes: Int) = gate.warning(messageRes)
        @JvmSynthetic override fun warning(messageRes: Int, block: ToastOptions.() -> Unit) =
            gate.warning(messageRes, block)

        @JvmStatic override fun info(message: String) = gate.info(message)
        @JvmSynthetic override fun info(message: String, block: ToastOptions.() -> Unit) =
            gate.info(message, block)
        @JvmStatic override fun info(messageRes: Int) = gate.info(messageRes)
        @JvmSynthetic override fun info(messageRes: Int, block: ToastOptions.() -> Unit) =
            gate.info(messageRes, block)
    }
}

/** 使用全局作用域。页面内的操作建议使用页面自己的 ToastScope。 */
fun String.toast(block: ShowOptions.() -> Unit = {}): ToastHandle = KToast.show(this, block)
fun Int.toast(block: ShowOptions.() -> Unit = {}): ToastHandle = KToast.show(this, block)
