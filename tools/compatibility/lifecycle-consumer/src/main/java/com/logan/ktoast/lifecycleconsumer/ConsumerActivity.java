package com.logan.ktoast.lifecycleconsumer;

import android.app.Activity;
import android.os.Bundle;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import android.util.Log;
import android.widget.TextView;
import com.logan.ktoast.*;
import com.logan.ktoast.lifecycle.ToastScopes;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import java.util.ArrayList;

/** 独立验证生命周期扩展的 Java/Kotlin 调用与 R8 后的停止、恢复和延时取消行为。 */
public final class ConsumerActivity extends Activity {
    private TextView status;
    private ToastScope scope;
    private final Owner owner = new Owner();

    private static final class Owner extends Lifecycle implements LifecycleOwner {
        private State state = State.CREATED;
        private final ArrayList<DefaultLifecycleObserver> observers = new ArrayList<>();
        public Lifecycle getLifecycle() { return this; }
        public State getCurrentState() { return state; }
        public void addObserver(LifecycleObserver observer) { observers.add((DefaultLifecycleObserver) observer); }
        public void removeObserver(LifecycleObserver observer) { observers.remove(observer); }
        void start() { state = State.STARTED; for (DefaultLifecycleObserver observer : new ArrayList<>(observers)) observer.onStart(this); }
        void stop() { state = State.CREATED; for (DefaultLifecycleObserver observer : new ArrayList<>(observers)) observer.onStop(this); }
    }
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
                scope = onMain(() -> ToastScopes.create(this, owner));
                if (KotlinAssertionsKt.finish(scope.show("stopped")) != ToastEndReason.OWNER_STOPPED)
                    throw new AssertionError("inactive");
                onMain(() -> { owner.start(); return null; });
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
                ToastHandle delayed = scope.submit(new ToastSpec.Builder("old").delayMillis(60000).build());
                onMain(() -> { owner.stop(); return null; });
                if (KotlinAssertionsKt.finish(delayed) != ToastEndReason.OWNER_STOPPED) throw new AssertionError("stop");
                onMain(() -> { owner.start(); return null; });
                KotlinAssertionsKt.verifyWindow(scope.success("fresh"));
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
