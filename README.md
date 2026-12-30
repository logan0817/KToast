# KToast

[![Maven Central](https://img.shields.io/maven-central/v/io.github.logan0817/ktoast.svg)](https://central.sonatype.com/artifact/io.github.logan0817/ktoast)
[![Android](https://img.shields.io/badge/Android-5.0%2B-green.svg)](https://developer.android.com/about/versions/android-5.0)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

[English](README_EN.md) · [快速开始](#快速开始) · [从 1.x 迁移](docs/MIGRATION_2.md#旧调用对照) · [下载 Demo](https://github.com/logan0817/KToast/releases/tag/2.0.0) · [示例工程](app/src/main/java/com/logan/ktoastapp) · [发布记录](docs/releases/2.0.0.md)

KToast 是一个面向 Kotlin 和 Java 的 Android 提示库。可以在整个应用中显示简短消息，也可以把提示绑定到页面，在页面停止时自动清理。页面提示支持进度更新、自定义 View 和 Compose 内容。

**2.0.0 已发布到 Maven Central**，支持 Android 5.0（API 21）及以上。默认通过 AndroidX Startup 初始化，无需悬浮窗权限。核心库无需 Compose、Material 或协程。

> **从 1.x 升级**时，请统一 KToast 模块版本，按[迁移指南](docs/MIGRATION_2.md)更新调用并重新编译依赖旧接口的代码和第三方 AAR。2.0 与 1.x 的源码和二进制接口不兼容。旧项目可查阅 [1.3.0 文档](https://github.com/logan0817/KToast/blob/217f27db33ee00f9412228ac0d72f5edd6cacaa4/README.md)。

## 快速开始

### 安装

**1. 确认依赖仓库包含 Maven Central。** 在项目的 `settings.gradle.kts`（Groovy 项目为 `settings.gradle`）中检查以下配置。已有的仓库无需重复添加。

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

**2. 在应用模块（通常是 `app`）的 `build.gradle.kts` 中添加核心库。**

```kotlin
dependencies {
    implementation("io.github.logan0817:ktoast:2.0.0")
}
```

如果文件名是 `build.gradle`，使用以下 Groovy 写法。

```groovy
dependencies {
    implementation 'io.github.logan0817:ktoast:2.0.0'
}
```

**3. 同步 Gradle 项目。** 如果需要 Fragment 或 Compose，下面的扩展会传递引入核心库，只需声明所需的最高层模块。

### 快速使用

在点击回调中调用全局入口。没有可用的前台窗口时，全局提示会尝试使用系统文本 Toast。

```kotlin
import com.logan.ktoast.KToast
import com.logan.ktoast.toast

fun onSavedGlobally() { KToast.success("保存成功") }
fun onSynced() { "同步完成".toast() }
```

```java
import com.logan.ktoast.KToast;

// 在点击回调中调用
KToast.success("保存成功");
```

## 选择提示入口

`show`、`success`、`error`、`warning` 和 `info` 都返回 `ToastHandle`。用 `cancel()` 撤回单条消息，用 `onFinished` 观察最终结果。默认仅替换同一作用域、活动期、组和键下的请求。要逐条展示，可使用 `Delivery.Queue`。

### Activity 页面

在 Activity 中声明一次页面作用域。宿主附着后，在主线程首次读取。页面停止时清理本轮提示，销毁后永久关闭。

```kotlin
import com.logan.ktoast.Delivery
import com.logan.ktoast.toastScope

// Activity 成员
private val page by toastScope()

private fun onSaved() {
    page.success("保存成功") { description = "更改已同步到本机" }
    page.info("可以离线查看") { delivery = Delivery.Queue }
}
```

Java 可在主线程用 `ToastScope.create(this)` 创建页面作用域。需要显示进度时，在操作开始、进度回调和成功回调中分别调用以下接口。

```kotlin
val upload = page.loading("正在上传")
// 进度回调
upload.progress(68)
// 成功回调
upload.success("上传完成")
```

进度达到 100 后仍需调用 `success` 或 `error`。取消提示不会取消业务任务。

### LifecycleOwner 扩展

```kotlin
implementation("io.github.logan0817:ktoast-lifecycle:2.0.0")
```

在 Fragment 的 `onViewCreated` 中绑定本次 View，重建后重新获取作用域。

```kotlin
import com.logan.ktoast.lifecycle.toastScope

// Fragment.onViewCreated
val page = requireActivity().toastScope(viewLifecycleOwner)
view.setOnClickListener { page.info("正在同步") }
```

### Compose 可选扩展

在已启用 Compose 的模块中使用以下依赖。示例中的 `BasicText` 和 `clickable` 来自 Compose Foundation。项目已使用 Foundation 时保留现有声明，使用 Compose BOM 时省略 Foundation 的版本号。

```kotlin
implementation("io.github.logan0817:ktoast-compose:2.0.0")
implementation("androidx.compose.foundation:foundation:1.7.8")
```

在 `ComponentActivity` 的组合中获取作用域，在点击事件或已提交的 Effect 中发送提示。离开组合后作用域自动关闭。

```kotlin
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.logan.ktoast.compose.rememberToastScope

@Composable
fun SyncStatus() {
    val page = rememberToastScope()
    BasicText("查看同步状态", Modifier.clickable { page.info("同步完成") })
}
```

## 升级与示例

- 从 `KToastScope.create` 迁移到 `ToastScope.create`，从 `rememberKToastScope` 迁移到 `rememberToastScope`。更多示例见[旧调用对照](docs/MIGRATION_2.md#旧调用对照)与[模板及进度](docs/MIGRATION_2.md#模板与进度)。
- [示例工程](app/src/main/java/com/logan/ktoastapp)版本为 2.0.0。在 Android Studio 中运行 `app`，可体验延时撤回、上传进度、主题和交互。也可从 [GitHub Release](https://github.com/logan0817/KToast/releases/tag/2.0.0) 下载使用开发证书签名的 2.0.0 Demo APK 和 SHA-256 校验文件。
- [文档导航](docs/README.md) · [变更记录](CHANGELOG.md) · [兼容性与验证范围](docs/releases/2.0.0.md)

## 许可证

KToast 使用 [MIT License](LICENSE)，版权所有 © 2026 Logan Gan。
