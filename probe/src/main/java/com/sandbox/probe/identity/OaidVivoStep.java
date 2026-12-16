package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

/** vivo OAID 步骤：正确入口是 ContentResolver.query（不是 bindService）。 */
public final class OaidVivoStep implements WvStep {

    private final Activity act;
    private final WvRunner.Sink sink;

    public OaidVivoStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        try {
            ProviderInfo pi = act.getPackageManager().resolveContentProvider("com.vivo.vms.IdProvider", 0);
            sink.onLine("OAID vivo resolveProvider=" + (pi == null ? "null" : pi.packageName + "/" + pi.name));
        } catch (Throwable t) {
            sink.onLine("OAID vivo resolveProvider EX=" + OaidUtil.ex(t));
        }
        OaidUtil.queryValue(act, sink, "vivo-OAID",
                "content://com.vivo.vms.IdProvider/IdentifierId/OAID", null);
        OaidUtil.queryValue(act, sink, "vivo-VAID",
                "content://com.vivo.vms.IdProvider/IdentifierId/VAID", null);
        OaidUtil.queryValue(act, sink, "vivo-AAID",
                "content://com.vivo.vms.IdProvider/IdentifierId/AAID", null);
        OaidUtil.queryValue(act, sink, "vivo-UDID",
                "content://com.vivo.vms.IdProvider/IdentifierId/UDID", null);
        try {
            Intent i = new Intent("com.vivo.intent.action.VMS_ID_SERVICE");
            i.setPackage("com.vivo.vms");
            sink.onLine("OAID vivo-vms-id resolveService="
                    + OaidUtil.svc(act.getPackageManager().resolveService(i, 0)));
        } catch (Throwable t) {
            sink.onLine("OAID vivo-vms-id resolveService EX=" + OaidUtil.ex(t));
        }
        // 旧探针口径（只作对照，不再 bind：裸 Intent 无 action/component，必被系统拒）
        try {
            Intent legacy = new Intent();
            legacy.setPackage("com.vivo.vms");
            sink.onLine("OAID vivo-legacy resolveService="
                    + OaidUtil.svc(act.getPackageManager().resolveService(legacy, 0)));
        } catch (Throwable t) {
            sink.onLine("OAID vivo-legacy resolveService EX=" + OaidUtil.ex(t));
        }
        next.run();
    }
}
