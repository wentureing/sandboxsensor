package com.sandbox.probe;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 厂商 OAID 通道探测（2026-12-15 晚更正）：按各厂商正确入口调用，输出前置条件与结果。
 *
 * 正确入口核对来源：Android_CN_OAID（impl/VivoImpl、MsaImpl、OppoImpl、HuaweiImpl、MeizuImpl、
 * NubiaImpl、SamsungImpl、LenovoImpl、AsusImpl、XiaomiImpl、OppoExtImpl）。
 * 本机（vivo V2463A）vivo 通道应为 ContentResolver.query，不是 bindService。
 */
final class OaidProbe {

    interface Sink {
        void rec(String line);
    }

    private static final String[] PERMS = {
            "android.permission.READ_PHONE_STATE",
            "android.permission.READ_PHONE_NUMBERS",
            "android.permission.READ_BASIC_PHONE_STATE",
            "android.permission.ACCESS_WIFI_STATE",
            "com.asus.msa.SupplementaryDID.ACCESS",
            "com.google.android.gms.permission.AD_ID",
            "com.oplus.ocs.permission.third"
    };

    private OaidProbe() {
    }

    static void run(Activity act, Sink sink) {
        sink.rec("OAID begin");
        env(act, sink);
        perms(act, sink);
        sign(act, sink);
        vivo(act, sink);
        msa(act, sink);
        huawei(act, sink);
        heytap(act, sink);
        oplusExt(act, sink);
        samsung(act, sink);
        zui(act, sink);
        asus(act, sink);
        meizu(act, sink);
        nubia(act, sink);
        xiaomi(act, sink);
        gms(act, sink);
        sink.rec("OAID end");
    }

    // ---------------------------------------------------------------- 前置条件

    private static void env(Activity act, Sink sink) {
        sink.rec("OAID env sdk=" + Build.VERSION.SDK_INT + " brand=" + Build.BRAND
                + " manufacturer=" + Build.MANUFACTURER + " model=" + Build.MODEL);
        sink.rec("OAID env prop.identifierid.supported=" + sysProp("persist.sys.identifierid.supported")
                + " prop.identifierid=" + sysProp("persist.sys.identifierid"));
    }

    private static void perms(Activity act, Sink sink) {
        for (String p : PERMS) {
            sink.rec("OAID perm." + p + "=" + check(act, p));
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
            sink.rec("OAID decl=" + (hit.isEmpty() ? "(none)" : String.join(",", hit)));
        } catch (Throwable t) {
            sink.rec("OAID decl EX=" + ex(t));
        }
    }

    private static String check(Activity act, String perm) {
        try {
            return String.valueOf(act.checkSelfPermission(perm));
        } catch (Throwable t) {
            return "EX:" + ex(t);
        }
    }

    private static void sign(Activity act, Sink sink) {
        try {
            PackageInfo pi = act.getPackageManager()
                    .getPackageInfo(act.getPackageName(), PackageManager.GET_SIGNATURES);
            Signature[] sigs = pi.signatures;
            if (sigs == null || sigs.length == 0) {
                sink.rec("OAID sign.sha1=(none)");
                return;
            }
            MessageDigest md = MessageDigest.getInstance("SHA1");
            byte[] d = md.digest(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(Integer.toHexString((b & 255) | 256).substring(1, 3));
            }
            String s = sb.toString();
            sink.rec("OAID sign.sha1=" + s.substring(0, 8) + "****" + s.substring(s.length() - 8)
                    + " len=" + s.length());
        } catch (Throwable t) {
            sink.rec("OAID sign EX=" + ex(t));
        }
    }

    private static String sysProp(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Method m = c.getMethod("get", String.class, String.class);
            Object v = m.invoke(null, key, "");
            return String.valueOf(v);
        } catch (Throwable t) {
            return "EX:" + ex(t);
        }
    }

    // ---------------------------------------------------------------- 厂商通道

    /** vivo：正确入口是 ContentResolver.query（IdentifierId/OAID），不是 bindService。 */
    private static void vivo(Activity act, Sink sink) {
        try {
            ProviderInfo pi = act.getPackageManager().resolveContentProvider("com.vivo.vms.IdProvider", 0);
            sink.rec("OAID vivo resolveProvider=" + (pi == null ? "null" : pi.packageName + "/" + pi.name));
        } catch (Throwable t) {
            sink.rec("OAID vivo resolveProvider EX=" + ex(t));
        }
        queryValue(act, sink, "vivo-OAID", "content://com.vivo.vms.IdProvider/IdentifierId/OAID", null);
        queryValue(act, sink, "vivo-VAID", "content://com.vivo.vms.IdProvider/IdentifierId/VAID", null);
        queryValue(act, sink, "vivo-AAID", "content://com.vivo.vms.IdProvider/IdentifierId/AAID", null);
        queryValue(act, sink, "vivo-UDID", "content://com.vivo.vms.IdProvider/IdentifierId/UDID", null);
        try {
            Intent i = new Intent("com.vivo.intent.action.VMS_ID_SERVICE");
            i.setPackage("com.vivo.vms");
            sink.rec("OAID vivo-vms-id resolveService="
                    + svc(act.getPackageManager().resolveService(i, 0)));
        } catch (Throwable t) {
            sink.rec("OAID vivo-vms-id resolveService EX=" + ex(t));
        }
        // 旧探针口径（只作对照，不再 bind：裸 Intent 无 action/component，必被系统拒）
        try {
            Intent legacy = new Intent();
            legacy.setPackage("com.vivo.vms");
            sink.rec("OAID vivo-legacy resolveService="
                    + svc(act.getPackageManager().resolveService(legacy, 0)));
        } catch (Throwable t) {
            sink.rec("OAID vivo-legacy resolveService EX=" + ex(t));
        }
    }

    /** MSA：先起 MsaKlService，再 bind MsaIdService（action com.bun.msa.action.bindto.service + pkgname）。 */
    private static void msa(Activity act, Sink sink) {
        if (!hasPkg(act, "com.mdid.msa")) {
            sink.rec("OAID msa skip=pkg-missing");
            return;
        }
        try {
            Intent start = new Intent("com.bun.msa.action.start.service");
            start.setClassName("com.mdid.msa", "com.mdid.msa.service.MsaKlService");
            start.putExtra("com.bun.msa.param.pkgname", act.getPackageName());
            ComponentName cn = act.startForegroundService(start);
            sink.rec("OAID msa startKl=" + (cn == null ? "null" : cn.getPackageName() + "/" + cn.getClassName()));
        } catch (Throwable t) {
            sink.rec("OAID msa startKl EX=" + ex(t));
        }
        Intent i = new Intent("com.bun.msa.action.bindto.service");
        i.setClassName("com.mdid.msa", "com.mdid.msa.service.MsaIdService");
        i.putExtra("com.bun.msa.param.pkgname", act.getPackageName());
        bindProbe(act, sink, "msa", i);
    }

    private static void huawei(Activity act, Sink sink) {
        for (String pkg : new String[]{"com.huawei.hwid", "com.huawei.hwid.tv", "com.huawei.hms"}) {
            if (!hasPkg(act, pkg)) {
                sink.rec("OAID huawei[" + pkg + "] skip=pkg-missing");
                continue;
            }
            Intent i = new Intent("com.uodis.opendevice.OPENIDS_SERVICE");
            i.setPackage(pkg);
            bindProbe(act, sink, "huawei[" + pkg + "]", i);
        }
    }

    private static void heytap(Activity act, Sink sink) {
        Intent i = new Intent("action.com.heytap.openid.OPEN_ID_SERVICE");
        i.setComponent(new ComponentName("com.heytap.openid", "com.heytap.openid.IdentifyService"));
        bindProbe(act, sink, "heytap", i);
    }

    private static void oplusExt(Activity act, Sink sink) {
        Intent i = new Intent("action.com.oplus.stdid.ID_SERVICE");
        i.setComponent(new ComponentName("com.coloros.mcs", "com.oplus.stdid.IdentifyService"));
        bindProbe(act, sink, "oplus-ext", i);
    }

    private static void samsung(Activity act, Sink sink) {
        Intent i = new Intent();
        i.setClassName("com.samsung.android.deviceidservice",
                "com.samsung.android.deviceidservice.DeviceIdService");
        bindProbe(act, sink, "samsung", i);
    }

    private static void zui(Activity act, Sink sink) {
        Intent i = new Intent();
        i.setClassName("com.zui.deviceidservice", "com.zui.deviceidservice.DeviceidService");
        bindProbe(act, sink, "zui", i);
    }

    private static void asus(Activity act, Sink sink) {
        Intent i = new Intent("com.asus.msa.action.ACCESS_DID");
        i.setComponent(new ComponentName("com.asus.msa.SupplementaryDID",
                "com.asus.msa.SupplementaryDID.SupplementaryDIDService"));
        bindProbe(act, sink, "asus", i);
    }

    private static void meizu(Activity act, Sink sink) {
        try {
            ProviderInfo pi = act.getPackageManager().resolveContentProvider("com.meizu.flyme.openidsdk", 0);
            sink.rec("OAID meizu resolveProvider=" + (pi == null ? "null" : pi.packageName + "/" + pi.name));
        } catch (Throwable t) {
            sink.rec("OAID meizu resolveProvider EX=" + ex(t));
        }
        queryValue(act, sink, "meizu-oaid", "content://com.meizu.flyme.openidsdk/", new String[]{"oaid"});
    }

    private static void nubia(Activity act, Sink sink) {
        ContentProviderClient client = null;
        try {
            client = act.getContentResolver()
                    .acquireContentProviderClient(Uri.parse("content://cn.nubia.identity/identity"));
            if (client == null) {
                sink.rec("OAID nubia provider=null");
                return;
            }
            Bundle b = client.call("getOAID", null, null);
            if (b == null) {
                sink.rec("OAID nubia bundle=null");
                return;
            }
            sink.rec("OAID nubia code=" + b.getInt("code", -1)
                    + " id=" + mask(b.getString("id"))
                    + " msg=" + b.getString("message"));
        } catch (Throwable t) {
            sink.rec("OAID nubia EX=" + ex(t));
        } finally {
            if (client != null) {
                try {
                    client.close();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static void xiaomi(Activity act, Sink sink) {
        try {
            Class<?> c = Class.forName("com.android.id.impl.IdProviderImpl");
            Object impl = c.getDeclaredConstructor().newInstance();
            Method m = c.getMethod("getOAID", Context.class);
            Object v = m.invoke(impl, act.getApplicationContext());
            sink.rec("OAID xiaomi getOAID=" + mask(v == null ? null : String.valueOf(v)));
        } catch (Throwable t) {
            if (t instanceof InvocationTargetException && t.getCause() != null) {
                t = t.getCause();
            }
            sink.rec("OAID xiaomi EX=" + ex(t));
        }
    }

    private static void gms(Activity act, Sink sink) {
        sink.rec("OAID gms pkg=" + (hasPkg(act, "com.google.android.gms") ? "yes" : "no"));
    }

    // ---------------------------------------------------------------- 工具

    private static void queryValue(Activity act, Sink sink, String tag, String uriStr, String[] selArgs) {
        try (Cursor c = act.getContentResolver().query(Uri.parse(uriStr), null, null, selArgs, null)) {
            if (c == null) {
                sink.rec("OAID " + tag + " cursor=null");
                return;
            }
            String[] cols = c.getColumnNames();
            String value = "(no-value-col)";
            int idx = c.getColumnIndex("value");
            if (c.moveToFirst() && idx >= 0) {
                value = mask(c.getString(idx));
            }
            sink.rec("OAID " + tag + " cols=" + (cols == null ? "null" : String.join(",", cols))
                    + " rows=" + c.getCount() + " value=" + value);
        } catch (Throwable t) {
            sink.rec("OAID " + tag + " EX=" + ex(t));
        }
    }

    private static void bindProbe(Activity act, Sink sink, String tag, Intent intent) {
        try {
            sink.rec("OAID " + tag + " resolveService="
                    + svc(act.getPackageManager().resolveService(intent, 0)));
        } catch (Throwable t) {
            sink.rec("OAID " + tag + " resolveService EX=" + ex(t));
        }
        ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName n, IBinder b) {
                sink.rec("OAID " + tag + " connected="
                        + (n == null ? "null" : n.getPackageName() + "/" + n.getClassName())
                        + " binder=" + (b == null ? "null" : "nonnull"));
            }

            @Override
            public void onServiceDisconnected(ComponentName n) {
                sink.rec("OAID " + tag + " disconnected=" + (n == null ? "null" : n.getClassName()));
            }
        };
        boolean bound;
        try {
            bound = act.bindService(intent, conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            sink.rec("OAID " + tag + " bind EX=" + ex(t));
            return;
        }
        sink.rec("OAID " + tag + " bind=" + bound);
        if (bound) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    act.unbindService(conn);
                } catch (Throwable ignore) {
                }
                sink.rec("OAID " + tag + " unbind=done");
            }, 1500);
        }
    }

    private static boolean hasPkg(Activity act, String pkg) {
        try {
            return act.getPackageManager().getPackageInfo(pkg, 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String svc(ResolveInfo ri) {
        return ri == null || ri.serviceInfo == null
                ? "null" : ri.serviceInfo.packageName + "/" + ri.serviceInfo.name;
    }

    private static String ex(Throwable t) {
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    private static String mask(String v) {
        if (v == null) {
            return "null";
        }
        if (v.isEmpty()) {
            return "";
        }
        if (v.length() <= 6) {
            return v;
        }
        String zero = "";
        if (v.matches("0+")) {
            zero = "(allzero)";
        }
        return "len" + v.length() + ":" + v.substring(0, 2) + "****"
                + v.substring(v.length() - 2) + zero;
    }
}
