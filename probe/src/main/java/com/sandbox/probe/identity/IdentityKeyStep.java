package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.Context;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.io.FileInputStream;
import java.util.Enumeration;

/** 设备身份全量快照步骤（ID 行；2026-12-15 从 WebViewProbeActivity 迁出 + 栈式）。 */
public final class IdentityKeyStep implements WvStep {

    private interface IdSupplier {
        String get() throws Throwable;
    }

    private final Activity act;
    private final WvRunner.Sink sink;

    public IdentityKeyStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        try {
            probe();
        } catch (Throwable t) {
            sink.onLine("ID EX=" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        next.run();
    }

    private void probe() {
        sink.onLine("ID begin sdk=" + Build.VERSION.SDK_INT
                + " target=" + act.getApplicationInfo().targetSdkVersion);
        // 权限状态（先记录，解释后面的 SecurityException）
        idCall("perm.READ_PHONE_STATE", () -> String.valueOf(act.checkSelfPermission("android.permission.READ_PHONE_STATE")));
        idCall("perm.READ_PHONE_NUMBERS", () -> String.valueOf(act.checkSelfPermission("android.permission.READ_PHONE_NUMBERS")));
        idCall("perm.READ_SMS", () -> String.valueOf(act.checkSelfPermission("android.permission.READ_SMS")));
        idCall("perm.ACCESS_FINE_LOCATION", () -> String.valueOf(act.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION")));
        // Settings
        try {
            sink.onLine("ID secure.ANDROID_ID=" + maskId(Settings.Secure.getString(
                    act.getContentResolver(), Settings.Secure.ANDROID_ID)));
        } catch (Throwable t) {
            sink.onLine("ID secure.ANDROID_ID EX=" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        idCall("secure.android_id_raw", () -> maskId(Settings.Secure.getString(act.getContentResolver(), "android_id")));
        idCall("secure.bluetooth_address", () -> maskId(Settings.Secure.getString(act.getContentResolver(), "bluetooth_address")));
        idCall("global.DEVICE_NAME", () -> maskId(Settings.Global.getString(act.getContentResolver(), Settings.Global.DEVICE_NAME)));
        idCall("global.ADB_ENABLED", () -> String.valueOf(Settings.Global.getInt(act.getContentResolver(), Settings.Global.ADB_ENABLED, -1)));
        // Build
        sink.onLine("ID build MODEL=" + Build.MODEL + " BRAND=" + Build.BRAND + " MANUFACTURER=" + Build.MANUFACTURER
                + " DEVICE=" + Build.DEVICE + " PRODUCT=" + Build.PRODUCT + " BOARD=" + Build.BOARD
                + " HARDWARE=" + Build.HARDWARE);
        sink.onLine("ID build HOST=" + Build.HOST + " ID=" + Build.ID + " DISPLAY=" + Build.DISPLAY + " TAGS=" + Build.TAGS
                + " TYPE=" + Build.TYPE + " BOOTLOADER=" + Build.BOOTLOADER + " RADIO=" + Build.RADIO);
        sink.onLine("ID build FINGERPRINT=" + Build.FINGERPRINT);
        sink.onLine("ID build VERSION RELEASE=" + Build.VERSION.RELEASE + " CODENAME=" + Build.VERSION.CODENAME
                + " INCREMENTAL=" + Build.VERSION.INCREMENTAL + " SECURITY_PATCH=" + Build.VERSION.SECURITY_PATCH);
        sink.onLine("ID build ABIS=" + java.util.Arrays.toString(Build.SUPPORTED_ABIS));
        sink.onLine("ID build SERIAL=" + Build.SERIAL);
        idCall("build.getSerial", () -> maskId(Build.getSerial()));
        // 内核/启动标识
        idCall("proc.boot_id", () -> readSmallFile("/proc/sys/kernel/random/boot_id"));
        idCall("proc.version", () -> readSmallFile("/proc/version"));
        // Telephony
        try {
            TelephonyManager tm = (TelephonyManager) act.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) {
                sink.onLine("ID telephony service=null");
            } else {
                sink.onLine("ID telephony simState=" + tm.getSimState() + " phoneType=" + tm.getPhoneType()
                        + " netOp=" + tm.getNetworkOperator() + " netOpName=" + tm.getNetworkOperatorName()
                        + " simOp=" + tm.getSimOperator() + " simOpName=" + tm.getSimOperatorName()
                        + " simCountry=" + tm.getSimCountryIso() + " netCountry=" + tm.getNetworkCountryIso());
                idCall("telephony.getImei", () -> tm.getImei());
                idCall("telephony.getMeid", () -> tm.getMeid());
                idCall("telephony.getDeviceId", () -> tm.getDeviceId());
                idCall("telephony.getSubscriberId", () -> tm.getSubscriberId());
                idCall("telephony.getSimSerialNumber", () -> tm.getSimSerialNumber());
                idCall("telephony.getLine1Number", () -> tm.getLine1Number());
                idCall("telephony.simCarrierId", () -> String.valueOf(tm.getSimCarrierId()));
                idCall("telephony.simSpecificCarrierId", () -> String.valueOf(tm.getSimSpecificCarrierId()));
                idCall("telephony.networkType", () -> String.valueOf(tm.getDataNetworkType()));
                idCall("telephony.phoneCount", () -> String.valueOf(tm.getPhoneCount()));
                idCall("telephony.activeModemCount", () -> String.valueOf(tm.getActiveModemCount()));
                for (int s = 0; s < 2; s++) {
                    final int slot = s;
                    idCall("telephony.getImei[slot=" + slot + "]", () -> tm.getImei(slot));
                }
            }
        } catch (Throwable t) {
            sink.onLine("ID telephony EX=" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        // 订阅信息
        idCall("sub.defaultDataSubId", () -> String.valueOf(android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()));
        idCall("sub.defaultVoiceSubId", () -> String.valueOf(android.telephony.SubscriptionManager.getDefaultVoiceSubscriptionId()));
        // Wifi / 网络接口
        idCall("wifi.mac", () -> wifiMac());
        idCall("netif.macs", () -> netifMacs());
        // OAID 厂商服务（包可见性 + 是否存在）
        for (String p : new String[]{
                "com.mdid.msa", "com.huawei.hwid", "com.heytap.openid", "com.samsung.deviceidservice",
                "com.zui.deviceidservice", "com.meizu.flyme.openidsdk", "cn.nubia.identity",
                "com.vivo.vms", "com.google.android.gms", "com.tencent.mm"
        }) {
            pkgCall(p);
        }
        sink.onLine("ID end");
    }

    private static String readSmallFile(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] b = new byte[128];
            int n = in.read(b);
            if (n <= 0) return "";
            String s = new String(b, 0, n, "UTF-8").trim();
            return s.length() > 100 ? s.substring(0, 100) : s;
        } catch (Throwable t) {
            return "EX:" + t.getClass().getSimpleName();
        }
    }

    private String wifiMac() {
        WifiManager wm = (WifiManager) act.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm == null) return "null";
        WifiInfo wi = wm.getConnectionInfo();
        return wi == null ? "null" : maskId(wi.getMacAddress());
    }

    private String netifMacs() {
        try {
            StringBuilder sb = new StringBuilder();
            Enumeration<java.net.NetworkInterface> es = java.net.NetworkInterface.getNetworkInterfaces();
            if (es == null) return "null";
            while (es.hasMoreElements()) {
                java.net.NetworkInterface ni = es.nextElement();
                byte[] mac = ni.getHardwareAddress();
                if (mac != null && mac.length > 0) {
                    StringBuilder m = new StringBuilder();
                    for (int i = 0; i < mac.length; i++) {
                        if (i > 0) m.append(':');
                        m.append(String.format("%02x", mac[i]));
                    }
                    sb.append(ni.getName()).append('=').append(maskId(m.toString())).append(';');
                }
            }
            return sb.length() == 0 ? "(none)" : sb.toString();
        } catch (Throwable t) {
            return "EX:" + t.getClass().getSimpleName();
        }
    }

    private void idCall(String label, IdSupplier s) {
        try {
            sink.onLine("ID " + label + "=" + maskId(s.get()));
        } catch (Throwable t) {
            sink.onLine("ID " + label + " EX=" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    static String maskId(String v) {
        if (v == null) return "null";
        if (v.isEmpty()) return "";
        if (v.length() <= 6) return v;   // 短值（权限码/计数/布尔）直接显示
        int n = v.length();
        return "len" + n + ":" + v.substring(0, 2) + "****" + v.substring(n - 2);
    }

    private void pkgCall(String pkg) {
        try {
            android.content.pm.PackageInfo pi = act.getPackageManager().getPackageInfo(pkg, 0);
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
