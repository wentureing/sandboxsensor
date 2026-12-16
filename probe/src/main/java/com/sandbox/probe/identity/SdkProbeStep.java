package com.sandbox.probe.identity;

import android.accounts.AccountManager;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.io.File;
import java.lang.reflect.Method;
import java.net.NetworkInterface;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.UUID;

/**
 * SDK 常用环境检测面（SDK 行；2026-12-16 按 deepseek SDK 调研文档）。
 * 已安装包枚举 / packagesForUid / 账号 / VPN·代理·网卡 / Build+系统属性 /
 * root 路径 / 传感器 / Widevine / CA 仓库 / Settings / 测试桩·低内存。
 */
public final class SdkProbeStep implements WvStep {

    private final Activity act;
    private final WvRunner.Sink sink;

    public SdkProbeStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        sink.onLine("SDK begin");
        PackageManager pm = act.getPackageManager();

        try {
            List<PackageInfo> pkgs = pm.getInstalledPackages(0);
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            sink.onLine("SDK installed pkgCount=" + (pkgs == null ? -1 : pkgs.size())
                    + " appCount=" + (apps == null ? -1 : apps.size()));
            sink.onLine("SDK gms=" + pkgVer(pm, "com.google.android.gms")
                    + " vending=" + pkgVer(pm, "com.android.vending")
                    + " gsf=" + pkgVer(pm, "com.google.android.gsf"));
        } catch (Throwable t) {
            sink.onLine("SDK installed EX=" + t.getClass().getSimpleName());
        }

        try {
            String[] ps = pm.getPackagesForUid(Process.myUid());
            sink.onLine("SDK uid=" + Process.myUid() + " packagesForUid=" + Arrays.toString(ps));
        } catch (Throwable t) {
            sink.onLine("SDK packagesForUid EX=" + t.getClass().getSimpleName());
        }

        try {
            AccountManager am = AccountManager.get(act);
            sink.onLine("SDK accounts=" + (am == null ? -1 : am.getAccounts().length));
        } catch (Throwable t) {
            sink.onLine("SDK accounts EX=" + t.getClass().getSimpleName());
        }

        try {
            ConnectivityManager cm = (ConnectivityManager) act.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            boolean vpn = nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            String proxy = Settings.Global.getString(act.getContentResolver(), Settings.Global.HTTP_PROXY);
            List<String> ifs = new ArrayList<>();
            Enumeration<NetworkInterface> e = NetworkInterface.getNetworkInterfaces();
            if (e != null) {
                while (e.hasMoreElements()) {
                    ifs.add(e.nextElement().getName());
                }
            }
            sink.onLine("SDK net vpn=" + vpn + " httpProxy=" + proxy + " ifaces=" + ifs);
        } catch (Throwable t) {
            sink.onLine("SDK net EX=" + t.getClass().getSimpleName());
        }

        try {
            sink.onLine("SDK build fp=" + Build.FINGERPRINT + " model=" + Build.MODEL
                    + " manuf=" + Build.MANUFACTURER + " hw=" + Build.HARDWARE
                    + " tags=" + Build.TAGS);
            sink.onLine("SDK props qemu=" + sysProp("ro.kernel.qemu")
                    + " debuggable=" + sysProp("ro.debuggable")
                    + " secure=" + sysProp("ro.secure")
                    + " adbRoot=" + sysProp("service.adb.root")
                    + " buildType=" + sysProp("ro.build.type")
                    + " buildTags=" + sysProp("ro.build.tags"));
        } catch (Throwable t) {
            sink.onLine("SDK build EX=" + t.getClass().getSimpleName());
        }

        try {
            String[] paths = {
                    "/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/su",
                    "/system/bin/failsafe/su", "/data/adb/magisk",
                    "/system/app/Superuser.apk", "/system/bin/busybox"
            };
            StringBuilder sb = new StringBuilder();
            for (String p : paths) {
                if (new File(p).exists()) {
                    sb.append(p).append(",");
                }
            }
            sink.onLine("SDK root=" + (sb.length() == 0 ? "none" : sb.toString()));
        } catch (Throwable t) {
            sink.onLine("SDK root EX=" + t.getClass().getSimpleName());
        }

        try {
            SensorManager sm = (SensorManager) act.getSystemService(Context.SENSOR_SERVICE);
            List<Sensor> sl = sm == null ? null : sm.getSensorList(Sensor.TYPE_ALL);
            sink.onLine("SDK sensors=" + (sl == null ? -1 : sl.size()));
        } catch (Throwable t) {
            sink.onLine("SDK sensors EX=" + t.getClass().getSimpleName());
        }

        try {
            UUID widevine = new UUID(0xedef8ba979d64aceL, 0xa3c827dcd51d21edL);
            sink.onLine("SDK drm widevine="
                    + android.media.MediaDrm.isCryptoSchemeSupported(widevine));
        } catch (Throwable t) {
            sink.onLine("SDK drm EX=" + t.getClass().getSimpleName());
        }

        try {
            KeyStore ks = KeyStore.getInstance("AndroidCAStore");
            ks.load(null);
            sink.onLine("SDK caStore=" + ks.size());
        } catch (Throwable t) {
            sink.onLine("SDK caStore EX=" + t.getClass().getSimpleName());
        }

        try {
            sink.onLine("SDK settings adb="
                    + Settings.Global.getInt(act.getContentResolver(),
                    Settings.Global.ADB_ENABLED, -1)
                    + " dev=" + Settings.Global.getInt(act.getContentResolver(),
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, -1)
                    + " testHarness=" + ActivityManager.isRunningInTestHarness());
        } catch (Throwable t) {
            sink.onLine("SDK settings EX=" + t.getClass().getSimpleName());
        }

        try {
            ActivityManager am = (ActivityManager) act.getSystemService(Context.ACTIVITY_SERVICE);
            sink.onLine("SDK am lowRam=" + (am != null && am.isLowRamDevice())
                    + " memClass=" + (am == null ? -1 : am.getMemoryClass()));
        } catch (Throwable t) {
            sink.onLine("SDK am EX=" + t.getClass().getSimpleName());
        }

        sink.onLine("SDK end");
        next.run();
    }

    private static String pkgVer(PackageManager pm, String pkg) {
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            return pi == null ? "null" : pi.versionName;
        } catch (Throwable t) {
            return "EX:" + t.getClass().getSimpleName();
        }
    }

    private static String sysProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method m = sp.getDeclaredMethod("get", String.class);
            m.setAccessible(true);
            Object v = m.invoke(null, key);
            return v == null ? "null" : String.valueOf(v);
        } catch (Throwable t) {
            return "EX:" + t.getClass().getSimpleName();
        }
    }
}
