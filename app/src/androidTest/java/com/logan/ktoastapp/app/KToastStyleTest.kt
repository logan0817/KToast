package com.logan.ktoastapp.app

import android.view.ContextThemeWrapper
import android.content.res.Configuration
import android.util.TypedValue
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.internal.ResolvedStyle
import com.logan.ktoastapp.R
import org.junit.Assert.*
import org.junit.Test

class KToastStyleTest {
    private val host = ContextThemeWrapper(InstrumentationRegistry.getInstrumentation().targetContext,
        R.style.KToastOverrideTestHost)

    @Test fun brandUsesHostNightModeThemeReferencesAndNonlinearFontScaling() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(target.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                fontScale = 2f
            }
            val context = ContextThemeWrapper(target.createConfigurationContext(config), R.style.KToastTestHostTheme)
            val resolved = ResolvedStyle()
            resolved.applyXml(context, R.style.KToastTestBrand)
            assertEquals(if (night == Configuration.UI_MODE_NIGHT_YES) 0xFFDDEEFF.toInt() else 0xFF203040.toInt(), resolved.backgroundColor)
            assertEquals(17f, resolved.textSize, 0.01f)
            assertEquals(13f, resolved.backgroundRadius, 0.01f)
            assertEquals(19, resolved.paddingHorizontal)
            assertEquals(7, resolved.paddingVertical)
            assertEquals(2, resolved.borderWidth)
            assertEquals(33, resolved.minWidth)
            assertEquals(22, resolved.minHeight)
            assertNotNull(resolved.icon)
            resolved.applyXml(context, R.style.KToastTestThemeBrand)
            assertEquals(0xFFFDF4DF.toInt(), resolved.textColor)
            assertNull(resolved.icon)
            resolved.applyXml(context, R.style.KToastTestPixels)
            assertEquals(42f, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, resolved.textSize,
                context.resources.displayMetrics), 0.1f)
        }
    }

    @Test fun emptyAndPartialBrandDoNotCopyHostDefaults() {
        val style = ResolvedStyle(icon = 123)
        style.applyXml(host, R.style.KToastOverrideTestEmpty)
        assertEquals(0xFFFFFFFF.toInt(), style.textColor)
        assertEquals(123, style.icon)
        style.applyXml(host, R.style.KToastOverrideTestPartial)
        assertEquals(11f, style.backgroundRadius, 0.1f)
        assertEquals(0.8f, style.maxWidthRatio, 0.001f)
        assertEquals(4, style.maxLines)
        assertEquals(0, style.minWidth)
        assertEquals(0, style.minHeight)
        assertNull(style.borderColor)
        assertEquals(8, style.iconPadding)
        assertEquals(123, style.icon)
    }

    @Test fun parentChildAndThemeReferencesRespectDeclaredAttributes() {
        val style = ResolvedStyle()
        style.applyXml(host, R.style.KToastOverrideTestParent_Child)
        assertEquals(0, style.backgroundColor)
        assertEquals(15, style.paddingHorizontal)
        assertEquals(74, style.paddingVertical)
        assertEquals(androidx.core.content.ContextCompat.getColor(host, R.color.ktoast_override_test_host_text), style.textColor)
        assertNotNull(style.icon)
        style.applyXml(host, R.style.KToastOverrideTestHidden)
        assertNull(style.icon)
        style.applyXml(host, R.style.KToastOverrideTestShown)
        assertNull(style.icon)
    }
}
