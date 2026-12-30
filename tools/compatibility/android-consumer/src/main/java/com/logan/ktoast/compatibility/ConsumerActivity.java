package com.logan.ktoast.compatibility;

import android.app.Activity;
import android.os.Bundle;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import android.util.Log;
import android.widget.TextView;
import com.logan.ktoast.*;

/** 无 AppCompat、Compose 或测试框架依赖的低门槛消费者，也用于 R8 设备冒烟。 */
public final class ConsumerActivity extends Activity {
    private TextView status;
    private ToastScope scope;
    private boolean verified;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        status = new TextView(this);
        setContentView(status);
    }

    private <T> T onMain(Callable<T> task) throws Exception {
        FutureTask<T> future = new FutureTask<>(task);
        runOnUiThread(future);
        return future.get(10, TimeUnit.SECONDS);
    }

    @Override public void onResume() {
        super.onResume();
        if (verified) return;
        verified = true;
        status.post(() -> new Thread(() -> {
            try {
                ToastSender sender = KToast::submit;
                ToastHandle global = sender.submit(new ToastSpec.Builder("global").animated(false).build());
                KotlinAssertionsKt.verifyWindow(global);
                scope = onMain(() -> ToastScope.create(this));
                StyleOptions style = new StyleOptions();
                style.setStyleRes(R.style.KToastConsumerBrand);
                ToastSpec brand = new ToastSpec.Builder("brand").style(style.build()).type(ToastType.INFO).build();
                int padding = onMain(() -> ToastViews.create(this, brand).getPaddingLeft());
                if (padding != Math.round(19 * getResources().getDisplayMetrics().density))
                    throw new AssertionError("XML padding");
                ToastHandle styled = scope.submit(brand);
                KotlinAssertionsKt.verifyWindow(styled);
                ToastHandle view = scope.showView("Java view", context -> {
                    TextView label = new TextView(context);
                    label.setText("Java");
                    return label;
                });
                KotlinAssertionsKt.verifyWindow(view);
                KotlinAssertionsKt.verifyKotlinConsumer(scope);
                scope.close();
                if (!scope.isClosed() || KotlinAssertionsKt.finish(scope.info("late")) != ToastEndReason.SCOPE_CLOSED)
                    throw new AssertionError("closed");
                runOnUiThread(() -> {
                    status.setText("PASS: Java/Kotlin, Startup, XML, View, queue, Loading, close");
                    Log.i("KToastConsumer", status.getText().toString());
                });
            } catch (Throwable error) {
                runOnUiThread(() -> status.setText("FAIL: " + error.getClass().getName()));
                Log.e("KToastConsumer", "Consumer verification failed", error);
                throw new AssertionError("Consumer verification failed", error);
            }
        }, "consumer-check").start());
    }

    @Override public void onDestroy() {
        if (scope != null) scope.close();
        super.onDestroy();
    }
}
