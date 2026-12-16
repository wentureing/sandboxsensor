package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** OAID 前置条件步骤：系统属性 / 权限授权与声明 / 应用签名 SHA1。 */
public final class OaidEnvStep implements WvStep {

    private static final String[] PERMS = {
            "android.permission.READ_PHONE_STATE",
            "android.permission.READ_PHONE_NUMBERS",
            "android.permission.READ_BASIC_PHONE_STATE",
            "android.permission.ACCESS_WIFI_STATE",
            "com.asus.msa.SupplementaryDID.ACCESS",
            "com.google.android.gms.permission.AD_ID",
            "com.oplus.ocs.permission.third"
    };

    private final Activity act;
    private final WvRunner.Sink sink;

    public OaidEnvStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        try {
            env();
            perms();
            sign();
        } catch (Throwable t) {
            sink.onLine("OAID env EX=" + OaidUtil.ex(t));
        }
        next.run();
    }

    private void env() {
        sink.onLine("OAID env sdk=" + Build.VERSION.SDK_INT + " brand=" + Build.BRAND
                + " manufacturer=" + Build.MANUFACTURER + " model=" + Build.MODEL);
        sink.onLine("OAID env prop.identifierid.supported=" + sysProp("persist.sys.identifierid.supported")
                + " prop.identifierid=" + sysProp("persist.sys.identifierid"));
    }

    private void perms() {
        for (String p : PERMS) {
            sink.onLine("OAID perm." + p + "=" + check(p));
        }
        try {
            PackageInfo pi = act.getPackageManager()
                    .getPackageInfo(act.getPackageName(), PackageManager.GET_PERMISSIONS);
            String[] req = pi.requestedPermissions;
            List<String> hit = new ArrayList<>();
            if (req != null) {
                for (String p : req) {
                    if (p != null && (p.contains("PHONE") || p.contains("msa")
                            || p.contains("AD_ID") || p.contains("WIFI"))) {
                        hit.add(p);
                    }
                }
            }
            sink.onLine("OAID decl=" + (hit.isEmpty() ? "(none)" : String.join(",", hit)));
        } catch (Throwable t) {
            sink.onLine("OAID decl EX=" + OaidUtil.ex(t));
        }
    }

    private String check(String perm) {
        try {
            return String.valueOf(act.checkSelfPermission(perm));
        } catch (Throwable t) {
            return "EX:" + OaidUtil.ex(t);
        }
    }

    private void sign() {
        try {
            PackageInfo pi = act.getPackageManager()
                    .getPackageInfo(act.getPackageName(), PackageManager.GET_SIGNATURES);
            Signature[] sigs = pi.signatures;
            if (sigs == null || sigs.length == 0) {
                sink.onLine("OAID sign.sha1=(none)");
                return;
            }
            MessageDigest md = MessageDigest.getInstance("SHA1");
            byte[] d = md.digest(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(Integer.toHexString((b & 255) | 256).substring(1, 3));
            }
            String s = sb.toString();
            sink.onLine("OAID sign.sha1=" + s.substring(0, 8) + "****" + s.substring(s.length() - 8)
                    + " len=" + s.length());
        } catch (Throwable t) {
            sink.onLine("OAID sign EX=" + OaidUtil.ex(t));
        }
    }

    private static String sysProp(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Method m = c.getMethod("get", String.class, String.class);
            Object v = m.invoke(null, key, "");
            return String.valueOf(v);
        } catch (Throwable t) {
            return "EX:" + OaidUtil.ex(t);
        }
    }
}
