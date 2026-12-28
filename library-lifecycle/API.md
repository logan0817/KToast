# Module KToast Lifecycle

在主线程调用 Activity.toastScope(owner)，Java 使用 ToastScopes.create(activity, owner)。Fragment 在 onViewCreated 传入 viewLifecycleOwner，异步回调使用开始操作时的作用域。Activity 和 Owner 同时启动才接收请求，停止结束本轮请求，销毁或 close 永久关闭。该模块不引入 Fragment 或 Compose。
