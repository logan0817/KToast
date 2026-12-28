package com.logan.ktoast

import android.content.Context
import android.view.View
import com.logan.ktoast.internal.ViewRenderer
import kotlin.time.Duration.Companion.milliseconds

/** 在主线程创建未附着的内容。成功交给窗口的 View 在移除后交还一次。 */
fun interface ToastViewFactory {
    fun create(context: Context): View
    fun release(view: View) = Unit
}

/** 自定义内容自行绘制背景、间距和文字。交互控件需要显式声明。 */
class ToastViewOptions : ToastRequestOptions() {
    var interactive = false
    var maxWidthRatio = 0.9f
    fun durationMillis(value: Long) = apply { duration = value.milliseconds }
    fun delayMillis(value: Long) = apply { delay = value.milliseconds }
    fun maxWaitMillis(value: Long) = apply { maxWait = value.milliseconds }
}

/** 创建内置样式的独立内容，供布局预览使用，不注册运行时或添加窗口。 */
object ToastViews {
    @JvmStatic @JvmOverloads
    fun create(context: Context, spec: ToastSpec, theme: ToastTheme = ToastTheme.Default): View =
        ViewRenderer(context, spec, theme, ToastTheme.Default).content
}

internal class CustomContent(description: String, options: ToastViewOptions, val factory: ToastViewFactory) {
    val spec = ToastSpec.custom(description, options)
    val interactive = options.interactive
    val widthRatio = options.maxWidthRatio.also { require(it > 0f && it <= 1f) }
}
