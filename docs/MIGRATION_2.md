# KToast 2.0 接入与迁移

当前源码的目标版本为 `2.0.0`，尚未发布。以下示例使用本地候选 `2.0.0-SNAPSHOT`。项目中用到的 KToast 模块需要统一版本并重新编译调用方。1.x 用户可继续参考 [1.x 用法](USAGE.md)。2.0 变更了 JVM 签名、默认投递规则和回调，依赖旧版的第三方 AAR 也要重新编译。

## 运行示例

用 Android Studio 打开本仓库，运行 app，首页可体验上传进度、延时撤回、样式和交互。其他项目试用时，先按[贡献指南](../CONTRIBUTING.md)生成本地候选并配置仓库。

~~~kotlin
// settings.gradle.kts 的 dependencyResolutionManagement.repositories 中
maven { url = uri("/path/to/KToast/build/candidate-repository") }

// 应用模块的 dependencies 中，按需选择一项。扩展会传递引入所需的模块。
implementation("io.github.logan0817:ktoast:2.0.0-SNAPSHOT")
// implementation("io.github.logan0817:ktoast-lifecycle:2.0.0-SNAPSHOT")
// implementation("io.github.logan0817:ktoast-compose:2.0.0-SNAPSHOT")
~~~

## 从最常见的调用开始

默认由 AndroidX Startup 初始化。主动移除初始化器时，在 Application.onCreate 内的主线程调用 KToast.init(this)。普通全局提示在没有可用前台窗口时尝试系统文本 Toast。页面提示始终绑定原页面。应用切入后台后系统可能限制提示，重要消息需要应用内的持久入口。

~~~kotlin
import com.logan.ktoast.KToast
import com.logan.ktoast.toast

fun onSavedGlobally() { KToast.success("保存成功") }
fun onSynced() { "同步已完成".toast() }
~~~

页面内需要自动清理、延时或进度时，在 Activity 声明一个作用域并复用。

~~~kotlin
import com.logan.ktoast.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Activity 属性，首次读取放在主线程，宿主已附着后使用。
private val page by toastScope()

private fun onSaved() {
    page.success("保存成功") { description = "更改已同步到本机" }
}

private fun onSearchChanged() {
    page.info("正在搜索") {
        group = "search"
        key = "query"
        delivery = Delivery.Debounce(350.milliseconds)
        maxWait = 2.seconds
    }
}
~~~

Java 可以直接使用静态入口、方法引用和 Builder。

~~~java
ToastScope page = ToastScope.create(this);
ToastSpec spec = new ToastSpec.Builder("已保存")
        .type(ToastType.SUCCESS).durationMillis(2000).build();
ToastHandle handle = page.submit(spec);
handle.onFinished(result -> android.util.Log.d("Demo", result.getReason().name()));
~~~

### 怎样判断提示是否结束

提交后立即拿到句柄。窗口附着需要主线程继续处理回调，刚提交或取消上一条时，下一条仍可能处于 PENDING。不要在主线程轮询或阻塞等待。用 onFinished 接收结果，结束后再注册也会回调一次。

~~~kotlin
val reminder = page.show("网络连接缓慢") { delay = 2.seconds }
reminder.onFinished { result ->
    if (result.reason == ToastEndReason.EXPIRED) {
        android.util.Log.d("Demo", "超过等待上限，提示已过期")
    }
}
fun onNetworkCompleted() { reminder.cancel() }
~~~

cancel() 返回 true 表示框架接受取消请求。并发完成时以 result.reason 为准。result.presentation 记录本次请求达到的展示阶段，不能证明用户已阅读。业务成功与否应以业务回调为准。

## 页面和 Compose

Fragment 依赖 ktoast-lifecycle，在 onViewCreated 中捕获当前 View 的作用域。

~~~kotlin
import com.logan.ktoast.lifecycle.toastScope

// onViewCreated 内
val page = requireActivity().toastScope(viewLifecycleOwner)
view.setOnClickListener { page.info("正在同步") }
~~~

Compose 依赖 ktoast-compose。下面使用 Compose Foundation 创建按钮，保持作用域与当前组合的生命周期一致。

~~~kotlin
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.logan.ktoast.compose.rememberToastScope

@Composable
fun SyncStatus() {
    val page = rememberToastScope()
    BasicText("查看同步状态", Modifier.clickable {
        page.info("上次同步已完成")
    })
}
~~~

如果把自定义 ToastTheme 传给 rememberToastScope，请使用 remember 保持主题实例稳定。新的主题实例会切换页面绑定并取消旧请求。

## 旧调用对照

| 1.x | 2.0 | 迁移注意事项 |
| --- | --- | --- |
| KToast.show、showHandle | KToast.show、success、error、warning、info | 统一返回 ToastHandle。Kotlin 的 String.toast() 和 Int.toast() 使用全局作用域，文本不能为空白，资源 ID 不能为 0 |
| KToastScope.create | ToastScope.create 或 Activity.toastScope() 委托 | 页面停止会清理本轮，恢复后只接收新请求。close 永久关闭 |
| KToastLifecycleScope.create | Activity.toastScope(owner)，Java 用 ToastScopes.create | Kotlin 导入 com.logan.ktoast.lifecycle.toastScope，在 Fragment.onViewCreated 传入 viewLifecycleOwner。异步工作捕获本次作用域，避免回调误用新 View |
| rememberKToastScope、KToastContent | rememberToastScope、ToastContent | 从 com.logan.ktoast.compose 导入。在事件或已提交的 Effect 中调用。Preview 直接渲染内容 |
| showDelayed、cancelDelayed | show { delay = 2.seconds }、handle.cancel() | 提交后立即获得句柄。无需持有 Runnable |
| KToast.cancel、scope.cancel | KToast.cancelAll、page.cancelAll、cancelGroup | 只取消接收方所属请求。使用 group 批量取消、key 标识独立消息 |
| KToastBehavior、KToastDisplayMode | delivery = Delivery.Queue、Replace、Dedupe(window)、Debounce(window) | 默认 Replace 只在同一活动期、组和 key 内替换。去重无显式 key 时按语义、消息和描述匹配 |
| KToastCallbacks、dropReason | handle.onFinished、result.reason、result.presentation | 终态只发布一次。展示方式可为 NONE、WINDOW、SYSTEM，不能据此推断用户已阅读 |
| KToast.config、KToastStyle | KToast.setTheme、toastTheme、toastPreset、style | 主题保存视觉默认值，模板复用投递和视觉选项。颜色为 Android Int，尺寸用 dp，字号用 sp。XML 只负责视觉属性 |
| contentFactory、accessibilityContainsControls | page.showView、page.showContent 和 interactive | 传入非空白描述。需要控件时显式开启交互。默认不接受触摸 |
| debugShow、setDebugMode | 业务层判断调试开关后调用普通提示 | 业务决定构建类型和日志策略。应用没有公开全局调度器或任意插值器配置 |

## 模板与进度

~~~kotlin
val saved = toastPreset {
    type = ToastType.SUCCESS
    duration = 3.seconds
    style { cornerRadiusDp = 16f }
}
page.show("已同步", saved) { style { textSizeSp = 16f } }

val upload = page.loading("正在上传") {
    showAfter = 300.milliseconds
    timeout = 15.seconds
    resultDuration = 2.seconds
}
// 在本次操作的进度回调和完成回调中分别调用。
upload.progress(68)
upload.success("上传完成")
~~~

每个 ToastScope 最多保留一个 Loading。进度达到 100 后仍需显式调用 success 或 error。超时只结束提示。取消任务或重试由业务处理。快速完成直接显示结果。普通消息就绪后，已展示的加载提示进入 SUSPENDED，保留最新进度，超时继续计算。等待期间完成时只展示结果。

普通请求等待上限默认 10 秒，从延时及防抖结束后开始计算。展示时长与等待时长独立，系统无障碍建议可能延长前台展示。默认最多 32 个普通等待请求，超限返回 CAPACITY_EXCEEDED。完整顺序与竞态规则见[行为契约](design/2.0.0.md)，自定义内容见[View、Compose 和撤销示例](design/2.0.0-p6.md)。
