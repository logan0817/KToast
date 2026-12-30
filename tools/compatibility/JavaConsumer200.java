package compatibility;

import com.logan.ktoast.*;
import com.logan.ktoast.lifecycle.ToastScopes;
import android.app.Activity;
import androidx.lifecycle.LifecycleOwner;

public final class JavaConsumer200 {
    interface Factory { ToastScope bind(Activity host, LifecycleOwner owner); }

    public static void main(String[] args) {
        Factory bind = ToastScopes::create;
        ToastSender sender = KToast::submit;
        ToastSpec spec = new ToastSpec.Builder(123).durationMillis(4000).description("details")
                .delivery(Delivery.dedupeMillis(500)).type(ToastType.WARNING).build();
        if (spec.getDurationMillis() != 4000 || spec.getType() != ToastType.WARNING ||
                !(spec.getDelivery() instanceof Delivery.Dedupe) || sender == null || bind == null)
            throw new AssertionError("Java API");
        System.out.println("Java PASS");
    }
}
