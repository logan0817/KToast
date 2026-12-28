@file:JvmName("ToastScopes")

package com.logan.ktoast.lifecycle

import android.app.Activity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.logan.ktoast.ToastScope
import com.logan.ktoast.ToastTheme
import com.logan.ktoast.internal.ScopeOwner
import java.lang.ref.WeakReference

/** Fragment 在 onViewCreated 中传入 viewLifecycleOwner。 */
@JvmName("create")
fun Activity.toastScope(owner: LifecycleOwner): ToastScope = ScopeOwner.bind(this, LifecycleBinding(owner))

@JvmName("create")
fun Activity.toastScope(owner: LifecycleOwner, theme: ToastTheme): ToastScope =
    ScopeOwner.bind(this, LifecycleBinding(owner), theme)

internal class LifecycleBinding(private val owner: LifecycleOwner) : ScopeOwner {
    override fun observe(started: (Boolean) -> Unit, destroyed: () -> Unit): AutoCloseable {
        val lifecycle = owner.lifecycle
        check(lifecycle.currentState != Lifecycle.State.DESTROYED) { "Cannot bind a destroyed LifecycleOwner" }
        val reference = WeakReference(lifecycle)
        val observer = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = started(true)
            override fun onStop(owner: LifecycleOwner) = started(false)
            override fun onDestroy(owner: LifecycleOwner) = destroyed()
        }
        val subscription = AutoCloseable { reference.get()?.removeObserver(observer) }
        try {
            lifecycle.addObserver(observer)
            when (lifecycle.currentState) {
                Lifecycle.State.DESTROYED -> destroyed()
                else -> started(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            }
        } catch (failure: Throwable) {
            subscription.close()
            throw failure
        }
        return subscription
    }
}
