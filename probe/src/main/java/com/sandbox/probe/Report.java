package com.sandbox.probe;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 报告收集与输出。
 *
 * 输出通道（重要设计）：
 *   1) logcat，tag=PROBE，分块 base64 —— 主通道。不依赖包是否安装、不依赖 run-as，
 *      因此「卸载后再作为 guest 导入容器」的场景也能采集到报告。
 *   2) files/probe-report.json —— 备份通道，便于 run-as 拉取。
 */
public final class Report {

    public static final String TAG = "PROBE";
    private static final JSONArray TIMELINE = new JSONArray();
    private static final JSONArray PROVIDER = new JSONArray();
    /** WebView 实验（W 系列）结果：与 entries 同构，供 CI 直接比对 MIME 等。 */
    private static final JSONArray WEBEXT = new JSONArray();

    private Report() {
    }

    /** 记录一个启动时序点。 */
    public static synchronized void mark(String phase) {
        try {
            JSONObject o = new JSONObject();
            o.put("phase", phase);
            o.put("uptimeMs", SystemClock.uptimeMillis());
            o.put("wallMs", System.currentTimeMillis());
            o.put("pid", Process.myPid());
            o.put("process", currentProcessName());
            TIMELINE.put(o);
            Log.i(TAG, "PHASE " + phase + " uptime=" + SystemClock.uptimeMillis()
                    + " pid=" + Process.myPid() + " process=" + currentProcessName());
        } catch (Throwable t) {
            Log.w(TAG, "mark failed: " + t);
        }
    }

    /** ContentProvider 阶段能看到的路径快照（用于验证承接时机）。 */
    public static synchronized void providerSnapshot(Context ctx) {
        put(PROVIDER, "P01.provider.getDataDir", "provider", "getDataDir",
                () -> String.valueOf(ctx.getDataDir()));
        put(PROVIDER, "P02.provider.getFilesDir", "provider", "getFilesDir",
                () -> String.valueOf(ctx.getFilesDir()));
        put(PROVIDER, "P03.provider.filesDirExists", "provider", "filesDir.exists",
                () -> String.valueOf(ctx.getFilesDir().exists()));
        put(PROVIDER, "P04.provider.packageName", "provider", "getPackageName",
                ctx::getPackageName);
        put(PROVIDER, "P05.provider.myUid", "provider", "Process.myUid",
                () -> String.valueOf(Process.myUid()));
        put(PROVIDER, "P06.provider.sourceDir", "provider", "applicationInfo.sourceDir",
                () -> String.valueOf(ctx.getApplicationInfo().sourceDir));
    }

    /** 供 ProbeRunner 复用的小工具：把一条结果安全地塞进数组。 */
    static void put(JSONArray target, String id, String group, String name, Probe probe) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("group", group);
            o.put("name", name);
            String v = probe.get();
            o.put("value", v);
            // 机制兜底：lambda 用 `return "SKIPPED (...)"` 表达"本轮不适用/未就绪"时记 skipped，
            // 否则"没跑"会被算成"通过"（2026-12-01 实测 X1/X2/H7/H6 共 9 处均如此）。
            o.put("status", (v != null && v.startsWith("SKIPPED")) ? "skipped" : "ok");
        } catch (Throwable t) {
            try {
                o.put("status", "fail");
                o.put("error", t.getClass().getSimpleName() + (t.getMessage() == null ? "" : (": " + t.getMessage())));
            } catch (Throwable ignored) {
                // org.json 极少失败，忽略
            }
            Log.w(TAG, "probe fail " + id + " -> " + t);
        }
        synchronized (target) {
            // T-2：同 id 覆盖（保留最后一次）。早期窗口的那条已在 probe-early.json，
            // 不会丢证据；这里保证 entries 里每个 id 只有一条，判读不再受"成对出现"干扰。
            try {
                for (int i = target.length() - 1; i >= 0; i--) {
                    JSONObject old = target.optJSONObject(i);
                    if (old != null && id.equals(old.optString("id"))) {
                        target.remove(i);
                    }
                }
            } catch (Throwable ignored) {
            }
            target.put(o);
        }
    }

    @FunctionalInterface
    interface Probe {
        String get() throws Exception;
    }

    public static JSONArray timeline() {
        return TIMELINE;
    }

    public static JSONArray webextEntries() {
        // 与 timeline()/providerEntries() 同风格：直接返回，序列化交给 payload/flush。
        return WEBEXT;
    }

    /** 供 WebViewProbe 复用：把一条 W 结果写成标准条目（group=webext）。 */
    static void putWebExt(String id, String name, String value, boolean ok) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("group", "webext");
            o.put("name", name);
            o.put("value", value);
            o.put("status", ok ? "ok" : "fail");
        } catch (Throwable ignored) {
        }
        synchronized (WEBEXT) {
            try {
                WEBEXT.put(o);
            } catch (Throwable t) {
                Log.w(TAG, "webext put failed: " + t);
            }
        }
    }

    public static JSONArray providerEntries() {
        return PROVIDER;
    }

    public static String currentProcessName() {
        try {
            return android.app.Application.getProcessName();
        } catch (Throwable t) {
            return "unknown";
        }
    }

    /**
     * 环境快照：**探针只报事实**，"这个结果能不能用来判结论"由外部脚本决定。
     *
     * 关键字段 `identityReady`：`getPackageName()` 是否已经换成探针自己的包名。
     * 早期窗口里它可能还是**宿主**包名（容器还没替换），此时所有"拼路径"的项
     * （J26/J27、N03–N09、N13–N15）测的其实是宿主目录 → 会给出**假 ok**。
     * 这是"结果明确"的判定，所以放在探针里。
     */
    public static JSONObject env(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            String got = ctx.getPackageName();
            String want = BuildConfig.APPLICATION_ID;
            o.put("packageName", got);
            o.put("expectedPackage", want);
            o.put("identityReady", want.equals(got));
            // 排查 getPackageName() 仍返回宿主：区分"mBase 被重置"(A) 与"ctx 不是那个被 wrap 的实例"(B)
            o.put("ctxClass", ctx.getClass().getName());
            o.put("ctxIdentity", System.identityHashCode(ctx));
            // 报告来自哪个入口：provider / activity / uitest。见 flush(ctx, payload, entry)。
            o.put("entry", currentEntry());
            JSONObject appId = consumeAppIdentity();
            if (appId != null) {
                o.put("app", appId);
            }
            try {
                android.content.Context bc = (ctx instanceof android.content.ContextWrapper)
                        ? ((android.content.ContextWrapper) ctx).getBaseContext() : null;
                o.put("baseContextClass", bc == null ? "null" : bc.getClass().getName());
                o.put("baseContextIdentity", bc == null ? -1 : System.identityHashCode(bc));
            } catch (Throwable ignored) {
            }
            o.put("dataDir", String.valueOf(ctx.getDataDir()));
            o.put("filesDir", String.valueOf(ctx.getFilesDir()));
            o.put("cacheDir", String.valueOf(ctx.getCacheDir()));
            o.put("processName", currentProcessName());
            o.put("uid", Process.myUid());
            o.put("pid", Process.myPid());
            o.put("uptimeMs", SystemClock.uptimeMillis());
            o.put("props", propsSnapshot());
        } catch (Throwable t) {
            try {
                o.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
        return o;
    }

    /**
     * 读 `debug.nextvm.*` / `debug.probe.suite` 的当前值（走反射 SystemProperties，不 exec getprop）。
     * 空串表示未设置。用于让每份报告自带"当时什么配置"。
     */
    private static JSONObject propsSnapshot() {
        JSONObject p = new JSONObject();
        String[] keys = {
                "debug.nextvm.javaIo",
                "debug.nextvm.javaIoTranslate",
                "debug.nextvm.libAllow",
                "debug.nextvm.symAllow",
                "debug.nextvm.pkgAllow",
                "debug.nextvm.openDiag",
                "debug.nextvm.loadMonitor",
                "debug.nextvm.secNeoProbe",
                "debug.probe.suite",
        };
        for (String k : keys) {
            try {
                p.put(k, sysProp(k));
            } catch (Throwable ignored) {
            }
        }
        return p;
    }

    private static String sysProp(String key) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method m = cls.getDeclaredMethod("get", String.class);
            Object v = m.invoke(null, key);
            return v == null ? "" : v.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 记录"当前哪个入口在跑"，供 [env] 打 `entry` 字段。
     *
     * **必须按入口分别持有**：Provider 与 Activity 是两个线程、两个 ctx；
     * 早期用单个静态字段，后跑的入口会覆盖先跑的，导致 `entry` 与实际不符。
     */
    private static final ThreadLocal<String> sEntry = new ThreadLocal<>();

    public static void setEntry(String entry) {
        sEntry.set(entry == null ? "unknown" : entry);
    }

    public static String currentEntry() {
        String v = sEntry.get();
        return v == null ? "unknown" : v;
    }

    /**
     * 记录 `Application.onCreate` 时刻看到的身份（供 [env] 的 `app` 字段）。
     *
     * 这是唯一能验证"`Application.mBase` 是否已在 `Application.onCreate` 之前 wrap"的点：
     * Provider / Activity 的 `getPackageName()` 走它们自己的 ctx，与 `Application.mBase` 无关。
     */
    private static volatile JSONObject sAppIdentity;

    public static void appIdentity(android.app.Application app) {
        try {
            JSONObject o = new JSONObject();
            o.put("packageName", app.getPackageName());
            android.content.Context base = app.getBaseContext();
            o.put("baseContextClass", base == null ? "null" : base.getClass().getName());
            o.put("identity", System.identityHashCode(app));
            o.put("thread", Thread.currentThread().getName());
            sAppIdentity = o;
        } catch (Throwable t) {
            try {
                JSONObject o = new JSONObject();
                o.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
                sAppIdentity = o;
            } catch (Throwable ignored) {
            }
        }
    }

    public static JSONObject consumeAppIdentity() {
        return sAppIdentity;
    }

    /**
     * 输出报告：内部文件 + 外部文件 + 分块 base64 logcat。
     *
     * [entry] 区分入口：`"provider"` 写 `probe-report-provider.json`，
     * 其它（`"activity"`）写 `probe-report.json`。
     * **两个入口必须分开写** —— 它们拿到的 `ctx` 不同（Provider 是 Application，
     * Activity 是 Activity），`getPackageName()` 结果可能不同；
     * 之前共用一个文件导致"报告来源不明"（2026-12-05 排查 `getPackageName` 时踩过）。
     */
    public static void flush(Context ctx, JSONObject payload, String entry) {
        setEntry(entry);
        String json = payload.toString();
        boolean isProvider = "provider".equals(entry);
        String fileName = isProvider ? "probe-report-provider.json" : "probe-report.json";

        try {
            File f = new File(ctx.getFilesDir(), fileName);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
            }
            Log.i(TAG, "FILE " + f.getAbsolutePath() + " bytes=" + json.length() + " entry=" + entry);
        } catch (Throwable t) {
            Log.w(TAG, "file write failed: " + t);
        }

        // 外部存储副通道（v1.3）：
        // 容器通常把 guest 的外部存储映射到一个宿主任意可读的路径
        // （例：AppHider/Gaia -> /sdcard/Android/data/<容器>/gaia/<pkg>/Android/data/<pkg>/files/），
        // 而内部 getFilesDir() 落在容器私有目录，release 版无 run-as 时取不到。
        // 因此这里额外写一份到 getExternalFilesDir(null)，让 adb pull 可以直接拿到。
        // 注意：getExternalFilesDir 不需要任何权限（属于应用自己的外部目录）。
        try {
            File ext = ctx.getExternalFilesDir(null);
            if (ext != null) {
                if (!ext.exists()) {
                    ext.mkdirs();
                }
                File ef = new File(ext, fileName);
                try (FileOutputStream fos = new FileOutputStream(ef)) {
                    fos.write(json.getBytes(StandardCharsets.UTF_8));
                }
                Log.i(TAG, "FILE_EXT " + ef.getAbsolutePath() + " bytes=" + json.length() + " entry=" + entry);
            } else {
                Log.i(TAG, "FILE_EXT null (getExternalFilesDir returned null)");
            }
        } catch (Throwable t) {
            Log.w(TAG, "external file write failed: " + t);
        }

        try {
            String b64 = Base64.encodeToString(json.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            final int chunk = 1800;
            int total = (b64.length() + chunk - 1) / chunk;
            for (int i = 0; i < total; i++) {
                int start = i * chunk;
                int end = Math.min(b64.length(), start + chunk);
                Log.i(TAG, "REPORT v1 part " + (i + 1) + "/" + total + " " + b64.substring(start, end));
            }
            Log.i(TAG, "REPORT v1 end parts=" + total + " jsonBytes=" + json.getBytes(StandardCharsets.UTF_8).length);
        } catch (Throwable t) {
            Log.e(TAG, "chunk output failed: " + t);
        }
    }

    public static void putFatal(JSONObject payload, Throwable t) {
        try {
            payload.put("fatal", t.getClass().getName() + ": " + t.getMessage());
        } catch (Throwable ignored) {
        }
    }

    /**
     * 早期落盘：把当前 timeline + provider 快照写到 files/probe-early.json。
     * 用于「Activity 阶段崩溃、但 Provider 已跑完」的场景（见 records/T2-pre-*.md）。
     */
    public static void flushEarly(Context ctx, String stage) {
        try {
            JSONObject o = new JSONObject();
            o.put("schema", 1);
            o.put("stage", stage);
            o.put("packageName", ctx.getPackageName());
            o.put("timeline", TIMELINE);
            o.put("provider", PROVIDER);
            String json = o.toString();

            File f = new File(ctx.getFilesDir(), "probe-early.json");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
            }
            // 外部存储副通道（v1.3），理由同 flush()
            try {
                File ext = ctx.getExternalFilesDir(null);
                if (ext != null) {
                    if (!ext.exists()) {
                        ext.mkdirs();
                    }
                    File ef = new File(ext, "probe-early.json");
                    try (FileOutputStream fos = new FileOutputStream(ef)) {
                        fos.write(json.getBytes(StandardCharsets.UTF_8));
                    }
                    Log.i(TAG, "FILE_EXT " + ef.getAbsolutePath() + " bytes=" + json.length());
                }
            } catch (Throwable t) {
                Log.w(TAG, "external early write failed: " + t);
            }
            // 同时走 logcat：容器内 files 目录在宿主机不易定位，logcat 更容易捞
            String b64 = Base64.encodeToString(json.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            final int chunk = 1800;
            int total = (b64.length() + chunk - 1) / chunk;
            for (int i = 0; i < total; i++) {
                int s = i * chunk;
                int e = Math.min(b64.length(), s + chunk);
                Log.i(TAG, "EARLY v1 part " + (i + 1) + "/" + total + " " + b64.substring(s, e));
            }
            Log.i(TAG, "EARLY v1 end stage=" + stage + " parts=" + total);
        } catch (Throwable t) {
            Log.w(TAG, "flushEarly failed: " + t);
        }
    }
}
