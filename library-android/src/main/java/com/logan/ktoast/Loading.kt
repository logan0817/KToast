package com.logan.ktoast

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** 只控制提示，不负责启动或取消业务任务。完成请求由调度线程按顺序处理。 */
interface LoadingHandle : ToastHandle {
    fun progress(percent: Int)
    fun success(message: String)
    fun success(messageRes: Int)
    fun error(message: String)
    fun error(messageRes: Int)
    override fun onFinished(listener: OnToastFinished): LoadingHandle
}

@ToastDsl
class LoadingOptions internal constructor() {
    var showAfter = 300.milliseconds
    var timeout = 15.seconds
    var resultDuration = 2.seconds
    var group: String? = null
    var position = ToastPosition.BOTTOM
    var offsetYDp = 0f
    var avoidIme = false
    var animated = true
}

/** 可重复使用。独立构建时不启动超时计时。 */
class LoadingSpec internal constructor(val message: ToastMessage, options: LoadingOptions) {
    val showAfterMillis = options.showAfter.checkedMillis(allowZero = true)
    val timeoutMillis = options.timeout.checkedMillis()
    val resultDurationMillis = options.resultDuration.checkedMillis()
    val group = options.group
    val position = options.position
    val offsetYDp = options.offsetYDp
    val avoidIme = options.avoidIme
    val animated = options.animated

    init {
        require(showAfterMillis < timeoutMillis) { "showAfter must be shorter than timeout" }
        require(group == null || group.isNotBlank())
        require(offsetYDp.isFinite())
    }

    internal fun content(text: ToastMessage = message, type: ToastType = ToastType.NORMAL): ToastSpec =
        ToastSpec.freeze(text, type, ToastOptions().also {
            it.delivery = Delivery.Queue
            it.duration = resultDurationMillis.milliseconds
            it.group = group
            it.position = position
            it.offsetYDp = offsetYDp
            it.avoidIme = avoidIme
            it.animated = animated
        })

    class Builder private constructor(private val message: ToastMessage) {
        constructor(message: String) : this(ToastMessage.Text(message))
        constructor(messageRes: Int) : this(ToastMessage.Resource(messageRes))
        private val options = LoadingOptions()
        fun showAfterMillis(value: Long) = apply { options.showAfter = value.milliseconds }
        fun timeoutMillis(value: Long) = apply { options.timeout = value.milliseconds }
        fun resultDurationMillis(value: Long) = apply { options.resultDuration = value.milliseconds }
        fun group(value: String) = apply { options.group = value }
        fun position(value: ToastPosition) = apply { options.position = value }
        fun offsetYDp(value: Float) = apply { options.offsetYDp = value }
        fun avoidIme(value: Boolean) = apply { options.avoidIme = value }
        fun animated(value: Boolean) = apply { options.animated = value }
        fun build() = LoadingSpec(message, options)
    }
}

fun loadingSpec(message: String, block: LoadingOptions.() -> Unit = {}) =
    LoadingSpec(ToastMessage.Text(message), LoadingOptions().apply(block))

fun loadingSpec(messageRes: Int, block: LoadingOptions.() -> Unit = {}) =
    LoadingSpec(ToastMessage.Resource(messageRes), LoadingOptions().apply(block))
