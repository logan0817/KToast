package com.logan.ktoastapp;

import com.logan.ktoast.ToastSender;
import com.logan.ktoast.ToastSpec;

final class JavaDemo {
    static void show(ToastSender sender) {
        sender.submit(new ToastSpec.Builder(R.string.demo_toast_java).durationMillis(2500).build());
    }
}
