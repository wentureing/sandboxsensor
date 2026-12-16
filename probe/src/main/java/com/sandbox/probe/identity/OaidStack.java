package com.sandbox.probe.identity;

import android.app.Activity;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

/** OAID 子栈：OAID begin → env / vivo / bind / provider → OAID end。 */
public final class OaidStack {

    private OaidStack() {
    }

    public static WvStep step(Activity act, WvRunner.Sink sink) {
        return (wv, next) -> {
            sink.onLine("OAID begin");
            WvRunner r = new WvRunner("OAID");
            r.add("env", new OaidEnvStep(act, sink));
            r.add("vivo", new OaidVivoStep(act, sink));
            r.add("bind", new OaidBindStep(act, sink));
            r.add("provider", new OaidProviderStep(act, sink));
            r.onDone(() -> {
                sink.onLine("OAID end");
                next.run();
            });
            r.start(wv);
        };
    }
}
