package compatibility

import com.logan.ktoast.*
import kotlin.time.Duration.Companion.seconds

fun main() {
    val preset = toastPreset { type = ToastType.SUCCESS; duration = 4.seconds; key = "save" }
    val first = toastSpec("saved", preset) { delay = 1.seconds; style { hideIcon() } }
    check(first.durationMillis == 4000L && first.delayMillis == 1000L && first.style?.icon == 0)
    check(toastSpec(123, preset).delayMillis == 0L)
    check(loadingSpec("loading") { timeout = 9.seconds }.timeoutMillis == 9000L)
    println("Kotlin PASS")
}
