package com.logan.ktoastapp

import android.app.Application
import com.logan.ktoast.KToast
import com.logan.ktoast.toastTheme

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        KToast.setTheme(toastTheme { defaults { cornerRadiusDp = 18f } })
    }
}
