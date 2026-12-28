package com.logan.ktoast.internal

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.logan.ktoast.R
import com.logan.ktoast.ToastMessage
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastStyle
import com.logan.ktoast.ToastTheme
import com.logan.ktoast.ToastType
import java.text.NumberFormat
import kotlin.math.roundToInt

private class Palette(context: Context, type: ToastType) {
    private val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val accent = when (type) {
        ToastType.NORMAL -> if (night) 0xFFF7F8FA else 0xFFFFFFFF
        ToastType.SUCCESS -> if (night) 0xFF6DE4B2 else 0xFF087553
        ToastType.ERROR -> if (night) 0xFFFF9D99 else 0xFFB32636
        ToastType.WARNING -> if (night) 0xFFFFCC73 else 0xFF925005
        ToastType.INFO -> if (night) 0xFF96C6FF else 0xFF195DB5
    }.toInt()
    private val inverse = night || type == ToastType.NORMAL
    var detail: Int? = null
    val config = ResolvedStyle(
        textColor = if (inverse) Color.WHITE else 0xFF18212E.toInt(),
        backgroundColor = if (inverse) 0xFF232B38.toInt() else 0xFFFFFFFF.toInt(),
        backgroundRadius = 16f, paddingHorizontal = 16, paddingVertical = 13,
        textSize = 15f, maxWidthRatio = 0.9f, maxLines = 3,
        iconSize = 22f, iconPadding = 12, iconColor = accent,
        icon = when (type) {
            ToastType.NORMAL -> null
            ToastType.SUCCESS -> R.drawable.ktoast_style_success
            ToastType.ERROR -> R.drawable.ktoast_style_error
            ToastType.WARNING -> R.drawable.ktoast_style_warning
            ToastType.INFO -> R.drawable.ktoast_style_info
        },
        borderColor = if (inverse) 0x21FFFFFF else 0x210C213C, borderWidth = 1
    )

    fun overlay(context: Context, style: ToastStyle?) {
        if (style == null) return
        style.styleRes?.let { config.applyXml(context, it) }
        style.backgroundColor?.let { config.backgroundColor = it }
        style.textColor?.let { config.textColor = it }
        style.descriptionColor?.let { detail = it }
        style.cornerRadiusDp?.let { config.backgroundRadius = it }
        style.textSizeSp?.let { config.textSize = it }
        style.paddingHorizontalDp?.let { config.paddingHorizontal = it.roundToInt() }
        style.paddingVerticalDp?.let { config.paddingVertical = it.roundToInt() }
        style.maxWidthRatio?.let { config.maxWidthRatio = it }
        style.maxLines?.let { config.maxLines = it }
        style.icon?.let { config.icon = it.takeUnless { id -> id == 0 } }
        style.iconColor?.let { config.iconColor = it }
        style.iconSizeDp?.let { config.iconSize = it }
    }
}

internal fun Context.dp(value: Number) = (value.toFloat() * resources.displayMetrics.density).roundToInt()

internal fun ToastMessage.resolve(context: Context): String = when (this) {
    is ToastMessage.Text -> value
    is ToastMessage.Resource -> context.getString(id)
}.also { require(it.isNotBlank()) }

internal class ViewRenderer(
    context: Context, spec: ToastSpec, theme: ToastTheme, page: ToastTheme,
    loading: LoadingFrame? = null, val content: LinearLayout = LinearLayout(context)
) {
    private val palette = Palette(context, spec.type).apply {
        overlay(context, theme.base)
        overlay(context, page.base)
        overlay(context, theme.semantic(spec.type))
        overlay(context, page.semantic(spec.type))
        overlay(context, spec.presetStyle)
        overlay(context, spec.style)
    }
    private val style = palette.config
    val widthRatio = style.maxWidthRatio
    val title = TextView(context)
    val detail = spec.description?.let { TextView(context) }
    val icon = style.icon?.takeIf { loading == null }?.let { ImageView(context) }
    val indicator = loading?.let {
        ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(style.textColor)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
    private val percentFormat = loading?.let { NumberFormat.getPercentInstance() }
    val percentLabel = percentFormat?.let { formatter ->
        TextView(context).apply {
            setTextColor(style.textColor)
            textSize = style.textSize
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = paint.measureText(formatter.format(1.0)).roundToInt() + context.dp(2)
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    init {
        val message = spec.message.resolve(context)
        val description = spec.description?.resolve(context)
        val horizontal = context.dp(style.paddingHorizontal)
        val vertical = context.dp(style.paddingVertical)
        with(content) {
            removeAllViews()
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = context.resources.configuration.layoutDirection
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = listOfNotNull(message, description).joinToString(". ")
            setPadding(horizontal, vertical, horizontal, vertical)
            minimumWidth = context.dp(style.minWidth)
            minimumHeight = context.dp(style.minHeight)
            background = GradientDrawable().apply {
                setColor(style.backgroundColor)
                cornerRadius = context.dp(style.backgroundRadius).toFloat()
                style.borderColor?.let { setStroke(context.dp(style.borderWidth), it) }
            }
        }
        if (indicator != null && percentLabel != null) {
            val size = context.dp(24)
            content.addView(indicator, LinearLayout.LayoutParams(size, size).apply { marginEnd = context.dp(12) })
            content.addView(percentLabel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = context.dp(12)
            })
        }
        if (icon != null) {
            val size = context.dp(style.iconSize)
            val badge = size + context.dp(10)
            val tint = style.iconColor ?: style.textColor
            icon.setImageResource(checkNotNull(style.icon))
            icon.setColorFilter(tint)
            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = (badge - size) / 2
            icon.setPadding(pad, pad, pad, pad)
            icon.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor((tint and 0xFFFFFF) or 0x1D000000)
            }
            icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            content.addView(icon, LinearLayout.LayoutParams(badge, badge).apply {
                marginEnd = context.dp(style.iconPadding)
            })
        }
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        fun label(view: TextView, text: String, color: Int, size: Float) {
            view.text = text
            view.textSize = size
            view.setTextColor(color)
            view.includeFontPadding = false
            view.maxLines = style.maxLines.coerceAtLeast(1)
            view.ellipsize = TextUtils.TruncateAt.END
            view.gravity = Gravity.START
            labels.addView(view, WRAP_CONTENT, WRAP_CONTENT)
        }
        label(title, message, style.textColor, style.textSize)
        if (detail != null) {
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            val secondary = palette.detail ?: ((style.textColor and 0xFFFFFF) or 0xCA000000.toInt())
            label(detail, checkNotNull(description), secondary, (style.textSize - 1).coerceAtLeast(1f))
            detail.setPadding(0, context.dp(4), 0, 0)
        }
        content.addView(labels, WRAP_CONTENT, WRAP_CONTENT)
        loading?.percent?.let(::progress)
    }

    fun progress(percent: Int) {
        checkNotNull(indicator).visibility = View.GONE
        val label = checkNotNull(percentLabel)
        label.visibility = View.VISIBLE
        label.text = checkNotNull(percentFormat).format(percent / 100.0)
        content.contentDescription = listOf(title.text, label.text).joinToString(". ")
    }

    fun recommendedMillis(base: Long): Long {
        if (Build.VERSION.SDK_INT < 29 || base >= Int.MAX_VALUE) return base
        val manager = content.context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val flags = AccessibilityManager.FLAG_CONTENT_TEXT or
            (if (icon == null) 0 else AccessibilityManager.FLAG_CONTENT_ICONS)
        return maxOf(base, manager.getRecommendedTimeoutMillis(base.toInt(), flags).toLong())
    }
}
