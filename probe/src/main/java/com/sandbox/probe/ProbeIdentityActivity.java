package com.sandbox.probe;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * 设备身份采集（**在真机环境跑，不经容器**），回答"某个字段到底能不能拿到、拿到的长什么样"。
 *
 * 每项三态记录：`key=value` / `key=null` / `key=EX:<异常类型>: <message>` —— 第三态是关键：
 * "SDK 拿不到"在真机上的表现就是抛 SecurityException 或返回 null，容器必须复现这个表现，
 * 而不是编一个值出来（编值本身会成为新的检测信号）。
 *
 * 两个 phase：`before-grant`（启动即采）→ 申请 READ_PHONE_STATE → `after-grant`（再采一次）。
 * 对比两个 phase 就能区分"没权限"与"系统根本不给"。
 *
 * 不建任何 View（与 ProbeX1/X2/X3 同理由：容器内 guest Resources 未绑好时 new TextView 会抛
 * Resources$NotFoundException）。
 *
 * 用法：
 *   adb shell am start -n com.sandbox.probe/.ProbeIdentityActivity
 *   adb shell run-as com.sandbox.probe cat files/identity-probe.txt
 */
public class ProbeIdentityActivity extends Activity {

    private static final String TAG = "PROBE";
    private static final String OUT = "identity-probe.txt";
    private static final int REQ_PHONE = 0x9001;

    /** 敏感字段是否输出完整值（默认脱敏：前 4 + 后 2）。 */
    private static final String EXTRA_VERBOSE = "verbose";

    private boolean verbose;

    /** 本次运行的输出行（用于 phase 级 summary）。 */
    private final List<String> recentLines = new ArrayList<>();
    private FileOutputStream out;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        verbose = getIntent() != null && getIntent().getBooleanExtra(EXTRA_VERBOSE, false);
        header();
        collect("before-grant");
        requestPhonePermissions();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PHONE) return;
        StringBuilder sb = new StringBuilder("grant-result");
        for (int i = 0; i < permissions.length; i++) {
            sb.append(' ').append(simple(permissions[i])).append('=')
              .append(i < grantResults.length && grantResults[i] == PackageManager.PERMISSION_GRANTED
                      ? "granted" : "denied");
        }
        emit(sb.toString());
        collect("after-grant");
        finish();
    }

    /** 权限申请：没有 MANIFEST 声明时会立即回调 denied，这里的 denied 本身就是结论。 */
    private void requestPhonePermissions() {
        try {
            List<String> want = new ArrayList<>();
            want.add(Manifest.permission.READ_PHONE_STATE);
            if (Build.VERSION.SDK_INT >= 26) want.add(Manifest.permission.READ_PHONE_NUMBERS);
            List<String> need = new ArrayList<>();
            for (String p : want) {
                if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
            }
            if (need.isEmpty()) {
                emit("grant-result already-granted");
                collect("after-grant");
                finish();
                return;
            }
            requestPermissions(need.toArray(new String[0]), REQ_PHONE);
        } catch (Throwable t) {
            emit("grant-result EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
            finish();
        }
    }

    // ------------------------------------------------------------------ 采集

    private void collect(String phase) {
        emit("=== phase=" + phase + " ===");
        final int from = recentLines.size();
        emit("context.targetSdk=" + targetSdk());
        emit("context.pkg=" + getPackageName());
        collectPermissions();
        collectBuild();
        collectSettings();
        collectTelephony();
        collectNetwork();
        collectSummary(phase, from);
    }

    private void header() {
        // 每次运行覆盖上一轮，避免新旧混读；用时间戳留痕。
        try {
            File f = new File(getFilesDir(), OUT);
            FileOutputStream out = new FileOutputStream(f, false);
            try {
                String head = "# identity-probe run at " + System.currentTimeMillis()
                        + " verbose=" + verbose + " sdk=" + Build.VERSION.SDK_INT + "\n";
                out.write(head.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "identity-probe header failed: " + t.getMessage());
        }
    }

    private void collectPermissions() {
        String[] perms = {
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_PHONE_NUMBERS,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.READ_SMS,
                Manifest.permission.READ_CONTACTS,
        };
        for (String p : perms) {
            try {
                emit("perm." + simple(p) + "=" +
                        (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED ? "granted" : "denied"));
            } catch (Throwable t) {
                emit("perm." + simple(p) + "=EX:" + t.getClass().getSimpleName());
            }
        }
        try {
            boolean system = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
            emit("app.system=" + system);
        } catch (Throwable t) {
            emit("app.system=EX:" + t.getClass().getSimpleName());
        }
    }

    private void collectBuild() {
        emit("build.MODEL=" + Build.MODEL);
        emit("build.BRAND=" + Build.BRAND);
        emit("build.MANUFACTURER=" + Build.MANUFACTURER);
        emit("build.DEVICE=" + Build.DEVICE);
        emit("build.PRODUCT=" + Build.PRODUCT);
        emit("build.BOARD=" + Build.BOARD);
        emit("build.HARDWARE=" + Build.HARDWARE);
        emit("build.HOST=" + Build.HOST);
        emit("build.ID=" + Build.ID);
        emit("build.DISPLAY=" + Build.DISPLAY);
        emit("build.FINGERPRINT=" + Build.FINGERPRINT);
        emit("build.TAGS=" + Build.TAGS);
        emit("build.TYPE=" + Build.TYPE);
        emit("build.BOOTLOADER=" + Build.BOOTLOADER);
        emit("build.RADIO=" + Build.RADIO);
        emit("build.SDK_INT=" + Build.VERSION.SDK_INT);
        emit("build.RELEASE=" + Build.VERSION.RELEASE);
        emit("build.CODENAME=" + Build.VERSION.CODENAME);
        emit("build.INCREMENTAL=" + Build.VERSION.INCREMENTAL);
        try {
            emit("build.SECURITY_PATCH=" + Build.VERSION.SECURITY_PATCH);
        } catch (Throwable t) {
            emit("build.SECURITY_PATCH=EX:" + t.getClass().getSimpleName());
        }
        emit("build.ABIS=" + join(Build.SUPPORTED_ABIS));
        // Build.SERIAL 在 API 26+ 恒为 "unknown"；Build.getSerial() 需要 READ_PHONE_STATE
        emit("build.SERIAL=" + Build.SERIAL);
        try {
            emit("build.getSerial=" + mask(Build.getSerial()));
        } catch (Throwable t) {
            emit("build.getSerial=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void collectSettings() {
        try {
            String androidId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
            emit("secure.ANDROID_ID=" + mask(androidId));
        } catch (Throwable t) {
            emit("secure.ANDROID_ID=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        emitSetting("secure.BLUETOOTH_ADDRESS", Settings.Secure.BLUETOOTH_ADDRESS);
        emitSetting("secure.ANDROID_ID_raw_key", "android_id");
        emitSettingGlobal("global.DEVICE_NAME", Settings.Global.DEVICE_NAME);
        emitSettingGlobal("global.ADB_ENABLED", Settings.Global.ADB_ENABLED);
    }

    private void emitSetting(String label, String key) {
        try {
            emit(label + "=" + mask(Settings.Secure.getString(getContentResolver(), key)));
        } catch (Throwable t) {
            emit(label + "=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void emitSettingGlobal(String label, String key) {
        try {
            emit(label + "=" + mask(Settings.Global.getString(getContentResolver(), key)));
        } catch (Throwable t) {
            emit(label + "=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * 电话标识：这组是本次采集的核心 —— 决定容器要不要伪装、怎么伪装。
     * 每项独立 try/catch，异常类型原样记录（SecurityException 的 message 会带系统原话）。
     */
    private void collectTelephony() {
        TelephonyManager tmOrNull = null;
        try {
            tmOrNull = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
            emit("telephony.service=" + (tmOrNull == null ? "null" : "ok"));
        } catch (Throwable t) {
            emit("telephony.service=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        if (tmOrNull == null) return;
        final TelephonyManager tm = tmOrNull;

        call("telephony.phoneType", () -> String.valueOf(tm.getPhoneType()));
        call("telephony.simState", () -> String.valueOf(tm.getSimState()));
        call("telephony.networkOperator", () -> tm.getNetworkOperator());
        call("telephony.networkOperatorName", () -> tm.getNetworkOperatorName());
        call("telephony.simOperator", () -> tm.getSimOperator());
        call("telephony.simOperatorName", () -> tm.getSimOperatorName());
        call("telephony.simCountryIso", () -> tm.getSimCountryIso());
        call("telephony.networkCountryIso", () -> tm.getNetworkCountryIso());
        call("telephony.isNetworkRoaming", () -> String.valueOf(tm.isNetworkRoaming()));

        // IMEI 家族（Android 10+ 对普通 app 抛 SecurityException）
        if (Build.VERSION.SDK_INT >= 26) {
            call("telephony.getImei", () -> maskImei(tm.getImei()));
            call("telephony.getMeid", () -> maskImei(tm.getMeid()));
        }
        call("telephony.getDeviceId", () -> maskImei(tm.getDeviceId()));
        call("telephony.getSubscriberId", () -> mask(tm.getSubscriberId()));
        call("telephony.getSimSerialNumber", () -> mask(tm.getSimSerialNumber()));
        call("telephony.getLine1Number", () -> mask(tm.getLine1Number()));
        if (Build.VERSION.SDK_INT >= 30) {
            call("telephony.activeModemCount", () -> String.valueOf(tm.getActiveModemCount()));
        }
        if (Build.VERSION.SDK_INT >= 23) {
            call("telephony.phoneCount", () -> String.valueOf(tm.getPhoneCount()));
        }

        // 多卡逐槽位（能拿到 IMEI 时才有意义）
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                int n = tm.getPhoneCount();
                for (int slot = 0; slot < Math.max(n, 1) && slot < 4; slot++) {
                    final int s = slot;
                    call("telephony.getImei[slot=" + s + "]", () -> maskImei(tm.getImei(s)));
                }
            } catch (Throwable t) {
                emit("telephony.getImei[slots]=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        }

        // SubscriptionManager：运营商与 SIM 信息（需 READ_PHONE_STATE）
        try {
            SubscriptionManager sm = (SubscriptionManager) getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            if (sm == null) {
                emit("subscription.service=null");
            } else {
                List<SubscriptionInfo> list = sm.getActiveSubscriptionInfoList();
                if (list == null) {
                    emit("subscription.activeList=null");
                } else {
                    emit("subscription.count=" + list.size());
                    for (SubscriptionInfo si : list) {
                        emit("subscription[" + si.getSubscriptionId() + "] mcc=" + si.getMcc()
                                + " mnc=" + si.getMnc() + " simSlot=" + si.getSimSlotIndex()
                                + " carrierName=" + si.getCarrierName() + " country=" + si.getCountryIso());
                    }
                }
            }
        } catch (Throwable t) {
            emit("subscription.activeList=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void collectNetwork() {
        // NetworkInterface MAC：不依赖权限，但 Android 上通常返回 null 或 02:00:…
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            if (ifs == null) {
                emit("netif.list=null");
            } else {
                for (NetworkInterface ni : Collections.list(ifs)) {
                    try {
                        byte[] mac = ni.getHardwareAddress();
                        if (mac == null) continue;
                        StringBuilder sb = new StringBuilder();
                        for (byte b : mac) sb.append(String.format("%02X:", b));
                        if (sb.length() > 0) sb.setLength(sb.length() - 1);
                        emit("netif." + ni.getName() + ".mac=" + sb);
                    } catch (Throwable t) {
                        emit("netif." + ni.getName() + ".mac=EX:" + t.getClass().getSimpleName());
                    }
                }
            }
        } catch (Throwable t) {
            emit("netif.list=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        try {
            android.net.wifi.WifiManager wm =
                    (android.net.wifi.WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) {
                emit("wifi.service=null");
            } else {
                android.net.wifi.WifiInfo info = wm.getConnectionInfo();
                emit("wifi.macFromConnectionInfo=" + (info == null ? "null" : String.valueOf(info.getMacAddress())));
            }
        } catch (Throwable t) {
            emit("wifi.macFromConnectionInfo=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** 汇总：obtained / null / threw 三个计数 —— 一眼看出"这个环境下能拿到多少"。只统计本 phase。 */
    private void collectSummary(String phase, int from) {
        int obtained = 0, nulls = 0, threw = 0;
        for (int i = from; i < recentLines.size(); i++) {
            String line = recentLines.get(i).trim();
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String v = line.substring(eq + 1);
            if (v.startsWith("EX:")) threw++;
            else if (v.isEmpty() || "null".equals(v)) nulls++;
            else obtained++;
        }
        emit("summary." + phase + " obtained=" + obtained + " null=" + nulls + " threw=" + threw);
    }

    // ------------------------------------------------------------------ 工具

    private interface Supplier {
        String get() throws Throwable;
    }

    /** 统一三态：值 / null / EX。异常 message 原样保留（系统原话是最好的证据）。 */
    private void call(String key, Supplier s) {
        try {
            String v = s.get();
            emit(key + "=" + (v == null ? "null" : v));
        } catch (Throwable t) {
            String msg = t.getMessage();
            emit(key + "=EX:" + t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg));
        }
    }

    private final List<String> recentLines = new ArrayList<>();

    private void emit(String line) {
        String tagged = "  " + line;
        recentLines.add(tagged);
        Log.i(TAG, "identity " + line);
        try {
            if (out == null) out = new FileOutputStream(new File(getFilesDir(), OUT), true);
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Throwable t) {
            Log.w(TAG, "identity write failed: " + t.getMessage());
        }
    }

    @Override
    protected void onDestroy() {
        try {
            if (out != null) out.close();
        } catch (Throwable ignored) { }
        super.onDestroy();
    }

    private String targetSdk() {
        try {
            return String.valueOf(getApplicationInfo().targetSdkVersion);
        } catch (Throwable t) {
            return "EX:" + t.getClass().getSimpleName();
        }
    }

    private static String simple(String permission) {
        int i = permission.lastIndexOf('.');
        return i < 0 ? permission : permission.substring(i + 1);
    }

    private static String join(String[] arr) {
        if (arr == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (String a : arr) {
            if (sb.length() > 0) sb.append(',');
            sb.append(a);
        }
        return sb.toString();
    }

    /** 通用脱敏：前 4 + 后 2 + 长度。verbose=1 时给完整值。 */
    private String mask(String v) {
        if (v == null) return "null";
        if (v.isEmpty()) return "empty";
        if (verbose) return v + " | len=" + v.length();
        if (v.length() <= 6) return v.charAt(0) + "…" + v.charAt(v.length() - 1) + " | len=" + v.length();
        return v.substring(0, 4) + "…" + v.substring(v.length() - 2) + " | len=" + v.length();
    }

    /** IMEI 专用：额外给出 TAC（前 8 位）与 Luhn 是否有效 —— 这两项决定容器能不能"自洽地"伪装。 */
    private String maskImei(String imei) {
        if (imei == null) return "null";
        if (imei.isEmpty()) return "empty";
        String tac = imei.length() >= 8 ? imei.substring(0, 8) : "short";
        boolean luhn = luhnOk(imei);
        String base = mask(imei);
        return base + " | tac=" + tac + " luhn=" + luhn;
    }

    private static boolean luhnOk(String digits) {
        int sum = 0;
        boolean dbl = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') return false;
            int d = c - '0';
            if (dbl) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }
}
