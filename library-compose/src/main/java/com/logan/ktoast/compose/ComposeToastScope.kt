package com.logan.ktoast.compose

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSavedStateRegistryOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.logan.ktoast.ToastHandle
import com.logan.ktoast.ToastScope
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastTheme
import com.logan.ktoast.ToastViewFactory
import com.logan.ktoast.ToastViewOptions
import com.logan.ktoast.ToastViews
import com.logan.ktoast.internal.deferredScope
import com.logan.ktoast.lifecycle.toastScope

/** 持有当前 Composition 的页面入口，所有操作共享核心队列。 */
class ComposeToastScope internal constructor(private val binding: PageBinding) :
    ToastScope by deferredScope(binding::page) {
    override val isClosed get() = binding.isClosed
    override fun close() = binding.close()

    fun showContent(
        description: String,
        options: ToastViewOptions.() -> Unit = {},
        content: @Composable () -> Unit
    ): ToastHandle = showView(description, options, ComposeFactory(binding, content))
}

/** 请在事件回调或已提交的 Effect 中发送提示。Preview 不需要 Activity 或运行时。 */
@Composable
fun rememberToastScope(theme: ToastTheme = ToastTheme.Default): ComposeToastScope {
    if (LocalInspectionMode.current) return remember { ComposeToastScope(PageBinding(preview = true)) }
    val host = LocalContext.current.activityHost()
    val owner = LocalLifecycleOwner.current
    val saved = LocalSavedStateRegistryOwner.current
    val parent = rememberCompositionContext()
    val binding = remember(host, owner, saved, parent, theme) { PageBinding() }
    val scope = remember(binding) { ComposeToastScope(binding) }
    DisposableEffect(binding) {
        binding.bind(host, owner, saved, parent, theme)
        onDispose { binding.close() }
    }
    return scope
}

/** 内置提示的无窗口预览，复用页面渲染器。自定义 Composable 可直接在 Preview 中调用。 */
@Composable
fun ToastContent(spec: ToastSpec, modifier: Modifier = Modifier, theme: ToastTheme = ToastTheme.Default) {
    key(spec, theme, LocalConfiguration.current, LocalContext.current) {
        AndroidView(factory = { ToastViews.create(it, spec, theme) }, modifier = modifier)
    }
}

private fun Context.activityHost(): ComponentActivity {
    var cursor = this
    while (cursor is ContextWrapper) {
        if (cursor is ComponentActivity) return cursor
        val base = cursor.baseContext
        if (base === cursor) break
        cursor = base
    }
    error("rememberToastScope requires a ComponentActivity")
}

internal class PageBinding(private val preview: Boolean = false) : DefaultLifecycleObserver {
    private class Environment(val owner: LifecycleOwner, val saved: SavedStateRegistryOwner, val parent: CompositionContext)
    @Volatile private var delegate: ToastScope? = null
    @Volatile private var environment: Environment? = null
    @Volatile private var closed = preview
    val isClosed get() = closed || delegate?.isClosed == true

    fun page(): ToastScope = checkNotNull(delegate) {
        if (preview) "Preview cannot show a toast. Use ToastContent instead."
        else "Wait for composition to commit before sending a toast."
    }

    fun bind(host: ComponentActivity, owner: LifecycleOwner, saved: SavedStateRegistryOwner,
             parent: CompositionContext, theme: ToastTheme) {
        check(saved.lifecycle.currentState != Lifecycle.State.DESTROYED) { "Saved state owner is destroyed" }
        val page = host.toastScope(owner, theme)
        val env = Environment(owner, saved, parent)
        synchronized(this) {
            if (closed) return page.close()
            delegate = page
            environment = env
        }
        try {
            owner.lifecycle.addObserver(this)
            if (!closed && saved !== owner) saved.lifecycle.addObserver(this)
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun prepare(view: ComposeView) {
        val env = checkNotNull(environment) { "The toast composition is no longer available" }
        view.id = View.generateViewId()
        view.setViewTreeLifecycleOwner(env.owner)
        view.setViewTreeSavedStateRegistryOwner(env.saved)
        view.setParentCompositionContext(env.parent)
    }

    override fun onDestroy(owner: LifecycleOwner) = close()

    fun close() {
        val env = synchronized(this) {
            if (closed) return
            closed = true
            environment.also { environment = null }
        }
        try {
            delegate?.close()
        } finally {
            if (env != null) {
                val remove = Runnable {
                    env.owner.lifecycle.removeObserver(this)
                    if (env.saved !== env.owner) env.saved.lifecycle.removeObserver(this)
                }
                if (Looper.myLooper() == Looper.getMainLooper()) remove.run()
                else Handler(Looper.getMainLooper()).post(remove)
            }
        }
    }
}

private class ComposeFactory(
    private val binding: PageBinding,
    private var content: (@Composable () -> Unit)?
) : ToastViewFactory {
    override fun create(context: Context): View {
        val view = ComposeView(context)
        try {
            binding.prepare(view)
            view.setContent { content?.invoke() }
            return view
        } catch (failure: Throwable) {
            try { release(view) } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    override fun release(view: View) {
        val child = view as ComposeView
        try {
            child.disposeComposition()
        } finally {
            content = null
            child.setParentCompositionContext(null)
            child.setViewTreeLifecycleOwner(null)
            child.setViewTreeSavedStateRegistryOwner(null)
        }
    }
}
