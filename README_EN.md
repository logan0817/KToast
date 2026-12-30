# KToast

[![Maven Central](https://img.shields.io/maven-central/v/io.github.logan0817/ktoast.svg)](https://central.sonatype.com/artifact/io.github.logan0817/ktoast)
[![Android](https://img.shields.io/badge/Android-5.0%2B-green.svg)](https://developer.android.com/about/versions/android-5.0)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

[简体中文](README.md) · [Quick start](#quick-start) · [Upgrade from 1.x](#upgrade-from-1x) · [Download demo](https://github.com/logan0817/KToast/releases/tag/2.0.0) · [Sample app](app/src/main/java/com/logan/ktoastapp) · [Release verification (Chinese)](docs/releases/2.0.0.md)

KToast is an Android toast library for Kotlin and Java. Show a short message across the app or bind it to a screen so it clears when the screen stops. Page scopes also support progress updates, custom Views and Compose content.

**2.0.0 is available on Maven Central** for Android 5.0 (API 21) and later. AndroidX Startup initializes KToast automatically. No overlay permission is required. The core library has no dependency on Compose, Material or coroutines.

> **Upgrading from 1.x?** Version 2.0 breaks source and binary compatibility. Align all KToast versions, update your calls and recompile every dependent module and third-party AAR. For older apps, see the [1.3.0 guide](https://github.com/logan0817/KToast/blob/217f27db33ee00f9412228ac0d72f5edd6cacaa4/README_EN.md).

## Quick start

### Installation

**1. Check that Maven Central is in your dependency repositories.** In your project's `settings.gradle.kts` (`settings.gradle` for Groovy), look for this configuration. Do not add it again if it already exists.

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

**2. Add the core library to your app module's `build.gradle.kts` (usually in `app`).**

```kotlin
dependencies {
    implementation("io.github.logan0817:ktoast:2.0.0")
}
```

If your file is named `build.gradle`, use the following Groovy syntax.

```groovy
dependencies {
    implementation 'io.github.logan0817:ktoast:2.0.0'
}
```

**3. Sync the Gradle project.** If you use Fragment or Compose, choose the extension below instead of the core dependency. Each extension brings in the modules it needs.

### Show a message

Use the global entry point in a click handler. If no foreground window is available, KToast attempts to show a system text toast.

```kotlin
import com.logan.ktoast.KToast
import com.logan.ktoast.toast

fun onSavedGlobally() { KToast.success("Saved") }
fun onSynced() { "Sync complete".toast() }
```

```java
import com.logan.ktoast.KToast;

// Inside a click handler
KToast.success("Saved");
```

## Choose an entry point

`show`, `success`, `error`, `warning` and `info` return a `ToastHandle`. Use `cancel()` to withdraw a message and `onFinished` to observe its result. By default, replacement is limited to the same scope, active period, group and key. Use `Delivery.Queue` for sequential messages.

### Activity page

Declare a scope once in the Activity. First access it on the main thread after the host is attached. Stopping the Activity clears the current requests. Destroying it closes the scope permanently.

```kotlin
import com.logan.ktoast.Delivery
import com.logan.ktoast.toastScope

// Activity members
private val page by toastScope()

private fun onSaved() {
    page.success("Saved") { description = "Changes synced to this device" }
    page.info("Available offline") { delivery = Delivery.Queue }
}
```

In Java, create a scope with `ToastScope.create(this)` on the main thread. For progress feedback, use the following calls when work starts, when progress changes and when it succeeds.

```kotlin
val upload = page.loading("Uploading")
// Progress callback
upload.progress(68)
// Success callback
upload.success("Upload complete")
```

Call `success` or `error` even when progress reaches 100. Canceling the message leaves the underlying task running.

### LifecycleOwner scopes

```kotlin
implementation("io.github.logan0817:ktoast-lifecycle:2.0.0")
```

In a Fragment, bind to the current view in `onViewCreated`. Get a new scope whenever the view is recreated.

```kotlin
import com.logan.ktoast.lifecycle.toastScope

// Fragment.onViewCreated
val page = requireActivity().toastScope(viewLifecycleOwner)
view.setOnClickListener { page.info("Syncing") }
```

### Optional Compose module

Enable Compose in your module. The example uses `BasicText` and `clickable` from Compose Foundation. Keep your existing Foundation dependency if present. Omit the Foundation version if you use the Compose BOM.

```kotlin
implementation("io.github.logan0817:ktoast-compose:2.0.0")
implementation("androidx.compose.foundation:foundation:1.7.8")
```

Obtain a scope in a composition hosted by a `ComponentActivity`. Send messages in event handlers or committed effects. Leaving the composition closes the scope.

```kotlin
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.logan.ktoast.compose.rememberToastScope

@Composable
fun SyncStatus() {
    val page = rememberToastScope()
    BasicText("Check sync status", Modifier.clickable { page.info("Sync complete") })
}
```

## Upgrade from 1.x

- Replace `KToastScope.create` with `ToastScope.create` and `rememberKToastScope` with `rememberToastScope`. Use `page.show("Reminder") { delay = 2.seconds }` with `kotlin.time.Duration.Companion.seconds` and cancel the returned handle. Replace legacy callbacks with `onFinished` and inspect `result.reason`.
- Run the `app` module in Android Studio to try the [2.0.0 examples](app/src/main/java/com/logan/ktoastapp). The [GitHub release](https://github.com/logan0817/KToast/releases/tag/2.0.0) includes the 2.0.0 demo APK signed with a development certificate and its SHA-256 checksum.
- [Migration examples](docs/MIGRATION_2.md) · [Changelog](CHANGELOG.md) · [Tested configurations and limitations](docs/releases/2.0.0.md) (Chinese)

## License

[MIT License](LICENSE). Copyright © 2026 Logan Gan.
