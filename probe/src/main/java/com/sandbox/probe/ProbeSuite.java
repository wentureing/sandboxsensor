package com.sandbox.probe;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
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
 *   （缺省 round：路径族 J* + 文件系统写入 F* + 诊断通道 D*）
 *
 * **两个读取源（2026-12-08）**：
 *   ① 磁盘 `getFilesDir()/probe-suite.txt`（第一行）
 *   ② `getprop debug.probe.suite`
 * **两者矛盾时以磁盘为准**，并打一条 `PROBE` 警告记录双方取值。
 *
 * 为什么不用 `SystemProperties.get()` 反射：它是隐藏 API，探针 targetSdk=35 且非
 * debuggable ⇒ 被 hidden-API 限制拒（容器内实测：getprop=diag 而探针读到 round）。
 * `getFilesDir()` 被容器重定向到沙箱是**无条件**的（与 pathFidelity 白名单无关），
 * adb 用 `run-as com.nextvm.app` 能写到同一路径。
 */
public final class ProbeSuite {

    public static final String PROP = "debug.probe.suite";
    /** 磁盘开关文件名（放在 getFilesDir() 下，容器内即沙箱 files/）。 */
    public static final String FILE_NAME = "probe-suite.txt";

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

    /**
     * 两个源都读，**磁盘优先**；矛盾时用磁盘值并打警告。
     */
    private static String readProp(Context ctx) {
        String fromFile = normalize(readFromFile(ctx));
        String fromProp = normalize(readFromGetprop());
        if (fromFile != null && fromProp != null && !fromFile.equals(fromProp)) {
            Log.w(TAG, "x4 suite conflict: disk=" + fromFile + " prop=" + fromProp
                    + " => use disk");
            return fromFile;
        }
        if (fromFile != null) return fromFile;
        if (fromProp != null) return fromProp;
        return "round";
    }

    /** 读 `getFilesDir()/probe-suite.txt` 第一行；容器内该目录就是沙箱。 */
    private static String readFromFile(Context ctx) {
        if (ctx == null) return null;
        try {
            File f = new File(ctx.getFilesDir(), FILE_NAME);
            if (!f.isFile()) return null;
            FileInputStream in = new FileInputStream(f);
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                return r.readLine();
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 读 `getprop`。不用 `SystemProperties.get()` 反射：隐藏 API 在高 targetSdk
     * 的非 debuggable 应用里被拒（容器内实测失效）。
     */
    private static String readFromGetprop() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"getprop", PROP});
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String line = r.readLine();
                r.close();
                p.waitFor();
                return line;
            } finally {
                p.destroy();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static String normalize(String s) {
        if (s == null) return null;
        String v = s.trim().toLowerCase();
        return v.isEmpty() ? null : v;
    }
}
