# Module KToast Compose

在 ComponentActivity 的组合中调用 rememberToastScope，提交组合后在点击事件或 Effect 中发送提示。重组复用作用域，离开组合、Owner 销毁或更换绑定关闭旧作用域。旧引用提交返回 SCOPE_CLOSED。

showContent 接收非空白描述和自定义内容，交互控件需要设置 interactive。内容挂载时创建，继承真实 Owner 和父级 CompositionLocal，移除时释放。业务组合与点击异常按 Compose 机制处理。Preview 中直接渲染 ToastContent 或自定义内容，禁止发送弹窗。
