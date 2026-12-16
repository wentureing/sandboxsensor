package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.util.ArrayList;
import java.util.List;

/** OAID 厂商服务 bind 组（msa / huawei / heytap / oplus-ext / samsung / zui / asus）。 */
public final class OaidBindStep implements WvStep {

    private static final long BIND_WAIT_MS = 1500;

    private static final class Pending {
        final String tag;
        final ServiceConnection conn;

        Pending(String tag, ServiceConnection conn) {
            this.tag = tag;
            this.conn = conn;
        }
    }

    private final Activity act;
    private final WvRunner.Sink sink;
    private final List<Pending> live = new ArrayList<>();

    public OaidBindStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        try {
            msa();
            huawei();
            heytap();
            oplusExt();
            samsung();
            zui();
            asus();
        } catch (Throwable t) {
            sink.onLine("OAID bind group EX=" + OaidUtil.ex(t));
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            for (Pending p : live) {
                try {
                    act.unbindService(p.conn);
                } catch (Throwable ignore) {
                }
                sink.onLine("OAID " + p.tag + " unbind=done");
            }
            live.clear();
            next.run();
        }, BIND_WAIT_MS);
    }

    private void msa() {
        if (!hasPkg("com.mdid.msa")) {
            sink.onLine("OAID msa skip=pkg-missing");
            return;
        }
        try {
            Intent start = new Intent("com.bun.msa.action.start.service");
            start.setClassName("com.mdid.msa", "com.mdid.msa.service.MsaKlService");
            start.putExtra("com.bun.msa.param.pkgname", act.getPackageName());
            ComponentName cn = act.startForegroundService(start);
            sink.onLine("OAID msa startKl=" + (cn == null ? "null" : cn.getPackageName() + "/" + cn.getClassName()));
        } catch (Throwable t) {
            sink.onLine("OAID msa startKl EX=" + OaidUtil.ex(t));
        }
        Intent i = new Intent("com.bun.msa.action.bindto.service");
        i.setClassName("com.mdid.msa", "com.mdid.msa.service.MsaIdService");
        i.putExtra("com.bun.msa.param.pkgname", act.getPackageName());
        bindProbe("msa", i);
    }

    private void huawei() {
        for (String pkg : new String[]{"com.huawei.hwid", "com.huawei.hwid.tv", "com.huawei.hms"}) {
            if (!hasPkg(pkg)) {
                sink.onLine("OAID huawei[" + pkg + "] skip=pkg-missing");
                continue;
            }
            Intent i = new Intent("com.uodis.opendevice.OPENIDS_SERVICE");
            i.setPackage(pkg);
            bindProbe("huawei[" + pkg + "]", i);
        }
    }

    private void heytap() {
        Intent i = new Intent("action.com.heytap.openid.OPEN_ID_SERVICE");
        i.setComponent(new ComponentName("com.heytap.openid", "com.heytap.openid.IdentifyService"));
        bindProbe("heytap", i);
    }

    private void oplusExt() {
        Intent i = new Intent("action.com.oplus.stdid.ID_SERVICE");
        i.setComponent(new ComponentName("com.coloros.mcs", "com.oplus.stdid.IdentifyService"));
        bindProbe("oplus-ext", i);
    }

    private void samsung() {
        Intent i = new Intent();
        i.setClassName("com.samsung.android.deviceidservice",
                "com.samsung.android.deviceidservice.DeviceIdService");
        bindProbe("samsung", i);
    }

    private void zui() {
        Intent i = new Intent();
        i.setClassName("com.zui.deviceidservice", "com.zui.deviceidservice.DeviceidService");
        bindProbe("zui", i);
    }

    private void asus() {
        Intent i = new Intent("com.asus.msa.action.ACCESS_DID");
        i.setComponent(new ComponentName("com.asus.msa.SupplementaryDID",
                "com.asus.msa.SupplementaryDID.SupplementaryDIDService"));
        bindProbe("asus", i);
    }

    private void bindProbe(String tag, Intent intent) {
        try {
            sink.onLine("OAID " + tag + " resolveService="
                    + OaidUtil.svc(act.getPackageManager().resolveService(intent, 0)));
        } catch (Throwable t) {
            sink.onLine("OAID " + tag + " resolveService EX=" + OaidUtil.ex(t));
        }
        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName n, IBinder b) {
                sink.onLine("OAID " + tag + " connected="
                        + (n == null ? "null" : n.getPackageName() + "/" + n.getClassName())
                        + " binder=" + (b == null ? "null" : "nonnull"));
            }

            @Override
            public void onServiceDisconnected(ComponentName n) {
                sink.onLine("OAID " + tag + " disconnected=" + (n == null ? "null" : n.getClassName()));
            }
        };
        boolean bound;
        try {
            bound = act.bindService(intent, conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            sink.onLine("OAID " + tag + " bind EX=" + OaidUtil.ex(t));
            return;
        }
        sink.onLine("OAID " + tag + " bind=" + bound);
        if (bound) {
            live.add(new Pending(tag, conn));
        }
    }

    private boolean hasPkg(String pkg) {
        try {
            return act.getPackageManager().getPackageInfo(pkg, 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }
}
