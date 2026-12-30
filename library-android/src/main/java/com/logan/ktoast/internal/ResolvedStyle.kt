package com.logan.ktoast.internal

import android.content.Context
import android.os.Build
import android.util.TypedValue
import com.logan.ktoast.R
import kotlin.math.roundToInt

/** 仅由一次渲染持有。布局位置与时间由请求决定，XML 只负责视觉属性。 */
internal class ResolvedStyle(
    var textColor: Int = 0xFFFFFFFF.toInt(),
    var backgroundColor: Int = 0xE6323232.toInt(),
    var backgroundRadius: Float = 24f,
    var textSize: Float = 14f,
    var paddingHorizontal: Int = 24,
    var paddingVertical: Int = 12,
    var icon: Int? = null,
    var iconColor: Int? = null,
    var iconSize: Float = 24f,
    var iconPadding: Int = 8,
    var maxLines: Int = 4,
    var maxWidthRatio: Float = 0.8f,
    var minWidth: Int = 0,
    var minHeight: Int = 0,
    var borderColor: Int? = null,
    var borderWidth: Int = 0,
) {
    fun applyXml(context: Context, styleRes: Int) {
        require(context.resources.getResourceTypeName(styleRes) == "style") {
            "ToastStyle.styleRes must reference a style resource."
        }
        // 空主题只判断品牌及父样式的声明，实际取值仍通过宿主解析 ?attr。
        val declarations = context.resources.newTheme().obtainStyledAttributes(styleRes, R.styleable.KToastStyle)
        val declared = try {
            BooleanArray(R.styleable.KToastStyle.size) { declarations.hasValue(it) }
        } finally {
            declarations.recycle()
        }
        val values = context.obtainStyledAttributes(styleRes, R.styleable.KToastStyle)
        val metrics = context.resources.displayMetrics
        fun dp(index: Int, fallback: Float): Float =
            if (values.hasValue(index)) values.getDimension(index, 0f) / metrics.density else fallback
        try {
            for (index in declared.indices) {
                if (!declared[index]) continue
                when (index) {
                    R.styleable.KToastStyle_kToastTextColor -> textColor = values.getColor(index, textColor)
                    R.styleable.KToastStyle_kToastBackgroundColor -> backgroundColor = values.getColor(index, backgroundColor)
                    R.styleable.KToastStyle_kToastBackgroundRadius -> backgroundRadius = dp(index, backgroundRadius)
                    R.styleable.KToastStyle_kToastTextSize -> if (values.hasValue(index)) {
                        val value = TypedValue()
                        values.getValue(index, value)
                        // 保留 sp 原值，避免大字体的非线性缩放在再次设置 TextView 字号时被重复计算。
                        textSize = if (value.type == TypedValue.TYPE_DIMENSION &&
                            (value.data and TypedValue.COMPLEX_UNIT_MASK) == TypedValue.COMPLEX_UNIT_SP) {
                            TypedValue.complexToFloat(value.data)
                        } else {
                            val pixels = values.getDimension(index, 0f)
                            if (Build.VERSION.SDK_INT >= 34) {
                                TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, pixels, metrics)
                            } else {
                                @Suppress("DEPRECATION")
                                (pixels / metrics.scaledDensity)
                            }
                        }
                    }
                    R.styleable.KToastStyle_kToastPaddingHorizontal -> paddingHorizontal = dp(index, paddingHorizontal.toFloat()).roundToInt()
                    R.styleable.KToastStyle_kToastPaddingVertical -> paddingVertical = dp(index, paddingVertical.toFloat()).roundToInt()
                    R.styleable.KToastStyle_kToastIcon -> if (values.hasValue(index)) {
                        icon = values.getResourceId(index, 0).takeIf { it != 0 }
                    }
                    R.styleable.KToastStyle_kToastIconColor -> if (values.hasValue(index)) {
                        iconColor = values.getColor(index, textColor)
                    }
                    R.styleable.KToastStyle_kToastIconSize -> iconSize = dp(index, iconSize)
                    R.styleable.KToastStyle_kToastIconPadding -> iconPadding = dp(index, iconPadding.toFloat()).roundToInt()
                    R.styleable.KToastStyle_kToastMaxLines -> maxLines = values.getInt(index, maxLines)
                    R.styleable.KToastStyle_kToastMaxWidthRatio -> maxWidthRatio = values.getFloat(index, maxWidthRatio)
                    R.styleable.KToastStyle_kToastMinWidth -> minWidth = dp(index, minWidth.toFloat()).roundToInt()
                    R.styleable.KToastStyle_kToastMinHeight -> minHeight = dp(index, minHeight.toFloat()).roundToInt()
                    R.styleable.KToastStyle_kToastBorderColor -> if (values.hasValue(index)) {
                        borderColor = values.getColor(index, 0)
                    }
                    R.styleable.KToastStyle_kToastBorderWidth -> borderWidth = dp(index, borderWidth.toFloat()).roundToInt()
                }
            }
            // 隐藏优先于图标声明，不依赖 aapt 分配的属性顺序。
            if (declared[R.styleable.KToastStyle_kToastShowIcon] &&
                !values.getBoolean(R.styleable.KToastStyle_kToastShowIcon, true)) icon = null
        } finally {
            values.recycle()
        }
    }
}
