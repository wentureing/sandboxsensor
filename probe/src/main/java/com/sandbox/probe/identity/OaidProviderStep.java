package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** OAID provider/反射组（meizu / nubia / xiaomi / gms）。 */
public final class OaidProviderStep implements WvStep {

    private final Activity act;
    private final WvRunner.Sink sink;

    public OaidProviderStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        meizu();
        nubia();
        xiaomi();
        gms();
        next.run();
    }

    private void meizu() {
        try {
            ProviderInfo pi = act.getPackageManager().resolveContentProvider("com.meizu.flyme.openidsdk", 0);
            sink.onLine("OAID meizu resolveProvider=" + (pi == null ? "null" : pi.packageName + "/" + pi.name));
        } catch (Throwable t) {
            sink.onLine("OAID meizu resolveProvider EX=" + OaidUtil.ex(t));
        }
        OaidUtil.queryValue(act, sink, "meizu-oaid", "content://com.meizu.flyme.openidsdk/", new String[]{"oaid"});
    }

    private void nubia() {
        ContentProviderClient client = null;
        try {
            client = act.getContentResolver()
                    .acquireContentProviderClient(Uri.parse("content://cn.nubia.identity/identity"));
            if (client == null) {
                sink.onLine("OAID nubia provider=null");
                return;
            }
            Bundle b = client.call("getOAID", null, null);
            if (b == null) {
                sink.onLine("OAID nubia bundle=null");
                return;
            }
            sink.onLine("OAID nubia code=" + b.getInt("code", -1)
                    + " id=" + OaidUtil.mask(b.getString("id"))
                    + " msg=" + b.getString("message"));
        } catch (Throwable t) {
            sink.onLine("OAID nubia EX=" + OaidUtil.ex(t));
        } finally {
            if (client != null) {
                try {
                    client.close();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private void xiaomi() {
        try {
            Class<?> c = Class.forName("com.android.id.impl.IdProviderImpl");
            Object impl = c.getDeclaredConstructor().newInstance();
            Method m = c.getMethod("getOAID", Context.class);
            Object v = m.invoke(impl, act.getApplicationContext());
            sink.onLine("OAID xiaomi getOAID=" + OaidUtil.mask(v == null ? null : String.valueOf(v)));
        } catch (Throwable t) {
            if (t instanceof InvocationTargetException && t.getCause() != null) {
                t = t.getCause();
            }
            sink.onLine("OAID xiaomi EX=" + OaidUtil.ex(t));
        }
    }

    private void gms() {
        boolean has;
        try {
            has = act.getPackageManager().getPackageInfo("com.google.android.gms", 0) != null;
        } catch (Throwable t) {
            has = false;
        }
        sink.onLine("OAID gms pkg=" + (has ? "yes" : "no"));
    }
}
