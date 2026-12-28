package com.logan.ktoast.internal

import com.logan.ktoast.Delivery
import com.logan.ktoast.LoadingSpec
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.ToastResult
import com.logan.ktoast.ToastSpec

internal class RuntimePolicy(
    val maxPendingRequests: Int = 32,
    val maxWaitMillis: Long = 10_000,
    val maxDedupeEntries: Int = 128,
    val maxLoading: Int = 4
) {
    init { require(maxPendingRequests > 0 && maxWaitMillis > 0 && maxDedupeEntries > 0 && maxLoading > 0) }
}

internal data class ScopeRef(val id: Long, val epoch: Long)
internal data class SessionRef(val id: Long, val token: Long)
internal data class LoadingFrame(val percent: Int? = null)
internal data class ReplacementKey(val scope: ScopeRef, val group: String?, val key: String?)

// 单调递增的 id 同时作为提交序号，与 DSL 的完成顺序无关。
internal class Submission(
    val id: Long,
    val scope: ScopeRef,
    val submittedAt: Long,
    val spec: ToastSpec,
    val loading: LoadingSpec? = null
) {
    val replacement = when (spec.delivery) {
        Delivery.Replace, is Delivery.Debounce -> ReplacementKey(scope, spec.group, spec.key)
        else -> null
    }
}

internal sealed interface Command {
    class Submit(val request: Submission) : Command
    class Progress(val id: Long, val percent: Int) : Command
    class Complete(val id: Long, val sequence: Long, val result: ToastSpec) : Command
    class ResultApplied(val session: SessionRef, val recommendedMillis: Long) : Command
    class Cancel(val id: Long) : Command
    class CancelScope(
        val scope: ScopeRef,
        val group: String?,
        val through: Long,
        val reason: ToastEndReason
    ) : Command
    class WindowAttached(val session: SessionRef, val recommendedMillis: Long = 0) : Command
    /** show() 正常返回即完成系统提交。API 30 起，平台可能稍后才展示。 */
    class SystemSubmitted(val session: SessionRef, val displayMillis: Long, val callbacks: Boolean) : Command
    class SystemShown(val session: SessionRef) : Command
    class End(val session: SessionRef, val reason: ToastEndReason) : Command
    class Released(val session: SessionRef) : Command
    class Wake(val revision: Long) : Command
    class AlarmFailed(val revision: Long) : Command
}

internal sealed interface Effect {
    class Mount(val session: SessionRef, val spec: ToastSpec, val loading: LoadingFrame?) : Effect
    class Progress(val session: SessionRef, val percent: Int) : Effect
    class ShowResult(val session: SessionRef, val spec: ToastSpec) : Effect
    /** reason 为空表示让位，收到 Released 后仍保留操作。 */
    class Release(val session: SessionRef, val reason: ToastEndReason?) : Effect
    class Suspended(val id: Long) : Effect
    class Showing(val id: Long) : Effect
    class Finish(val id: Long, val result: ToastResult) : Effect
    class Arm(val at: Long?, val revision: Long) : Effect
}
