package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

/** 关键包可见性快照步骤（PKG 行；2026-12-15 从 WebViewProbeActivity 迁出 + 栈式）。 */
public final class PackageKeyStep implements WvStep {

    private final Activity act;
    private final WvRunner.Sink sink;

    public PackageKeyStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        sink.onLine("PKG begin");
        pkgCall("com.tencent.mm");
        pkgCall("android");
        pkgCall("com.google.android.webview");
        pkgCall("com.android.webview");
        pkgCall("mark.via");
        sink.onLine("PKG end");
        next.run();
    }

    private void pkgCall(String pkg) {
        try {
            PackageInfo pi = act.getPackageManager().getPackageInfo(pkg, 0);
            if (pi == null) {
                sink.onLine("PKG " + pkg + "=null");
            } else {
                sink.onLine("PKG " + pkg + "=ver:" + pi.versionName
                        + " target:" + (pi.applicationInfo == null ? "?" : pi.applicationInfo.targetSdkVersion));
            }
        } catch (Throwable t) {
            sink.onLine("PKG " + pkg + " EX=" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }
}
