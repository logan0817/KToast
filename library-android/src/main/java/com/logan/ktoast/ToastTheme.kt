package com.logan.ktoast

/** null 表示继承。图标为 0 时明确隐藏，包括语义默认图标。 */
class ToastStyle internal constructor(options: StyleOptions) {
    val backgroundColor = options.backgroundColor
    val textColor = options.textColor
    val descriptionColor = options.descriptionColor
    val cornerRadiusDp = options.cornerRadiusDp
    val textSizeSp = options.textSizeSp
    val paddingHorizontalDp = options.paddingHorizontalDp
    val paddingVerticalDp = options.paddingVerticalDp
    val maxWidthRatio = options.maxWidthRatio
    val maxLines = options.maxLines
    val icon = options.icon
    val iconColor = options.iconColor
    val iconSizeDp = options.iconSizeDp
    val styleRes = options.styleRes

    init {
        require(cornerRadiusDp == null || cornerRadiusDp.isFinite() && cornerRadiusDp >= 0)
        require(textSizeSp == null || textSizeSp.isFinite() && textSizeSp > 0)
        require(paddingHorizontalDp == null || paddingHorizontalDp.isFinite() && paddingHorizontalDp >= 0)
        require(paddingVerticalDp == null || paddingVerticalDp.isFinite() && paddingVerticalDp >= 0)
        require(maxWidthRatio == null || maxWidthRatio > 0f && maxWidthRatio <= 1f)
        require(maxLines == null || maxLines > 0)
        require(iconSizeDp == null || iconSizeDp.isFinite() && iconSizeDp > 0)
        require(styleRes != 0)
    }
}

@ToastDsl
class StyleOptions {
    var backgroundColor: Int? = null
    var textColor: Int? = null
    var descriptionColor: Int? = null
    var cornerRadiusDp: Float? = null
    var textSizeSp: Float? = null
    var paddingHorizontalDp: Float? = null
    var paddingVerticalDp: Float? = null
    var maxWidthRatio: Float? = null
    var maxLines: Int? = null
    var icon: Int? = null
    var iconColor: Int? = null
    var iconSizeDp: Float? = null
    var styleRes: Int? = null
    fun hideIcon() { icon = 0 }
    fun build() = ToastStyle(this)
}

/** 只保存样式值与资源标识。实际资源从目标窗口的主题中解析。 */
class ToastTheme private constructor(
    internal val base: ToastStyle,
    private val types: Map<ToastType, ToastStyle>
) {
    internal fun semantic(type: ToastType) = types[type]

    @ToastDsl
    class Builder {
        private val base = StyleOptions()
        private val types = mutableMapOf<ToastType, StyleOptions>()
        fun defaults(): StyleOptions = base
        fun style(type: ToastType): StyleOptions = types.getOrPut(type) { StyleOptions() }
        @JvmSynthetic fun defaults(block: StyleOptions.() -> Unit) { defaults().apply(block) }
        @JvmSynthetic fun style(type: ToastType, block: StyleOptions.() -> Unit) { style(type).apply(block) }
        fun build() = ToastTheme(base.build(), types.mapValues { it.value.build() })
    }

    companion object {
        val Default = Builder().build()
    }
}

fun toastTheme(block: ToastTheme.Builder.() -> Unit) = ToastTheme.Builder().apply(block).build()

/** 复用展示和投递选项，不捕获消息正文、回调或宿主。 */
class ToastPreset internal constructor(options: ShowOptions, val style: ToastStyle? = options.freezeStyle()) {
    val type: ToastType = options.type
    val position: ToastPosition = options.position
    val durationMillis: Long = options.duration.checkedMillis()
    val delayMillis: Long = options.delay.checkedMillis(true)
    val maxWaitMillis = options.maxWait?.checkedMillis()
    val group = options.group
    val key = options.key
    val delivery = options.delivery
    val offsetYDp: Float = options.offsetYDp
    val avoidIme: Boolean = options.avoidIme
    val animated: Boolean = options.animated

    class Builder : ToastOptionsBuilder<Builder>(ShowOptions()) {
        override val self get() = this
        fun build() = ToastPreset(options, style)
    }

    init {
        require(options.descriptionMessage == null) { "Set the description on the message" }
        require(group == null || group.isNotBlank())
        require(key == null || key.isNotBlank())
        require(offsetYDp.isFinite())
    }
}

fun toastPreset(block: ShowOptions.() -> Unit) = ToastPreset(ShowOptions().apply(block))
