package com.logan.ktoast.internal

import android.app.Activity
import com.logan.ktoast.ToastScope
import com.logan.ktoast.ToastTheme

/** 可选模块通过这个窄接口接入 Owner，核心不引用 Lifecycle 或 Fragment。 */
interface ScopeOwner {
    fun observe(started: (Boolean) -> Unit, destroyed: () -> Unit): AutoCloseable

    companion object {
        fun bind(host: Activity, owner: ScopeOwner): ToastScope = AndroidToastRuntime.current().bind(host, owner)
        fun bind(host: Activity, owner: ScopeOwner, theme: ToastTheme): ToastScope =
            AndroidToastRuntime.current().bind(host, owner, theme)
    }
}
