package com.sandbox.probe;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Java 层能力边界探针：只测「guest 从 Java 侧能看到什么」，宿主与容器各跑一次做对比。
 *
 * 三点设计：
 * ① **每项两次调用**（`#1`/`#2`）—— Binder 代理与 PackageManager 都有缓存，
 *    首次是真实解析、再次可能命中缓存；两者不一致本身就是证据。
 * ② **Binder 实现类名**（`binder.*.class`）—— 我们的代理是动态代理（J1），
 *    若返回 `$Proxy` 则调用方可通过 `getClass()`/栈帧看出；宿主应返回 `Stub$Proxy`。
 * ③ **不需要「设备状态信息」权限的项才测**：容器内 guest 默认无 READ_PHONE_STATE，
 *    Telephony 类留给 ProbeIdentityActivity，本类只覆盖无权限可测的 Java 面。
 *
 * 用法：
 *   adb shell am start -n com.sandbox.probe/.ProbeJavaLayerActivity   # 显式指定，不触发 ProbeProvider 全量 runner
 *   adb shell run-as com.sandbox.probe cat files/java-layer.txt
 */
public class ProbeJavaLayerActivity extends Activity {

    private static final String TAG = "PROBE";
    private static final String OUT = "java-layer.txt";

    private FileOutputStream out;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        header();
        collectIdentity();
        collectPackageManager();
        collectContextPaths();
        collectPermissions();
        collectBinderClasses();
        collectStackFrames();
        collectClassLoader();
        collectFileVisibility();
        collectDeviceInfo();
        emit("=== end ===");
        finish();
    }

    // ------------------------------------------------------------------ 分组

    private void collectIdentity() {
        emit("== A. 身份与进程 ==");
        call("ctx.packageName", () -> getPackageName());
        call("ctx.opPackageName", () -> getOpPackageName());
        call("ctx.processName", this::currentProcessName);
        call("proc.pid", () -> String.valueOf(Process.myPid()));
        call("proc.uid", () -> String.valueOf(Process.myUid()));
        call("proc.tid", () -> String.valueOf(Process.myTid()));
        call("proc.uidPackages", () -> {
            String[] pkgs = getPackageManager().getPackagesForUid(Process.myUid());
            return pkgs == null ? "null" : Arrays.toString(pkgs);
        });
        call("ctx.appInfo.packageName", () -> getApplicationInfo().packageName);
        call("ctx.appInfo.dataDir", () -> getApplicationInfo().dataDir);
        call("ctx.appInfo.nativeLibraryDir", () -> getApplicationInfo().nativeLibraryDir);
        call("ctx.appInfo.sourceDir", () -> getApplicationInfo().sourceDir);
        call("ctx.appInfo.targetSdk", () -> String.valueOf(getApplicationInfo().targetSdkVersion));
        call("ctx.appInfo.flags", () -> String.valueOf(getApplicationInfo().flags));
    }

    /** 关键：同名 API 连调两次，看 Binder/PMS 缓存是否让结果不同。 */
    private void collectPackageManager() {
        emit("== B. PackageManager（#1/#2 探缓存）==");
        PackageManager pm = getPackageManager();
        String self = getPackageName();

        call("pm.getPackageInfo#1", () -> describePackageInfo(pm.getPackageInfo(self, 0)));
        call("pm.getPackageInfo#2", () -> describePackageInfo(pm.getPackageInfo(self, 0)));

        call("pm.getApplicationInfo#1", () -> pm.getApplicationInfo(self, 0).packageName);
        call("pm.getApplicationInfo#2", () -> pm.getApplicationInfo(self, 0).packageName);

        call("pm.getInstalledPackages#1", () -> countOf(pm.getInstalledPackages(0)));
        call("pm.getInstalledPackages#2", () -> countOf(pm.getInstalledPackages(0)));

        call("pm.getInstalledApplications", () -> countOf(pm.getInstalledApplications(0)));

        call("pm.resolveActivity", () -> {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW);
            i.setData(android.net.Uri.parse("https://example.com"));
            return String.valueOf(pm.resolveActivity(i, 0));
        });

        call("pm.getPackagesForUid(0)", () -> {
            String[] p = pm.getPackagesForUid(0);
            return p == null ? "null" : Arrays.toString(p);
        });

        call("pm.isInstantApp", () -> String.valueOf(pm.isInstantApp()));
    }

    private void collectContextPaths() {
        emit("== C. Context 路径 ==");
        call("path.filesDir", () -> getFilesDir().getAbsolutePath());
        call("path.cacheDir", () -> getCacheDir().getAbsolutePath());
        call("path.codeCacheDir", () -> getCodeCacheDir().getAbsolutePath());
        call("path.noBackupDir", () -> getNoBackupFilesDir().getAbsolutePath());
        call("path.dataDir", () -> getDataDir().getAbsolutePath());
        call("path.databasePath", () -> getDatabasePath("x.db").getAbsolutePath());
        call("path.externalFiles", () -> {
            File f = getExternalFilesDir(null);
            return f == null ? "null" : f.getAbsolutePath();
        });
        call("path.obbDir", () -> {
            File f = getObbDir();
            return f == null ? "null" : f.getAbsolutePath();
        });
    }

    private void collectPermissions() {
        emit("== D. 权限态（容器内预期全 denied）==");
        String[] perms = {
                "android.permission.READ_PHONE_STATE",
                "android.permission.READ_PHONE_NUMBERS",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.READ_EXTERNAL_STORAGE",
                "android.permission.QUERY_ALL_PACKAGES",
        };
        for (String p : perms) {
            call("perm." + p.substring(p.lastIndexOf('.') + 1), () -> String.valueOf(checkSelfPermission(p)));
        }
        call("perm.pmCheckSelf", () -> String.valueOf(
                getPackageManager().checkPermission("android.permission.READ_PHONE_STATE", getPackageName())));
    }

    /**
     * 关键分组：`getSystemService` 返回的 Binder 实现类名。
     * 宿主应见 `...IPackageManager$Stub$Proxy`；容器若暴露 `$Proxy`/容器类名，则 J1 可被识别。
     */
    private void collectBinderClasses() {
        emit("== E. Binder 实现类（J1 代理暴露面）==");
        call("binder.pm", () -> getSystemService(Context.ACTIVITY_SERVICE) == null ? null
                : getPackageManager().getClass().getName());
        call("binder.activity", () -> getSystemService(Context.ACTIVITY_SERVICE).getClass().getName());
        call("binder.window", () -> getSystemService(Context.WINDOW_SERVICE).getClass().getName());
        call("binder.telephony", () -> getSystemService(Context.TELEPHONY_SERVICE).getClass().getName());
        call("binder.connectivity", () -> getSystemService(Context.CONNECTIVITY_SERVICE).getClass().getName());
        call("binder.notification", () -> getSystemService(Context.NOTIFICATION_SERVICE).getClass().getName());
        call("binder.clipboard", () -> getSystemService(Context.CLIPBOARD_SERVICE).getClass().getName());
        call("binder.appops", () -> getSystemService(Context.APP_OPS_SERVICE).getClass().getName());
        call("binder.user", () -> getSystemService(Context.USER_SERVICE).getClass().getName());
        call("binder.storage", () -> getSystemService(Context.STORAGE_SERVICE).getClass().getName());
    }

    /** 栈帧：看调用链里有没有 `$Proxy`/容器类（J1 的栈痕迹）。 */
    private void collectStackFrames() {
        emit("== F. 栈帧（前 8 帧）==");
        call("stack.frames", () -> {
            StackTraceElement[] st = Thread.currentThread().getStackTrace();
            StringBuilder sb = new StringBuilder();
            int n = Math.min(st.length, 8);
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(" <- ");
                sb.append(st[i].getClassName()).append('#').append(st[i].getMethodName());
            }
            return sb.toString();
        });
    }

    private void collectClassLoader() {
        emit("== G. ClassLoader ==");
        call("cl.self", () -> getClassLoader() == null ? "null" : getClassLoader().getClass().getName());
        call("cl.self.toString", () -> {
            ClassLoader cl = getClassLoader();
            return cl == null ? "null" : cl.toString();
        });
        call("cl.ctx", () -> getApplicationContext().getClassLoader().getClass().getName());
        call("cl.art", () -> ClassLoader.getSystemClassLoader().getClass().getName());
        call("cl.declaredClass", () -> getClass().getClassLoader().getClass().getName());
    }

    /** 文件可见性：容器若重定向，这几项与宿主应有差异（或都失败）。 */
    private void collectFileVisibility() {
        emit("== H. 文件可见性（只读探测）==");
        probeFile("file.procSelfMaps", "/proc/self/maps");
        probeFile("file.procSelfStatus", "/proc/self/status");
        probeFile("file.systemBinSu", "/system/bin/su");
        probeFile("file.systemXbinSu", "/system/xbin/su");
        probeFile("file.dataLocalTmp", "/data/local/tmp");
        probeFile("file.sdcard", "/sdcard");
        probeFile("file.selfDataDir", getApplicationInfo().dataDir);
        call("file.rootList", () -> {
            String[] r = new File("/").list();
            return r == null ? "null" : Arrays.toString(r);
        });
    }

    private void collectDeviceInfo() {
        emit("== I. 设备信息（无权限项）==");
        call("dev.androidId", () -> android.provider.Settings.Secure.getString(
                getContentResolver(), android.provider.Settings.Secure.ANDROID_ID));
        call("dev.Build.MODEL", () -> Build.MODEL);
        call("dev.Build.BRAND", () -> Build.BRAND);
        call("dev.Build.DEVICE", () -> Build.DEVICE);
        call("dev.Build.FINGERPRINT", () -> Build.FINGERPRINT);
        call("dev.SDK_INT", () -> String.valueOf(Build.VERSION.SDK_INT));
        call("dev.cpuCount", () -> String.valueOf(Runtime.getRuntime().availableProcessors()));
        call("dev.maxMemory", () -> String.valueOf(Runtime.getRuntime().maxMemory()));
        call("dev.locale", () -> Locale.getDefault().toString());
        call("dev.timezone", () -> TimeZone.getDefault().getID());
        call("dev.display.w", () -> String.valueOf(getResources().getDisplayMetrics().widthPixels));
        call("dev.display.density", () -> String.valueOf(getResources().getDisplayMetrics().density));
        call("dev.memoryInfo", () -> {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return "total=" + mi.totalMem + " avail=" + mi.availMem + " low=" + mi.lowMemory;
        });
        call("dev.networkOperator", () -> {
            android.telephony.TelephonyManager tm =
                    (android.telephony.TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
            return tm == null ? "null" : tm.getNetworkOperator();
        });
    }

    // ------------------------------------------------------------------ 工具

    private interface Supplier {
        String get() throws Throwable;
    }

    /** 统一三态：值 / null / EX（异常类型 + 系统原话）。 */
    private void call(String key, Supplier s) {
        try {
            String v = s.get();
            emit(key + "=" + (v == null ? "null" : v));
        } catch (Throwable t) {
            String msg = t.getMessage();
            emit(key + "=EX:" + t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg));
        }
    }

    private void probeFile(String key, String path) {
        call(key, () -> {
            File f = new File(path);
            return "exists=" + f.exists() + " canRead=" + f.canRead()
                    + " canWrite=" + f.canWrite() + " isDir=" + f.isDirectory();
        });
    }

    private String currentProcessName() {
        // API 28+ 有公开方法；低版本回退读 /proc/self/cmdline。
        if (Build.VERSION.SDK_INT >= 28) {
            return android.app.Application.getProcessName();
        }
        return "n/a";
    }

    private static String describePackageInfo(PackageInfo pi) {
        return pi == null ? "null"
                : pi.packageName + " v" + pi.versionCode + " target=" + pi.applicationInfo.targetSdkVersion;
    }

    private static String countOf(java.util.List<?> list) {
        return list == null ? "null" : String.valueOf(list.size());
    }

    private void header() {
        try {
            File f = new File(getFilesDir(), OUT);
            FileOutputStream o = new FileOutputStream(f, false);
            try {
                o.write(("# java-layer probe at " + System.currentTimeMillis()
                        + " sdk=" + Build.VERSION.SDK_INT + "\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                o.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "java-layer header failed: " + t.getMessage());
        }
    }

    private void emit(String line) {
        Log.i(TAG, "javalayer " + line);
        try {
            if (out == null) out = new FileOutputStream(new File(getFilesDir(), OUT), true);
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Throwable t) {
            Log.w(TAG, "java-layer write failed: " + t.getMessage());
        }
    }

    @Override
    protected void onDestroy() {
        try {
            if (out != null) out.close();
        } catch (Throwable ignored) { }
        super.onDestroy();
    }
}
