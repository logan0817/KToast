package com.logan.ktoastapp.app

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.KToast
import com.logan.ktoast.internal.AndroidToastRuntime
import org.junit.rules.ExternalResource

/** 检查 Startup 创建的真实实例。仅在用例内替换端口，结束后恢复应用的主题和注册。 */
class RuntimeFixture : ExternalResource() {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application
    private lateinit var theme: com.logan.ktoast.ToastTheme

    override fun before() = instrumentation.runOnMainSync {
        val original = AndroidToastRuntime.current()
        check(original.isIdle && original.scopeCount == 0)
        theme = original.theme
        original.close()
    }

    override fun after() = instrumentation.runOnMainSync {
        KToast.init(app)
        KToast.setTheme(theme)
    }
}
