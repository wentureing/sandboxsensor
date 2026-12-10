package com.sandbox.probe;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 探针套件：**只跑本轮重点**，其余暂停（结果记 skipped，代码不删）。
 *
 * 选择方式（探针不自动执行，必须先显式启动）：
 *   adb shell setprop debug.probe.suite round|path|diag|all|none|&lt;首字母&gt;
 *   或写磁盘：getFilesDir()/probe-suite.txt（容器内即沙箱）
 *
 * **两个读取源，磁盘优先，矛盾时以磁盘为准**：
 *   ① 磁盘 `getFilesDir()/probe-suite.txt`
 *   ② `getprop debug.probe.suite`
 *
 * **2026-12-08 起 `getprop` 源临时停用**（[GETPROP_ENABLED] = false）：
 * 容器内实测 `getprop` 读到 X 而探针读到 round，需要先隔离是"exec 被拦"还是"磁盘读失败"。
 * 停用期间 [DIAG_FILE] 会记录两个源的原始结果与异常，供定位。
 */
public final class ProbeSuite {

    public static final String PROP = "debug.probe.suite";
    /** 磁盘开关文件名（放在 getFilesDir() 下，容器内即沙箱 files/）。 */
    public static final String FILE_NAME = "probe-suite.txt";
    /** 读取过程诊断（一次启动写一份，覆盖）—— 用来定位"为什么读到 round"。 */
    public static final String DIAG_FILE = "x4-suite-diag.txt";

    /** `getprop` 源临时停用（用户 2026-12-08 决定）。恢复时改 true。 */
    public static final boolean GETPROP_ENABLED = false;

    /**
     * 两个源都读不到时的默认套件。
     *
     * 2026-12-10 已改回 `round`（路径 J* / 写入 F* / 诊断 D*）。
     * 临时设成 `X` 的那一轮已完成使命：`X1`（跨 guest 调起）与 `X2`（via 开 bing）都验过，
     * 但 `X1`/`X2` 会因为 `startActivity(mark.via)` 持续制造 `ORPHAN` 和 via 误启动，
     * 不适合当默认（见记录-20261203 §17.7）。
     */
    private static final String DEFAULT_SUITE = "round";

    private static final String TAG = "PROBE";

    /** 本轮重点：路径（J）、写入（F）、诊断通道（D）。P/N 系列暂停。 */
    private static final Set<String> ROUND_PREFIXES =
            new HashSet<>(Arrays.asList("J", "F", "D"));

    /** null 表示"全选"。 */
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
            default:
                if ("X".equals(DEFAULT_SUITE)) {
                    return new ProbeSuite("x", new HashSet<>(Arrays.asList("X")));
                }
                return new ProbeSuite("round", new HashSet<>(ROUND_PREFIXES));
        }
    }

    public String name() {
        return name;
    }

    /** id 形如 "J02"；先按完整 id 匹配，再按大类首字母匹配。 */
    public boolean enabled(String id) {
        if (ids == null) return true;
        if (id == null || id.isEmpty()) return false;
        if (ids.contains(id)) return true;
        return ids.contains(id.substring(0, 1));
    }

    private static String readProp(Context ctx) {
        StringBuilder diag = new StringBuilder(256);
        String filesDir = "-";
        try {
            filesDir = ctx == null ? "ctx=null" : ctx.getFilesDir().getAbsolutePath();
        } catch (Throwable t) {
            filesDir = "threw:" + t.getClass().getSimpleName();
        }
        diag.append("ctx=").append(ctx == null ? "null" : ctx.getClass().getName()).append('\n');
        diag.append("filesDir=").append(filesDir).append('\n');

        String rawFile = readFromFile(ctx, diag);
        diag.append("rawFile=").append(rawFile == null ? "NULL" : "[" + rawFile + "]").append('\n');

        String rawProp = null;
        if (GETPROP_ENABLED) {
            rawProp = readFromGetprop(diag);
        } else {
            diag.append("getprop=DISABLED\n");
        }
        if (GETPROP_ENABLED) {
            diag.append("rawProp=").append(rawProp == null ? "NULL" : "[" + rawProp + "]").append('\n');
        }

        String fromFile = normalize(rawFile);
        String fromProp = normalize(rawProp);
        String decided;
        if (fromFile != null && fromProp != null && !fromFile.equals(fromProp)) {
            Log.w(TAG, "x4 suite conflict: disk=" + fromFile + " prop=" + fromProp + " => use disk");
            diag.append("conflict=1 decided=").append(fromFile).append('\n');
            decided = fromFile;
        } else if (fromFile != null) {
            diag.append("source=disk decided=").append(fromFile).append('\n');
            decided = fromFile;
        } else if (fromProp != null) {
            diag.append("source=prop decided=").append(fromProp).append('\n');
            decided = fromProp;
        } else {
            diag.append("source=default decided=X\n");
            decided = DEFAULT_SUITE;
        }
        writeDiag(ctx, diag.toString());
        return decided;
    }

    private static String readFromFile(Context ctx, StringBuilder diag) {
        if (ctx == null) {
            diag.append("readFromFile: ctx=null\n");
            return null;
        }
        try {
            File dir = ctx.getFilesDir();
            File f = new File(dir, FILE_NAME);
            diag.append("file=").append(f.getAbsolutePath())
                    .append(" exists=").append(f.exists())
                    .append(" isFile=").append(f.isFile())
                    .append(" size=").append(f.isFile() ? f.length() : -1).append('\n');
            if (!f.isFile()) return null;
            FileInputStream in = new FileInputStream(f);
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                return r.readLine();
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            diag.append("readFromFile threw ").append(t.getClass().getName())
                    .append(": ").append(t.getMessage()).append('\n');
            return null;
        }
    }

    private static String readFromGetprop(StringBuilder diag) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"getprop", PROP});
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String line = r.readLine();
                r.close();
                p.waitFor();
                diag.append("getprop.exit=").append(p.exitValue()).append('\n');
                return line;
            } finally {
                p.destroy();
            }
        } catch (Throwable t) {
            diag.append("getprop threw ").append(t.getClass().getName())
                    .append(": ").append(t.getMessage()).append('\n');
            return null;
        }
    }

    /** 把诊断写进 filesDir（覆盖写），容器 `COLLECT_OUT` / `CAT_OUT` 可直接读。 */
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
