package com.logan.ktoast.internal

import android.content.Context
import android.os.Build
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import com.logan.ktoast.CustomContent

/** 保持 WRAP_CONTENT，让子 View 和子 Composition 可以在附着后重新测量。 */
@android.annotation.SuppressLint("ViewConstructor") // 只由窗口会话创建，不支持 XML 实例化。
internal class CustomPanel(context: Context, private val content: CustomContent) : FrameLayout(context) {
    var widthLimit = 1
    var heightLimit = 1
    private var owned: View? = null

    fun create() {
        val child = content.factory.create(context)
        require(child.parent == null && !child.isAttachedToWindow) { "Toast content already has a parent" }
        owned = child
        contentDescription = content.spec.message.resolve(context)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        addView(child, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fun limit(spec: Int, max: Int): Int {
            val size = if (MeasureSpec.getMode(spec) == MeasureSpec.UNSPECIFIED) max else minOf(MeasureSpec.getSize(spec), max)
            return MeasureSpec.makeMeasureSpec(size, MeasureSpec.AT_MOST)
        }
        super.onMeasure(limit(widthMeasureSpec, widthLimit), limit(heightMeasureSpec, heightLimit))
    }

    fun recommendedMillis(base: Long): Long {
        if (Build.VERSION.SDK_INT < 29 || base >= Int.MAX_VALUE) return base
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val flags = AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS or
            (if (content.interactive) AccessibilityManager.FLAG_CONTENT_CONTROLS else 0)
        return maxOf(base, manager.getRecommendedTimeoutMillis(base.toInt(), flags).toLong())
    }

    fun release() {
        val child = owned ?: return
        owned = null
        try {
            removeView(child)
        } finally {
            content.factory.release(child)
        }
    }
}
