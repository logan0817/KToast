package com.logan.ktoast.composeconsumer

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import com.logan.ktoast.*
import com.logan.ktoast.compose.ToastContent
import com.logan.ktoast.compose.rememberToastScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** 独立从候选仓库解析，在 R8 后验证子窗口内容创建及页面移除清理。 */
class ConsumerActivity : ComponentActivity() {
    private var created = false
    private var disposed = false
    private var handle: ToastHandle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var visible by remember { mutableStateOf(true) }
            if (visible) {
                val scope = rememberToastScope()
                LaunchedEffect(scope) {
                    withTimeout(10_000L) {
                        while (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) delay(16L)
                    }
                    scope.show("plain consumer").cancel()
                    handle = scope.showContent("compose consumer", options = {
                        animated = false
                    }) {
                        DisposableEffect(Unit) {
                            created = true
                            onDispose { disposed = true }
                        }
                        ToastContent(toastSpec("compose consumer") { type = ToastType.SUCCESS })
                    }
                    withTimeout(10_000L) { while (!created) delay(16L) }
                    visible = false
                }
            }
            LaunchedEffect(visible) {
                if (!visible) {
                    withTimeout(10_000L) { while (!disposed || handle?.isFinished != true) delay(16L) }
                    check(handle?.result?.reason == ToastEndReason.SCOPE_CLOSED) { "Page removal did not cancel the request" }
                    Log.i("KToastComposeConsumer", "PASS: created=$created disposed=$disposed reason=${handle?.result?.reason}")
                }
            }
        }
    }
}
