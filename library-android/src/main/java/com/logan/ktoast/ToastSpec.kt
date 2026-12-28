package com.logan.ktoast

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

sealed interface ToastMessage {
    data class Text(val value: String) : ToastMessage {
        init { require(value.isNotBlank()) }
    }

    data class Resource(val id: Int) : ToastMessage {
        init { require(id != 0) }
    }
}

enum class ToastType { NORMAL, SUCCESS, ERROR, WARNING, INFO }
enum class ToastPosition { TOP, CENTER, BOTTOM }

internal fun Duration.checkedMillis(allowZero: Boolean = false): Long {
    require(isFinite() && (this >= 1.milliseconds || (allowZero && this == Duration.ZERO)))
    return inWholeMilliseconds
}

sealed interface Delivery {
    data object Replace : Delivery
    data object Queue : Delivery
    class Dedupe(val window: Duration) : Delivery {
        init { window.checkedMillis() }
    }
    class Debounce(val window: Duration) : Delivery {
        init { window.checkedMillis() }
    }

    companion object {
        @JvmStatic fun dedupeMillis(value: Long) = Dedupe(value.milliseconds)
        @JvmStatic fun debounceMillis(value: Long) = Debounce(value.milliseconds)
    }
}

@DslMarker
annotation class ToastDsl

@ToastDsl
sealed class ToastRequestOptions protected constructor(preset: ToastPreset? = null) {
    var position = preset?.position ?: ToastPosition.BOTTOM
    var duration: Duration = preset?.durationMillis?.milliseconds ?: 2.seconds
    var delay: Duration = preset?.delayMillis?.milliseconds ?: Duration.ZERO
    var maxWait: Duration? = preset?.maxWaitMillis?.milliseconds
    var group: String? = preset?.group
    var key: String? = preset?.key
    var delivery: Delivery = preset?.delivery ?: Delivery.Replace
    var offsetYDp: Float = preset?.offsetYDp ?: 0f
    var avoidIme: Boolean = preset?.avoidIme ?: false
    var animated: Boolean = preset?.animated ?: true
}

open class ToastOptions internal constructor(internal val preset: ToastPreset? = null) : ToastRequestOptions(preset) {
    private var style: StyleOptions? = null
    fun style(block: StyleOptions.() -> Unit) {
        (style ?: StyleOptions().also { style = it }).apply(block)
    }
    internal fun freezeStyle() = style?.build()
    internal var descriptionMessage: ToastMessage? = null
        private set
    var description: String?
        get() = (descriptionMessage as? ToastMessage.Text)?.value
        set(value) {
            descriptionMessage = value?.let { ToastMessage.Text(it) }
        }

    fun descriptionResource(id: Int) {
        descriptionMessage = ToastMessage.Resource(id)
    }
}

class ShowOptions internal constructor(preset: ToastPreset? = null) : ToastOptions(preset) {
    var type = preset?.type ?: ToastType.NORMAL
}

/** 消息和模板共用 Java 链式选项，正文和描述只能加到消息。 */
sealed class ToastOptionsBuilder<B : ToastOptionsBuilder<B>> protected constructor(internal val options: ShowOptions) {
    internal var style: ToastStyle? = null
        private set
    protected abstract val self: B

    private inline fun change(action: () -> Unit): B {
        action()
        return self
    }

    fun style(value: ToastStyle) = change { style = value }
    fun offsetYDp(value: Float) = change { options.offsetYDp = value }
    fun avoidIme(value: Boolean) = change { options.avoidIme = value }
    fun animated(value: Boolean) = change { options.animated = value }

    fun type(value: ToastType) = change { options.type = value }
    fun position(value: ToastPosition) = change { options.position = value }
    fun durationMillis(value: Long) = change { options.duration = value.milliseconds }
    fun delayMillis(value: Long) = change { options.delay = value.milliseconds }
    fun maxWaitMillis(value: Long) = change { options.maxWait = value.milliseconds }
    fun group(value: String) = change { options.group = value }
    fun key(value: String) = change { options.key = value }
    fun delivery(value: Delivery) = change { options.delivery = value }
}

class ToastSpec private constructor(
    val message: ToastMessage,
    val type: ToastType,
    options: ToastRequestOptions,
    val style: ToastStyle? = null
) {
    internal val presetStyle = (options as? ToastOptions)?.preset?.style
    val offsetYDp = options.offsetYDp
    val avoidIme = options.avoidIme
    val animated = options.animated
    val description = (options as? ToastOptions)?.descriptionMessage
    val position = options.position
    val durationMillis = options.duration.checkedMillis()
    val delayMillis = options.delay.checkedMillis(allowZero = true)
    val maxWaitMillis = options.maxWait?.checkedMillis()
    val group = options.group
    val key = options.key
    val delivery = options.delivery

    init {
        require(offsetYDp.isFinite())
        require(group == null || group.isNotBlank())
        require(key == null || key.isNotBlank())
    }

    class Builder private constructor(private val message: ToastMessage, preset: ToastPreset?) :
        ToastOptionsBuilder<Builder>(ShowOptions(preset)) {
        constructor(message: String) : this(ToastMessage.Text(message), null)
        constructor(messageRes: Int) : this(ToastMessage.Resource(messageRes), null)
        constructor(message: String, preset: ToastPreset) : this(ToastMessage.Text(message), preset)
        constructor(messageRes: Int, preset: ToastPreset) : this(ToastMessage.Resource(messageRes), preset)
        override val self get() = this
        fun description(value: String) = apply { options.description = value }
        fun description(value: Int) = apply { options.descriptionResource(value) }
        fun build() = ToastSpec(message, options.type, options, style)
    }

    internal companion object {
        fun freeze(message: ToastMessage, type: ToastType, options: ToastOptions) =
            ToastSpec(message, type, options, options.freezeStyle())

        fun custom(description: String, options: ToastViewOptions) =
            ToastSpec(ToastMessage.Text(description), ToastType.NORMAL, options)
    }
}

fun toastSpec(message: String, block: ShowOptions.() -> Unit = {}): ToastSpec =
    buildSpec(ToastMessage.Text(message), block)

fun toastSpec(messageRes: Int, block: ShowOptions.() -> Unit = {}): ToastSpec =
    buildSpec(ToastMessage.Resource(messageRes), block)

fun toastSpec(message: String, preset: ToastPreset, block: ShowOptions.() -> Unit = {}): ToastSpec =
    buildSpec(ToastMessage.Text(message), block, preset)

fun toastSpec(messageRes: Int, preset: ToastPreset, block: ShowOptions.() -> Unit = {}): ToastSpec =
    buildSpec(ToastMessage.Resource(messageRes), block, preset)

private fun buildSpec(message: ToastMessage, block: ShowOptions.() -> Unit, preset: ToastPreset? = null): ToastSpec {
    val options = ShowOptions(preset).apply(block)
    return ToastSpec.freeze(message, options.type, options)
}
