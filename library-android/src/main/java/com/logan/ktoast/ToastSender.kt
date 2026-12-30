package com.logan.ktoast

fun interface ToastSender {
    fun submit(spec: ToastSpec): ToastHandle

    fun show(message: String): ToastHandle = show(message) {}
    fun show(messageRes: Int): ToastHandle = show(messageRes) {}
    fun show(message: String, preset: ToastPreset): ToastHandle = show(message, preset) {}
    fun show(messageRes: Int, preset: ToastPreset): ToastHandle = show(messageRes, preset) {}
    @JvmSynthetic fun show(message: String, preset: ToastPreset, block: ShowOptions.() -> Unit): ToastHandle =
        prepared { toastSpec(message, preset, block) }
    @JvmSynthetic fun show(messageRes: Int, preset: ToastPreset, block: ShowOptions.() -> Unit): ToastHandle =
        prepared { toastSpec(messageRes, preset, block) }
    @JvmSynthetic fun show(message: String, block: ShowOptions.() -> Unit): ToastHandle =
        prepared { toastSpec(message, block) }
    @JvmSynthetic fun show(messageRes: Int, block: ShowOptions.() -> Unit): ToastHandle =
        prepared { toastSpec(messageRes, block) }

    fun success(message: String): ToastHandle = success(message) {}
    fun success(messageRes: Int): ToastHandle = success(messageRes) {}
    @JvmSynthetic fun success(message: String, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Text(message), ToastType.SUCCESS, ToastOptions().apply(block)) }
    @JvmSynthetic fun success(messageRes: Int, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Resource(messageRes), ToastType.SUCCESS, ToastOptions().apply(block)) }

    fun error(message: String): ToastHandle = error(message) {}
    fun error(messageRes: Int): ToastHandle = error(messageRes) {}
    @JvmSynthetic fun error(message: String, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Text(message), ToastType.ERROR, ToastOptions().apply(block)) }
    @JvmSynthetic fun error(messageRes: Int, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Resource(messageRes), ToastType.ERROR, ToastOptions().apply(block)) }

    fun warning(message: String): ToastHandle = warning(message) {}
    fun warning(messageRes: Int): ToastHandle = warning(messageRes) {}
    @JvmSynthetic fun warning(message: String, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Text(message), ToastType.WARNING, ToastOptions().apply(block)) }
    @JvmSynthetic fun warning(messageRes: Int, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Resource(messageRes), ToastType.WARNING, ToastOptions().apply(block)) }

    fun info(message: String): ToastHandle = info(message) {}
    fun info(messageRes: Int): ToastHandle = info(messageRes) {}
    @JvmSynthetic fun info(message: String, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Text(message), ToastType.INFO, ToastOptions().apply(block)) }
    @JvmSynthetic fun info(messageRes: Int, block: ToastOptions.() -> Unit): ToastHandle =
        prepared { ToastSpec.freeze(ToastMessage.Resource(messageRes), ToastType.INFO, ToastOptions().apply(block)) }
}

// 框架的作用域必须在执行 DSL 之前登记。自定义发送器仍只需实现 submit。
internal interface PreparedSender : ToastSender {
    fun submitPrepared(build: () -> ToastSpec): ToastHandle
}

private fun ToastSender.prepared(build: () -> ToastSpec): ToastHandle =
    if (this is PreparedSender) submitPrepared(build) else submit(build())
