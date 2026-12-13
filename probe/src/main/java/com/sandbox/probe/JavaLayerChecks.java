package com.sandbox.probe;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.WindowManager;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Java 层环境检查（默认执行）：采集宿主/容器两侧可比的 Java 面事实。
 *
 * 三通道输出：`files/java-layer.txt`、逐行 logcat（TAG=`PROBE_JL`）、结束时的 `R| ` 重放。
 * 重放是 Gaia 场景的唯一出口 —— Gaia 的私有目录 adb 取不到（见
 * docs/计划/计划-SDK行为测试靶.md §9.1）。
 */
public final class JavaLayerChecks {

    /** logcat 唯一出口用；与既有 `PROBE`/`WVP` 区分。 */
    public static final String TAG = "PROBE_JL";

    private static final String OUT = "java-layer.txt";
    /** logcat 单条约 4000 字节，留余量分批重放。 */
    private static final int REPLAY_CHUNK = 3000;

    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    private static final List<String> LINES = new ArrayList<>();
    private static FileOutputStream out;

    private JavaLayerChecks() { }

    /** 采集一次并三通道输出；重复调用只跑第一次（Application.onCreate 可能多进程触发）。 */
    public static void run(Context ctx) {
        if (!STARTED.compareAndSet(false, true)) return;
        collect(ctx);
    }

    /** 强制重跑（Activity 手动入口用）。 */
    public static void rerun(Context ctx) {
        STARTED.set(true);
        collect(ctx);
    }

    private static void collect(Context ctx) {
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        try {
            reset(app);
            collectIdentity(app);
            collectPackageManager(app);
            collectContextPaths(app);
            collectPermissions(app);
            collectBinderClasses(app);
            collectStackFrames();
            collectClassLoader(app);
            collectFileVisibility(app);
            collectDeviceInfo(app);
        } catch (Throwable t) {
            emit("fatal=EX:" + t.getClass().getSimpleName() + ": " + t.getMessage());
        } finally {
            replay();
            close();
        }
    }

    // ------------------------------------------------------------------ 分组

    private static void collectIdentity(Context ctx) {
        emit("== A. 身份与进程 ==");
        call("ctx.packageName", ctx::getPackageName);
        call("ctx.opPackageName", ctx::getOpPackageName);
        call("ctx.processName", JavaLayerChecks::currentProcessName);
        call("proc.pid", () -> String.valueOf(Process.myPid()));
        call("proc.uid", () -> String.valueOf(Process.myUid()));
        call("proc.tid", () -> String.valueOf(Process.myTid()));
        call("proc.uidPackages", () -> {
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(Process.myUid());
            return pkgs == null ? "null" : Arrays.toString(pkgs);
        });
        call("ctx.appInfo.packageName", () -> ctx.getApplicationInfo().packageName);
        call("ctx.appInfo.dataDir", () -> ctx.getApplicationInfo().dataDir);
        call("ctx.appInfo.nativeLibraryDir", () -> ctx.getApplicationInfo().nativeLibraryDir);
        call("ctx.appInfo.sourceDir", () -> ctx.getApplicationInfo().sourceDir);
        call("ctx.appInfo.targetSdk", () -> String.valueOf(ctx.getApplicationInfo().targetSdkVersion));
        call("ctx.appInfo.flags", () -> String.valueOf(ctx.getApplicationInfo().flags));
    }

    /** 同名 API 连调两次：Binder 代理与 PMS 都有缓存，首次/再次不一致本身就是证据。 */
    private static void collectPackageManager(Context ctx) {
        emit("== B. PackageManager（#1/#2 探缓存）==");
        PackageManager pm = ctx.getPackageManager();
        String self = ctx.getPackageName();

        call("pm.getPackageInfo#1", () -> describePackageInfo(pm.getPackageInfo(self, 0)));
        call("pm.getPackageInfo#2", () -> describePackageInfo(pm.getPackageInfo(self, 0)));
        call("pm.getApplicationInfo#1", () -> pm.getApplicationInfo(self, 0).packageName);
        call("pm.getApplicationInfo#2", () -> pm.getApplicationInfo(self, 0).packageName);
        call("pm.getInstalledPackages#1", () -> countOf(pm.getInstalledPackages(0)));
        call("pm.getInstalledPackages#2", () -> countOf(pm.getInstalledPackages(0)));
        call("pm.getInstalledApplications", () -> countOf(pm.getInstalledApplications(0)));
        call("pm.getTargetSdkVersion", () -> String.valueOf(pm.getTargetSdkVersion(self)));
        call("pm.resolveActivity", () -> {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setData(Uri.parse("https://example.com"));
            return String.valueOf(pm.resolveActivity(i, 0));
        });
        call("pm.getPackagesForUid(0)", () -> {
            String[] p = pm.getPackagesForUid(0);
            return p == null ? "null" : Arrays.toString(p);
        });
        call("pm.isInstantApp", () -> String.valueOf(pm.isInstantApp()));
    }

    private static void collectContextPaths(Context ctx) {
        emit("== C. Context 路径 ==");
        call("path.filesDir", () -> ctx.getFilesDir().getAbsolutePath());
        call("path.cacheDir", () -> ctx.getCacheDir().getAbsolutePath());
        call("path.codeCacheDir", () -> ctx.getCodeCacheDir().getAbsolutePath());
        call("path.noBackupDir", () -> ctx.getNoBackupFilesDir().getAbsolutePath());
        call("path.dataDir", () -> ctx.getDataDir().getAbsolutePath());
        call("path.databasePath", () -> ctx.getDatabasePath("x.db").getAbsolutePath());
        call("path.externalFiles", () -> {
            File f = ctx.getExternalFilesDir(null);
            return f == null ? "null" : f.getAbsolutePath();
        });
        call("path.obbDir", () -> {
            File f = ctx.getObbDir();
            return f == null ? "null" : f.getAbsolutePath();
        });
    }

    private static void collectPermissions(Context ctx) {
        emit("== D. 权限态 ==");
        String[] perms = {
                "android.permission.READ_PHONE_STATE",
                "android.permission.READ_PHONE_NUMBERS",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.READ_EXTERNAL_STORAGE",
                "android.permission.QUERY_ALL_PACKAGES",
        };
        for (String p : perms) {
            call("perm." + p.substring(p.lastIndexOf('.') + 1), () -> String.valueOf(ctx.checkSelfPermission(p)));
        }
        call("perm.pmCheckSelf", () -> String.valueOf(ctx.getPackageManager()
                .checkPermission("android.permission.READ_PHONE_STATE", ctx.getPackageName())));
    }

    /** getSystemService 返回的实现类名：容器若替换成代理，这里会与宿主不同。 */
    private static void collectBinderClasses(Context ctx) {
        emit("== E. Binder 实现类 ==");
        call("binder.pm", () -> ctx.getPackageManager().getClass().getName());
        call("binder.activity", () -> ctx.getSystemService(Context.ACTIVITY_SERVICE).getClass().getName());
        call("binder.window", () -> ctx.getSystemService(Context.WINDOW_SERVICE).getClass().getName());
        call("binder.telephony", () -> ctx.getSystemService(Context.TELEPHONY_SERVICE).getClass().getName());
        call("binder.connectivity", () -> ctx.getSystemService(Context.CONNECTIVITY_SERVICE).getClass().getName());
        call("binder.notification", () -> ctx.getSystemService(Context.NOTIFICATION_SERVICE).getClass().getName());
        call("binder.clipboard", () -> ctx.getSystemService(Context.CLIPBOARD_SERVICE).getClass().getName());
        call("binder.appops", () -> ctx.getSystemService(Context.APP_OPS_SERVICE).getClass().getName());
        call("binder.user", () -> ctx.getSystemService(Context.USER_SERVICE).getClass().getName());
        call("binder.storage", () -> ctx.getSystemService(Context.STORAGE_SERVICE).getClass().getName());
    }

    private static void collectStackFrames() {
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

    private static void collectClassLoader(Context ctx) {
        emit("== G. ClassLoader ==");
        call("cl.self", () -> {
            ClassLoader cl = JavaLayerChecks.class.getClassLoader();
            return cl == null ? "null" : cl.getClass().getName();
        });
        call("cl.self.toString", () -> {
            ClassLoader cl = JavaLayerChecks.class.getClassLoader();
            return cl == null ? "null" : cl.toString();
        });
        call("cl.ctx", () -> ctx.getClassLoader().getClass().getName());
        call("cl.art", () -> ClassLoader.getSystemClassLoader().getClass().getName());
    }

    private static void collectFileVisibility(Context ctx) {
        emit("== H. 文件可见性（只读探测）==");
        probeFile("file.procSelfMaps", "/proc/self/maps");
        probeFile("file.procSelfStatus", "/proc/self/status");
        probeFile("file.systemBinSu", "/system/bin/su");
        probeFile("file.systemXbinSu", "/system/xbin/su");
        probeFile("file.dataLocalTmp", "/data/local/tmp");
        probeFile("file.sdcard", "/sdcard");
        probeFile("file.selfDataDir", ctx.getApplicationInfo().dataDir);
        probeFile("file.filesDir", ctx.getFilesDir().getAbsolutePath());
        call("file.rootList", () -> {
            String[] r = new File("/").list();
            return r == null ? "null" : Arrays.toString(r);
        });
    }

    private static void collectDeviceInfo(Context ctx) {
        emit("== I. 设备信息（无权限项）==");
        call("dev.androidId", () -> Settings.Secure.getString(
                ctx.getContentResolver(), Settings.Secure.ANDROID_ID));
        call("dev.Build.MODEL", () -> Build.MODEL);
        call("dev.Build.BRAND", () -> Build.BRAND);
        call("dev.Build.DEVICE", () -> Build.DEVICE);
        call("dev.Build.FINGERPRINT", () -> Build.FINGERPRINT);
        call("dev.SDK_INT", () -> String.valueOf(Build.VERSION.SDK_INT));
        call("dev.cpuCount", () -> String.valueOf(Runtime.getRuntime().availableProcessors()));
        call("dev.maxMemory", () -> String.valueOf(Runtime.getRuntime().maxMemory()));
        call("dev.locale", () -> Locale.getDefault().toString());
        call("dev.timezone", () -> TimeZone.getDefault().getID());
        call("dev.display.w", () -> String.valueOf(ctx.getResources().getDisplayMetrics().widthPixels));
        call("dev.display.density", () -> String.valueOf(ctx.getResources().getDisplayMetrics().density));
        call("dev.memoryInfo", () -> {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return "total=" + mi.totalMem + " avail=" + mi.availMem + " low=" + mi.lowMemory;
        });
        call("dev.networkOperator", () -> {
            TelephonyManager tm = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            return tm == null ? "null" : tm.getNetworkOperator();
        });
    }

    // ------------------------------------------------------------------ 工具

    private interface Supplier {
        String get() throws Throwable;
    }

    /** 统一三态：值 / null / EX（异常类型 + 系统原话）。 */
    private static void call(String key, Supplier s) {
        try {
            String v = s.get();
            emit(key + "=" + (v == null ? "null" : v));
        } catch (Throwable t) {
            String msg = t.getMessage();
            emit(key + "=EX:" + t.getClass().getSimpleName() + (msg == null ? "" : ": " + msg));
        }
    }

    private static void probeFile(String key, String path) {
        call(key, () -> {
            File f = new File(path);
            return "exists=" + f.exists() + " canRead=" + f.canRead()
                    + " canWrite=" + f.canWrite() + " isDir=" + f.isDirectory();
        });
    }

    private static String currentProcessName() {
        if (Build.VERSION.SDK_INT >= 28) return android.app.Application.getProcessName();
        return "n/a";
    }

    private static String describePackageInfo(PackageInfo pi) {
        return pi == null ? "null"
                : pi.packageName + " v" + pi.versionCode + " target=" + pi.applicationInfo.targetSdkVersion;
    }

    private static String countOf(List<?> list) {
        return list == null ? "null" : String.valueOf(list.size());
    }

    // ------------------------------------------------------------------ 输出

    private static void reset(Context ctx) {
        LINES.clear();
        try {
            File f = new File(ctx.getFilesDir(), OUT);
            FileOutputStream o = new FileOutputStream(f, false);
            try {
                o.write(("# java-layer probe at " + System.currentTimeMillis()
                        + " sdk=" + Build.VERSION.SDK_INT + "\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                o.close();
            }
            out = new FileOutputStream(f, true);
        } catch (Throwable t) {
            Log.w(TAG, "java-layer header failed: " + t.getMessage());
        }
    }

    private static void emit(String line) {
        LINES.add(line);
        // W 级：实测该 uid 下 I 级日志被 ROM 完全吞掉（文件 86 行、logcat 0 条）。
        Log.w(TAG, line);
        try {
            if (out != null) {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (Throwable t) {
            Log.w(TAG, "java-layer write failed: " + t.getMessage());
        }
    }

    /** 结束时把全部结果用 `R| ` 前缀重放（Gaia 场景唯一出口），按块分批。 */
    private static void replay() {
        StringBuilder sb = new StringBuilder();
        for (String line : LINES) {
            if (sb.length() > 0 && sb.length() + line.length() + 1 > REPLAY_CHUNK) {
                Log.w(TAG, "R| " + sb);
                sb.setLength(0);
            }
            if (sb.length() > 0) sb.append(';');
            sb.append(line);
        }
        if (sb.length() > 0) Log.w(TAG, "R| " + sb);
    }

    private static void close() {
        try {
            if (out != null) out.close();
        } catch (Throwable ignored) { }
        out = null;
    }
}
