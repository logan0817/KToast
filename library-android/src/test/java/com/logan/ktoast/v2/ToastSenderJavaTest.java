package com.logan.ktoast.v2;

import com.logan.ktoast.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ToastSenderJavaTest {
    @Test public void javaLoadingBuilderAndCompletionUseTheSameHandle() {
        Fixture fixture = new Fixture();
        List<ToastResult> results = new ArrayList<>();
        try (ToastScope page = fixture.pageScope()) {
            LoadingSpec spec = new LoadingSpec.Builder(123).showAfterMillis(0)
                    .timeoutMillis(5000).resultDurationMillis(1500).group("upload").build();
            LoadingHandle op = page.loading(spec).onFinished(results::add);
            op.progress(100);
            assertEquals(ToastState.SHOWING, op.getState());
            op.success("done");
            op.error(456);
            fixture.advance(1500);
            assertSame(op.getResult(), results.get(0));
            assertEquals(ToastEndReason.COMPLETED, op.getResult().getReason());
        }
        fixture.assertEmpty();
    }

    @Test public void javaStyleAndPresetCanBeReusedWithoutKotlinFunctions() {
        ToastTheme.Builder theme = new ToastTheme.Builder();
        theme.defaults().setTextSizeSp(15f);
        theme.style(ToastType.SUCCESS).setIconColor(17);
        assertNotNull(theme.build());
        StyleOptions style = new StyleOptions();
        style.hideIcon();
        ToastPreset preset = new ToastPreset.Builder().type(ToastType.SUCCESS)
                .durationMillis(1500).style(style.build()).avoidIme(true).build();
        ToastSpec request = new ToastSpec.Builder(123, preset).offsetYDp(8f)
                .durationMillis(2000).description("local").build();
        assertEquals(1500L, preset.getDurationMillis());
        assertEquals(Integer.valueOf(0), preset.getStyle().getIcon());
        assertEquals(2000L, request.getDurationMillis());
        assertTrue(request.getAvoidIme());
        assertEquals(ToastType.SUCCESS, request.getType());
    }

    @Test public void javaImplementsOnlySubmitAndUsesDefaults() {
        Fixture fixture = new Fixture();
        List<ToastSpec> requests = new ArrayList<>();
        ToastSender sender = new ToastSender() {
            @Override public ToastHandle submit(ToastSpec spec) {
                requests.add(spec);
                return fixture.javaSubmit(spec);
            }
        };
        ToastHandle first = sender.success("saved");
        ToastHandle second = sender.error(123);
        assertEquals(ToastType.SUCCESS, requests.get(0).getType());
        assertEquals(ToastType.ERROR, requests.get(1).getType());
        assertEquals(123, ((ToastMessage.Resource) requests.get(1).getMessage()).getId());
        assertEquals(ToastEndReason.REPLACED, first.getResult().getReason());
        assertEquals(ToastState.SHOWING, second.getState());
        assertTrue(second.cancel());
        fixture.assertEmpty();
    }

    @Test public void javaMethodReferenceBuilderAndListener() {
        Fixture fixture = new Fixture();
        ToastSender sender = fixture::javaSubmit;
        ToastSpec.Builder builder = new ToastSpec.Builder("hello").durationMillis(777)
                .description(123).key("greeting").delivery(Delivery.dedupeMillis(900));
        ToastSpec spec = builder.build();
        ToastSpec other = builder.description("updated").durationMillis(100).build();
        assertEquals(777, spec.getDurationMillis());
        assertEquals(123, ((ToastMessage.Resource) spec.getDescription()).getId());
        assertEquals("updated", ((ToastMessage.Text) other.getDescription()).getValue());
        List<ToastResult> results = new ArrayList<>();
        ToastHandle handle = sender.submit(spec).onFinished(results::add);
        fixture.advance(776);
        assertFalse(handle.isFinished());
        fixture.advance(1);
        assertEquals(1, results.size());
        assertEquals(ToastEndReason.COMPLETED, results.get(0).getReason());
        assertSame(handle.getResult(), results.get(0));
        fixture.assertEmpty();
    }
}
