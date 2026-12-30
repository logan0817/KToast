package com.logan.ktoast

import android.app.Activity
import com.logan.ktoast.internal.AndroidToastRuntime

/** 绑定页面，停止清理本轮请求，销毁后永久关闭。 */
interface ToastScope : ToastSender, AutoCloseable {
    val isClosed: Boolean
    fun showView(description: String, factory: ToastViewFactory): ToastHandle = showView(description, {}, factory)
    fun showView(description: String, options: ToastViewOptions, factory: ToastViewFactory): ToastHandle
    @JvmSynthetic fun showView(description: String, options: ToastViewOptions.() -> Unit, factory: ToastViewFactory): ToastHandle
    fun loading(spec: LoadingSpec): LoadingHandle
    fun loading(message: String): LoadingHandle = loading(message) {}
    fun loading(messageRes: Int): LoadingHandle = loading(messageRes) {}
    @JvmSynthetic fun loading(message: String, block: LoadingOptions.() -> Unit): LoadingHandle
    @JvmSynthetic fun loading(messageRes: Int, block: LoadingOptions.() -> Unit): LoadingHandle
    fun cancelGroup(group: String)
    fun cancelAll()
    override fun close()

    companion object {
        @JvmStatic fun create(host: Activity): ToastScope = AndroidToastRuntime.current().bind(host)
        @JvmStatic fun create(host: Activity, theme: ToastTheme): ToastScope =
            AndroidToastRuntime.current().bind(host, theme = theme)
    }
}

/** 允许在 Activity 属性初始化时声明，首次读取必须在主线程且宿主已附着。 */
fun Activity.toastScope(): Lazy<ToastScope> = lazy { ToastScope.create(this) }
fun Activity.toastScope(theme: ToastTheme): Lazy<ToastScope> = lazy { ToastScope.create(this, theme) }
