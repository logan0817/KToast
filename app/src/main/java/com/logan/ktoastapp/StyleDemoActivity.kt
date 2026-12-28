package com.logan.ktoastapp

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.logan.ktoast.ToastScope
import com.logan.ktoast.ToastType
import com.logan.ktoast.toastPreset

/** 复用同一个页面作用域，展示语义、品牌资源及调用方覆盖的优先级。 */
class StyleDemoActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = DemoPage(this, R.string.demo_style_title)
        val scope = ToastScope.create(this)
        DemoPage.addHero(page.content, R.string.demo_style_hero_badge,
            R.string.demo_style_title, R.string.demo_style_description)
        val semantics = DemoPage.addSection(page.content, R.string.demo_style_semantic_badge,
            R.string.demo_style_semantic_title, R.string.demo_style_semantic_description)
        val samples = listOf(
            ToastType.NORMAL to R.string.demo_style_normal,
            ToastType.SUCCESS to R.string.demo_style_success,
            ToastType.ERROR to R.string.demo_style_error,
            ToastType.WARNING to R.string.demo_style_warning,
            ToastType.INFO to R.string.demo_style_info
        )
        samples.forEach { (kind, label) ->
            val buttonStyle = when (kind) {
                ToastType.SUCCESS -> R.style.DemoButton_Primary
                ToastType.ERROR -> R.style.DemoButton_Danger
                else -> R.style.DemoButton_Secondary
            }
            DemoPage.addButton(semantics, label, buttonStyle) {
                scope.show(label) { type = kind }
            }
        }
        val branding = DemoPage.addSection(page.content, R.string.demo_style_brand_badge,
            R.string.demo_style_brand_title, R.string.demo_style_brand_description, alternate = true)
        val brand = toastPreset { type = ToastType.SUCCESS; style { styleRes = R.style.KToastDemoBrand } }
        DemoPage.addButton(branding, R.string.demo_style_brand, R.style.DemoButton_Primary) {
            scope.show(getString(R.string.demo_style_brand), brand)
        }
        DemoPage.addButton(branding, R.string.demo_style_override) {
            scope.show(getString(R.string.demo_style_override), brand) { style { cornerRadiusDp = 28f } }
        }
    }
}
