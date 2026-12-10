package com.sandbox.probe;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 探针套件：**只跑本轮重点**，其余暂停（结果记 skipped，代码不删）。
 *
 * 读取顺序（**以读到内容为准**，第一个非空即采用）：
 *   ① 磁盘多路径探测：`probe-suite.txt`（见 [candidates]）
 *   ② 默认值 [DEFAULT_SUITE]
 * `getprop` 源已停用（[GETPROP_ENABLED] = false）。
 *
 * 每次启动把**每个候选路径的结果**写进 `x4-suite-diag.txt`（覆盖写），
 * 这样一次就能看出"到底哪个目录 app 读得到、adb 写得进"。
 */
public final class ProbeSuite {

    public static final String PROP = "debug.probe.suite";
    public static final String FILE_NAME = "probe-suite.txt";
    public static final String DIAG_FILE = "x4-suite-diag.txt";

    /** `getprop` 源停用（2026-12-08 用户决定）。恢复时改 true。 */
    public static final boolean GETPROP_ENABLED = false;

    /**
     * 两个源都读不到时的默认套件。2026-12-10 已改回 `round`。
     */
    private static final String DEFAULT_SUITE = "round";

    private static final String TAG = "PROBE";

    private static final Set<String> ROUND_PREFIXES =
            new HashSet<>(Arrays.asList("J", "F", "D"));

    private final Set<String> ids;
    private final String name;

    private ProbeSuite(String name, Set<String> ids) {
        this.name = name;
        this.ids = ids;
    }

    public static ProbeSuite current(Context ctx) {
        String v = readProp(ctx);
        switch (v) {
            case "all":
                return new ProbeSuite("all", null);
            case "none":
                return new ProbeSuite("none", new HashSet<>());
            case "path":
                return new ProbeSuite("path", new HashSet<>(Arrays.asList("J", "F")));
            case "diag":
                return new ProbeSuite("diag", new HashSet<>(Arrays.asList("D")));
            case "x":
                return new ProbeSuite("x", new HashSet<>(Arrays.asList("X")));
            default:
                if ("x".equals(DEFAULT_SUITE)) {
                    return new ProbeSuite("x", new HashSet<>(Arrays.asList("X")));
                }
                return new ProbeSuite("round", new HashSet<>(ROUND_PREFIXES));
        }
    }

    public String name() {
        return name;
    }

    public boolean enabled(String id) {
        if (ids == null) return true;
        if (id == null || id.isEmpty()) return false;
        if (ids.contains(id)) return true;
        return ids.contains(id.substring(0, 1));
    }

    /** 一条候选路径 + 它的来历（写进诊断，便于对上 adb 侧该往哪写）。 */
    private static final class Cand {
        final String label;
        final File dir;

        Cand(String label, File dir) {
            this.label = label;
            this.dir = dir;
        }
    }

    /**
     * 候选目录。**顺序即优先级**：先试正常私有目录，再试容器沙箱根、外部存储、公共临时目录。
     * 任何一个能读到非空第一行即采用（"以读到内容为准"）。
     */
    private static List<Cand> candidates(Context ctx) {
        List<Cand> out = new ArrayList<>();
        if (ctx == null) return out;
        add(out, "getFilesDir", safe(() -> ctx.getFilesDir()));
        add(out, "getCacheDir", safe(() -> ctx.getCacheDir()));
        add(out, "getNoBackupFilesDir", safe(() -> ctx.getNoBackupFilesDir()));
        add(out, "getCodeCacheDir", safe(() -> ctx.getCodeCacheDir()));
        add(out, "getDir(probe)", safe(() -> ctx.getDir("probe", Context.MODE_PRIVATE)));
        add(out, "getExternalFilesDir", safe(() -> ctx.getExternalFilesDir(null)));
        add(out, "getExternalCacheDir", safe(() -> ctx.getExternalCacheDir()));
        // 沙箱根（实例目录的上一级）—— 容器里 getFilesDir() = <root>/files，这里取 <root>
        File filesDir = safe(() -> ctx.getFilesDir());
        if (filesDir != null && filesDir.getParentFile() != null) {
            add(out, "filesDir.parent", filesDir.getParentFile());
            // 再上一级：<dataDir>/files/virtual 的父级
            File p2 = filesDir.getParentFile().getParentFile();
            if (p2 != null) add(out, "filesDir.parent2", p2);
        }
        // 公共路径（容器会把 /sdcard 重定向到沙箱；仍列出来，结果说明问题）
        add(out, "abs:/sdcard", new File("/sdcard"));
        add(out, "abs:/sdcard/Download", new File("/sdcard/Download"));
        add(out, "abs:/data/local/tmp", new File("/data/local/tmp"));
        add(out, "abs:containerFiles", new File("/data/user/0/com.nextvm.app/files"));
        return out;
    }

    private interface DirSupplier {
        File get() throws Throwable;
    }

    private static File safe(DirSupplier s) {
        try {
            return s.get();
        } catch (Throwable t) {
            return null;
        }
    }

    private static void add(List<Cand> out, String label, File dir) {
        if (dir != null) out.add(new Cand(label, dir));
    }

    private static String readProp(Context ctx) {
        StringBuilder diag = new StringBuilder(1024);
        diag.append("ctx=").append(ctx == null ? "null" : ctx.getClass().getName()).append('\n');

        String decided = null;
        String decidedLabel = null;
        for (Cand c : candidates(ctx)) {
            String path = new File(c.dir, FILE_NAME).getAbsolutePath();
            File f = new File(c.dir, FILE_NAME);
            boolean exists;
            boolean isFile;
            long size;
            try {
                exists = f.exists();
                isFile = f.isFile();
                size = isFile ? f.length() : -1L;
            } catch (Throwable t) {
                diag.append("[").append(c.label).append("] stat threw ")
                        .append(t.getClass().getSimpleName()).append('\n');
                continue;
            }
            diag.append("[").append(c.label).append("] path=").append(path)
                    .append(" exists=").append(exists)
                    .append(" isFile=").append(isFile)
                    .append(" size=").append(size);
            String raw = null;
            if (isFile) {
                raw = readFirstLine(f, diag);
                diag.append(" raw=").append(raw == null ? "NULL" : "[" + raw + "]");
            }
            diag.append('\n');
            if (decided == null) {
                String v = normalize(raw);
                if (v != null) {
                    decided = v;
                    decidedLabel = c.label;
                }
            }
        }

        String out;
        if (decided != null) {
            diag.append("source=disk:").append(decidedLabel).append(" decided=").append(decided).append('\n');
            out = decided;
            Log.i(TAG, "x4 suite from " + decidedLabel + " = " + decided);
        } else {
            diag.append("source=default decided=").append(DEFAULT_SUITE).append('\n');
            out = DEFAULT_SUITE;
        }
        writeDiag(ctx, diag.toString());
        return out;
    }

    private static String readFirstLine(File f, StringBuilder diag) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                return r.readLine();
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            diag.append(" readThrew=").append(t.getClass().getName())
                    .append(":").append(t.getMessage());
            return null;
        }
    }

    private static void writeDiag(Context ctx, String text) {
        if (ctx == null) return;
        try {
            File f = new File(ctx.getFilesDir(), DIAG_FILE);
            FileOutputStream out = new FileOutputStream(f, false);
            try {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "x4 diag write failed: " + t.getMessage());
        }
    }

    private static String normalize(String s) {
        if (s == null) return null;
        String v = s.trim().toLowerCase();
        return v.isEmpty() ? null : v;
    }
}
