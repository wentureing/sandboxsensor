package com.sandbox.probe.identity;

import android.app.Activity;

import com.sandbox.probe.wv.WvRunner;

/**
 * ID 栈（设备身份 / 包可见性 / OAID）：2026-12-15 改为栈式执行。
 * 步骤按职责拆到同包各文件；本文件只建栈（不设 sink，避免多出 BEGIN/END 行改变行文）。
 */
public final class IdentityStack {

    private IdentityStack() {
    }

    public static WvRunner build(Activity act, WvRunner.Sink sink) {
        WvRunner r = new WvRunner("ID");
        r.add("IDkey", new IdentityKeyStep(act, sink));
        r.add("PKGkey", new PackageKeyStep(act, sink));
        r.add("PKGINFO", new SelfPkgInfoStep(act, sink));
        r.add("ENV", new EnvDetectStep(act, sink));
        r.add("ATTEST", new AttestStep(act, sink));
        r.add("RT", new RuntimeIdentityStep(act, sink));
        r.add("SDK", new SdkProbeStep(act, sink));
        r.add("OAID", OaidStack.step(act, sink));
        return r;
    }
}
