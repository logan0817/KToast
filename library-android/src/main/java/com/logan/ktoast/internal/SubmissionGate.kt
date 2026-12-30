package com.logan.ktoast.internal

import com.logan.ktoast.LoadingSpec
import com.logan.ktoast.CustomContent
import com.logan.ktoast.PreparedSender
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.ToastHandle
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastTheme

internal class Stamp(val id: Long, val scope: ScopeRef, val at: Long, var rejected: ToastEndReason?, val theme: ToastTheme) {
    val canceledGroups = mutableSetOf<String>()
    val superseded = mutableSetOf<ReplacementKey>()
}

/** 只在准备期持有取消边界，DSL 和调度都在锁外执行。每个入口绑定一个独立作用域。 */
internal class SubmissionGate(private val runtime: ToastRuntime, val scopeId: Long) : PreparedSender {
    private var scope = ScopeRef(scopeId, 1)
    private var unavailable: ToastEndReason? = null
    private val preparing = mutableSetOf<Stamp>()
    private var latest = 0L
    val preparingCount get() = synchronized(this) { preparing.size }
    val isClosed get() = synchronized(this) { unavailable == SCOPE_CLOSED }

    override fun submit(spec: ToastSpec) = submitPrepared { spec }

    override fun submitPrepared(build: () -> ToastSpec): ToastHandle = prepare(build) { stamp, spec ->
        runtime.submit(this, stamp, spec)
    }

    fun loading(build: () -> LoadingSpec) = prepare(build) { stamp, spec ->
        runtime.loading(this, stamp, spec)
    }

    fun custom(build: () -> CustomContent) = prepare(build) { stamp, custom ->
        runtime.submit(this, stamp, custom.spec, custom)
    }

    private inline fun <S, H> prepare(build: () -> S, submit: (Stamp, S) -> H): H {
        val stamp = synchronized(this) {
            latest = runtime.nextId()
            Stamp(latest, scope, runtime.now(), unavailable, runtime.theme).also { preparing.add(it) }
        }
        val spec = try {
            build()
        } catch (failure: Throwable) {
            synchronized(this) { preparing.remove(stamp) }
            throw failure
        }
        return submit(stamp, spec)
    }

    @Synchronized fun checkSubmission(stamp: Stamp, request: Submission): ToastEndReason? {
        check(preparing.remove(stamp))
        return when {
            stamp.rejected != null -> stamp.rejected
            request.spec.group in stamp.canceledGroups -> CANCELED
            request.replacement in stamp.superseded -> REPLACED
            else -> null
        }
    }

    // 只有接纳成功的替换才阻止更早的慢 DSL 覆盖它，即使新提示已经结束。
    @Synchronized fun accepted(request: Submission) {
        val key = request.replacement ?: return
        preparing.forEach {
            if (it.scope == request.scope && it.id < request.id) it.superseded.add(key)
        }
    }

    @Synchronized fun unavailableAt(ref: ScopeRef): ToastEndReason? =
        if (ref != scope) OWNER_STOPPED else unavailable

    fun cancelGroup(group: String) {
        require(group.isNotBlank())
        invalidate(CANCELED, group)
    }

    fun cancelAll() = invalidate(CANCELED)
    fun stop() = invalidate(OWNER_STOPPED)
    fun close(destroyed: Boolean = false) = invalidate(if (destroyed) OWNER_DESTROYED else SCOPE_CLOSED)

    @Synchronized fun start() {
        if (unavailable != OWNER_STOPPED) return
        scope = scope.copy(epoch = scope.epoch + 1)
        unavailable = null
    }

    private fun invalidate(reason: ToastEndReason, group: String? = null) {
        val command = synchronized(this) {
            if (unavailable == SCOPE_CLOSED || (reason == OWNER_STOPPED && unavailable == OWNER_STOPPED)) return
            if (reason != CANCELED) unavailable = if (reason == OWNER_STOPPED) reason else SCOPE_CLOSED
            preparing.filter { it.scope == scope && it.rejected == null }.forEach {
                if (group == null) it.rejected = reason else it.canceledGroups.add(group)
            }
            Command.CancelScope(scope, group, latest, reason)
        }
        runtime.dispatch(command)
    }
}
