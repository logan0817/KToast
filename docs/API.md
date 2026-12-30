# Module KToast

KToast 2.0 支持 Android 5.0 及以上。默认由 AndroidX Startup 初始化。禁用时请在 Application.onCreate 调用 KToast.init。全局消息由 KToast 发送，无前台宿主时尝试系统文本 Toast。

在主线程用 ToastScope.create 绑定 Activity。普通消息使用 show、success、error、warning 或 info。ToastSpec 可复用，Kotlin 使用 Duration，Java 使用毫秒。页面还提供 loading 和 showView。提交和取消可跨线程调用，配置在调用线程执行，内容与完成监听在主线程执行。

每次提交返回 ToastHandle。状态以 FINISHED 结束，ToastResult 分别记录终止原因与展示方式。页面停止会清理本轮请求，销毁后永久关闭。请勿把展示成功当作用户已阅读或业务操作已完成。
