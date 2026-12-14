package com.sandbox.probe;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Environment;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;

/**
 * 全量探针。
 *
 * 覆盖 06 文档 §8 的验收用例与 07 文档 §5 的「6 组入口」：
 *   Context / ApplicationInfo / PackageManager / java.io / libc(native) / 设备身份
 *
 * 设计约束：
 *   * 每条独立 try，单项失败不影响其余；
 *   * 只写 dataDir / files 下的文件，不污染设备；
 *   * 不申请任何敏感权限，保证「直接安装」与「容器内」行为可比。
 */
public final class ProbeRunner {

    private final Context ctx;
    private final String pkg;
    /**
     * 本轮只跑重点：默认 round（路径 J* / 写入 F* / 诊断 D*），其余记 skipped。
     *
     * 2026-12-08：**改为构造时读**（`ProbeSuite.current(ctx)`），因为它现在要读
     * `getFilesDir()/probe-suite.txt`（磁盘优先），字段初始化阶段还拿不到 ctx。
     */
    private final ProbeSuite suite;
    /** 收集出口（统一套件过滤与 skipped 记账）。 */
    private final ProbeSink sink;

    /** 探针启动时刻（elapsedRealtime），用于区分「时序未到」与「真的缺失」。 */
    private final long startedElapsedMs = android.os.SystemClock.elapsedRealtime();

    /** watchdog 的 stackdump 在 bind 后 +0.3s…+20s 分批写入；超过该阈值仍无才算缺失。 */
    private static final long STACKDUMP_WAIT_MS = 25_000L;

    public ProbeRunner(Context ctx) {
        this.ctx = ctx;
        this.pkg = ctx.getPackageName();
        this.suite = ProbeSuite.current(ctx);
        this.sink = new ProbeSink(suite);
    }

    public JSONObject run() throws Exception {
        probeContextDirs();
        probeExternal();
        probeApplicationInfo();
        probePackageManager();
        probeIdentity();
        probeLiteralPaths();
        probeCanonical();
        probeJavaIo();
        probeDevice();
        // ---- 新增 7 个大类（与上面 10 类维度互不重叠）----
        probeProcStat();   // P01-P04  /proc 进程与 UID 视角
        probeMaps();       // P05-P08  maps 内容分析
        probeSoLoad();     // P09-P12  SO 加载链路（验证 B1）
        probeCrossPkg();   // P13-P16  跨包可见性 / 逃逸面
        probeSysProps();   // P17-P19  JVM 系统属性
        probeFd();         // P20-P21  fd 视图（已打开 fd 的真实路径）
        probeFs();         // F01-F08  文件系统读写能力（验 mkdir/opendir/rename/unlink 重定向）
        probeMount();      // P22-P23  mountinfo
        probeUiEntries();  // P24-P27  uiprobe（PopupWindow / 子窗口，来自 UiProbe）
        probeNative();
        probeLibAllowApplied();
        probeDiagWriteSafe();   // H6：诊断路径豁免是否生效
        probeLoadMonitor();     // H7：加载监视与 .init_array 时序量化
        probePatchPasses();     // H8：patch pass 次数与空跑率（验去抖）
        probeNotification();    // P29：通知链路（验容器 NotifPolicy 的 forward / block）
        probeDiag();

        JSONObject root = new JSONObject();
        root.put("schema", 1);
        root.put("suite", suite.name());
        root.put("mode", detectMode());
        root.put("packageName", pkg);
        root.put("env", Report.env(ctx));   // 环境快照：探针看到的 vs 期望的（判据在外部脚本）
        root.put("timeline", Report.timeline());
        root.put("provider", Report.providerEntries());
        root.put("webext", Report.webextEntries());
        root.put("entries", sink.entries);
        return root;
    }

    // ---------------------------------------------------------------- diag (D)

    /**
     * D01-D05：诊断通道是否按预期产出。
     *
     * 命名规则与 core:common 的 DiagFiles 保持一致（探针不依赖 core:common，
     * 规范文本在 DiagFiles 的 KDoc 里作为唯一来源）。
     */
    private void probeDiag() {
        DiagProbes.run(ctx, sink, startedElapsedMs);
    }
    // ---------------------------------------------------------------- context

    private void probeContextDirs() {
        put("J01", "context", "getDataDir", () -> ctx.getDataDir().getAbsolutePath());
        put("J02", "context", "getFilesDir", () -> {
            File f = ctx.getFilesDir();
            return f.getAbsolutePath() + " exists=" + f.exists() + " canWrite=" + f.canWrite();
        });
        put("J03", "context", "getCacheDir", () -> String.valueOf(ctx.getCacheDir()));
        put("J04", "context", "getCodeCacheDir", () -> String.valueOf(ctx.getCodeCacheDir()));
        put("J05", "context", "getNoBackupFilesDir", () -> String.valueOf(ctx.getNoBackupFilesDir()));
        put("J06", "context", "getDir(probe)", () -> String.valueOf(ctx.getDir("probe", Context.MODE_PRIVATE)));
        put("J07", "context", "getDatabasePath+sqlite", () -> {
            File dbFile = ctx.getDatabasePath("probe.db");
            SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
            try {
                db.execSQL("CREATE TABLE IF NOT EXISTS t(v TEXT)");
                db.execSQL("INSERT INTO t VALUES('probe')");
                try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM t", null)) {
                    c.moveToFirst();
                    return dbFile.getAbsolutePath() + " rows=" + c.getInt(0);
                }
            } finally {
                db.close();
            }
        });
    }

    private void probeExternal() {
        put("J08", "external", "getExternalFilesDir", () -> String.valueOf(ctx.getExternalFilesDir(null)));
        put("J09", "external", "getExternalFilesDirs.count", () -> {
            File[] fs = ctx.getExternalFilesDirs(null);
            return String.valueOf(fs == null ? -1 : fs.length);
        });
        put("J10", "external", "getExternalCacheDir", () -> String.valueOf(ctx.getExternalCacheDir()));
        put("J11", "external", "getExternalMediaDirs[0]", () -> {
            File[] fs = ctx.getExternalMediaDirs();
            return (fs == null || fs.length == 0) ? "null" : fs[0].getAbsolutePath();
        });
        put("J12", "external", "getObbDir", () -> String.valueOf(ctx.getObbDir()));
        put("J13", "external", "Environment.getExternalStorageDirectory",
                () -> String.valueOf(Environment.getExternalStorageDirectory()));
    }

    private void probeApplicationInfo() {
        put("J14", "appinfo", "dataDir", () -> ctx.getApplicationInfo().dataDir);
        put("J15", "appinfo", "sourceDir", () -> {
            String p = ctx.getApplicationInfo().sourceDir;
            return p + " exists=" + new File(p).exists() + " canRead=" + new File(p).canRead();
        });
        put("J16", "appinfo", "nativeLibraryDir", () -> {
            String p = ctx.getApplicationInfo().nativeLibraryDir;
            return p + " exists=" + (p != null && new File(p).exists());
        });
        put("J17", "appinfo", "splitSourceDirs", () -> {
            String[] s = ctx.getApplicationInfo().splitSourceDirs;
            return s == null ? "null" : (s.length + ":" + String.join(",", s));
        });
        put("J18", "appinfo", "deviceProtectedDataDir", () -> String.valueOf(ctx.getApplicationInfo().deviceProtectedDataDir));
    }

    private void probePackageManager() {
        put("J19", "pm", "getApplicationInfo.dataDir", () -> {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return ai.dataDir + " uid=" + ai.uid;
        });
        put("J20", "pm", "getPackageInfo", () -> {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            return "versionName=" + pi.versionName + " versionCode=" + pi.getLongVersionCode()
                    + " targetSdk=" + pi.applicationInfo.targetSdkVersion;
        });
        put("J21", "pm", "getInstalledPackages.count",
                () -> String.valueOf(ctx.getPackageManager().getInstalledPackages(0).size()));
    }

    private void probeIdentity() {
        put("J22", "identity", "myUid vs appInfo.uid", () -> {
            int my = Process.myUid();
            int official = ctx.getApplicationInfo().uid;
            return "myUid=" + my + " officialUid=" + official + " equal=" + (my == official);
        });
        put("J23", "identity", "pid/tid/process", () ->
                "pid=" + Process.myPid() + " tid=" + Process.myTid() + " process=" + Report.currentProcessName());
        put("J24", "identity", "Build", () ->
                "MANUFACTURER=" + Build.MANUFACTURER + " MODEL=" + Build.MODEL
                        + " SDK=" + Build.VERSION.SDK_INT + " RELEASE=" + Build.VERSION.RELEASE
                        + " FINGERPRINT=" + Build.FINGERPRINT);
        put("J25", "identity", "SELinux context", () -> readText(new File("/proc/self/attr/current"), 256));
    }

    // ------------------------------------------------------------ literal path

    private void probeLiteralPaths() {
        put("J26", "literal", "/data/data/<pkg>/files", () -> literalRoundTrip("/data/data/" + pkg));
        put("J27", "literal", "/data/user/0/<pkg>/files", () -> literalRoundTrip("/data/user/0/" + pkg));
        put("J28", "literal", "exists(/data/data/<pkg>)",
                () -> String.valueOf(new File("/data/data/" + pkg).exists()));
        put("J29", "literal", "listFiles(/data/data/<pkg>)", () -> {
            String[] names = new File("/data/data/" + pkg).list();
            return names == null ? "null" : (names.length + ":" + String.join(",", names));
        });
    }

    private String literalRoundTrip(String root) throws Exception {
        File dir = new File(root, "files");
        boolean mk = dir.exists() || dir.mkdirs();
        File f = new File(dir, "literal.txt");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write("literal".getBytes("UTF-8"));
        }
        byte[] buf = new byte[32];
        int n;
        try (FileInputStream fis = new FileInputStream(f)) {
            n = fis.read(buf);
        }
        return "mkdirs=" + mk + " exists=" + f.exists() + " read=" + new String(buf, 0, Math.max(n, 0), "UTF-8")
                + " path=" + f.getAbsolutePath();
    }

    private void probeCanonical() {
        put("J30", "canonical", "filesDir canonical vs absolute", () -> {
            File f = ctx.getFilesDir();
            return "absolute=" + f.getAbsolutePath() + " canonical=" + f.getCanonicalPath();
        });
        put("J31", "canonical", "not-exist literal canonical",
                () -> new File("/data/user/0/" + pkg + "/files/not_exist_probe").getCanonicalPath());
    }

    private void probeJavaIo() {
        put("J32", "javaio", "filesDir.listFiles.count", () -> {
            File[] fs = ctx.getFilesDir().listFiles();
            return fs == null ? "null" : String.valueOf(fs.length);
        });
        put("J33", "javaio", "SharedPreferences file", () -> {
            SharedPreferences sp = ctx.getSharedPreferences("probe_prefs", Context.MODE_PRIVATE);
            sp.edit().putString("k", "v").commit();
            File f = new File(ctx.getDataDir(), "shared_prefs/probe_prefs.xml");
            return f.getAbsolutePath() + " exists=" + f.exists();
        });
        put("J34", "javaio", "dataDir.list.count", () -> {
            File[] fs = ctx.getDataDir().listFiles();
            if (fs == null) {
                return "null";
            }
            List<String> names = new java.util.ArrayList<>();
            for (File f : fs) {
                names.add(f.getName());
            }
            java.util.Collections.sort(names);
            return names.size() + ":" + String.join(",", names);
        });
    }

    private void probeDevice() {
        put("J35", "device", "pageSize", () -> {
            // 通过 native 侧不可用，这里用反射读 Os.sysconf? 简化：读 /proc/self/smaps 不必要，
            // 直接给出 Build 层面的信息，page size 由 native N13 报告。
            return "SUPPORTED_ABIS=" + String.join(",", Build.SUPPORTED_ABIS);
        });
        put("J36", "device", "supported 64bit abis",
                () -> String.join(",", Build.SUPPORTED_64_BIT_ABIS));
    }

    // ------------------------------------------------- proc/uid 视角（新大类）

    /**
     * 新大类 #1：/proc 的进程与 UID 视角。
     * 与既有 identity 类的区别：identity 走 Java API（Process.myUid），
     * 这里直接读内核 /proc 文件，能看到「容器没有代理到的地方」。
     */
    private void probeProcStat() {
        put("P01", "procstat", "/proc/self/status Uid/Gid", () -> {
            StringBuilder sb = new StringBuilder();
            for (String line : readText(new File("/proc/self/status"), 8192).split("\n")) {
                if (line.startsWith("Uid:") || line.startsWith("Gid:")
                        || line.startsWith("Groups:") || line.startsWith("NSpid:")) {
                    sb.append(line.trim().replaceAll("\\s+", " ")).append(" | ");
                }
            }
            return sb.toString();
        });
        put("P02", "procstat", "/proc/self/cmdline", () -> {
            byte[] b = new byte[512];
            int n;
            try (FileInputStream fis = new FileInputStream("/proc/self/cmdline")) {
                n = fis.read(b);
            }
            if (n <= 0) {
                return "empty";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < n; i++) {
                char c = (char) (b[i] & 0xff);
                sb.append(c == '\0' ? ' ' : c);
            }
            return sb.toString().trim();
        });
        put("P03", "procstat", "same-uid process count", () -> {
            // 对应公开检测手段 1（AntiVirtualApp：ps | grep <uid_name>）
            int myUid = Process.myUid();
            int count = 0;
            StringBuilder names = new StringBuilder();
            File[] procs = new File("/proc").listFiles();
            if (procs == null) {
                return "cannot list /proc";
            }
            for (File p : procs) {
                String pid = p.getName();
                boolean numeric = pid.length() > 0;
                for (int i = 0; i < pid.length(); i++) {
                    if (pid.charAt(i) < '0' || pid.charAt(i) > '9') {
                        numeric = false;
                        break;
                    }
                }
                if (!numeric) {
                    continue;
                }
                try {
                    String st = readText(new File(p, "status"), 2048);
                    String uidLine = null;
                    String nameLine = null;
                    for (String l : st.split("\n")) {
                        if (l.startsWith("Uid:")) {
                            uidLine = l.trim();
                        } else if (l.startsWith("Name:")) {
                            nameLine = l.trim();
                        }
                    }
                    // /proc/<pid>/status 的 Uid 行是 tab 分隔：`Uid:\t10309\t10309...`
                    // 用空白分割后逐字段比较，否则 indexOf(" <uid> ") 永远匹配不到。
                    boolean uidMatch = false;
                    if (uidLine != null) {
                        String[] f = uidLine.split("\\s+");
                        for (int i = 1; i < f.length; i++) {
                            if (String.valueOf(myUid).equals(f[i])) {
                                uidMatch = true;
                                break;
                            }
                        }
                    }
                    if (uidMatch) {
                        count++;
                        if (names.length() < 140) {
                            names.append(nameLine).append(";");
                        }
                    }
                } catch (Throwable ignore) {
                    // 其他进程的 status 可能不可读，忽略
                }
            }
            return "myUid=" + myUid + " count=" + count + " names=" + names;
        });
        put("P04", "procstat", "/proc/self/task thread count", () -> {
            File task = new File("/proc/self/task");
            String[] list = task.list();
            return "threads=" + (list == null ? -1 : list.length);
        });
    }

    // -------------------------------------------------- maps 内容（新大类）

    /**
     * 新大类 #2：/proc/self/maps 的「内容」而不是「可读性」。
     * native 的 N10 只验证能读到 maps；这里分析内容暴露了什么。
     */
    private void probeMaps() {
        put("P05", "maps", "host pkg hits in maps", () -> {
            String maps = readText(new File("/proc/self/maps"), 1 << 20);
            int total = 0;
            int hostHit = 0;
            int sandboxHit = 0;
            for (String line : maps.split("\n")) {
                if (line.isEmpty()) {
                    continue;
                }
                total++;
                if (line.contains("com.nextvm.app")) {
                    hostHit++;
                }
                if (line.contains("/virtual/")) {
                    sandboxHit++;
                }
            }
            return "lines=" + total + " hostHits=" + hostHit + " sandboxHits=" + sandboxHit;
        });
        put("P06", "maps", "so paths sample", () -> {
            String maps = readText(new File("/proc/self/maps"), 1 << 20);
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (String line : maps.split("\n")) {
                int idx = line.indexOf('/');
                if (idx < 0) {
                    continue;
                }
                String path = line.substring(idx).trim();
                if (!path.endsWith(".so")) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(" ;; ");
                }
                sb.append(path);
                if (++shown >= 4) {
                    break;
                }
            }
            return sb.length() == 0 ? "none" : sb.toString();
        });
        put("P07", "maps", "readlink /proc/self/exe", () -> {
            File exe = new File("/proc/self/exe");
            return exe.getCanonicalPath();
        });
        put("P08", "maps", "smaps readable", () -> {
            File smaps = new File("/proc/self/smaps");
            boolean canRead = smaps.canRead();
            String head = canRead ? readText(smaps, 200) : "";
            return "canRead=" + canRead + " headLen=" + head.length();
        });
    }

    // ------------------------------------------------ SO 加载链路（新大类）

    /**
     * 新大类 #3：SO 加载链路，用于验证 B1（虚路径方案）。
     */
    private void probeSoLoad() {
        put("P09", "soload", "findLibrary(probe)", () -> {
            // ClassLoader.findLibrary(String) 是 protected，必须反射调用
            java.lang.reflect.Method m =
                    ClassLoader.class.getDeclaredMethod("findLibrary", String.class);
            m.setAccessible(true);
            Object found = m.invoke(getClass().getClassLoader(), "probe");
            return String.valueOf(found);
        });
        put("P10", "soload", "mapLibraryName", () -> System.mapLibraryName("probe"));
        put("P11", "soload", "nativeLibraryDir exists", () -> {
            String p = ctx.getApplicationInfo().nativeLibraryDir;
            File d = p == null ? null : new File(p);
            String[] list = d == null ? null : d.list();
            return p + " exists=" + (d != null && d.exists())
                    + " files=" + (list == null ? -1 : list.length);
        });
        put("P12", "soload", "System.load(own so by abs path)", () -> {
            // 用 nativeLibraryDir 拼出真实 so 的绝对路径再 load，
            // 验证「绝对路径 dlopen」这条路在容器里是否可用（B1 的前置条件）。
            String dir = ctx.getApplicationInfo().nativeLibraryDir;
            if (dir == null) {
                return "nativeLibraryDir=null";
            }
            File so = new File(dir, "libprobe.so");
            if (!so.exists()) {
                return "libprobe.so missing in " + dir;
            }
            System.load(so.getAbsolutePath());
            return "loaded=" + so.getAbsolutePath();
        });
    }

    // -------------------------------------------- 跨包可见性（新大类）

    /**
     * 新大类 #4：从容器内能看见多少「不该看见」的东西。
     * 这是逃逸面的直接测量，与 literal 类（自己的路径）完全不同。
     */
    private void probeCrossPkg() {
        put("P13", "crosspkg", "host package visible via PM", () -> {
            try {
                ctx.getPackageManager().getPackageInfo("com.nextvm.app", 0);
                return "visible";
            } catch (Throwable t) {
                return "hidden: " + t.getClass().getSimpleName();
            }
        });
        put("P14", "crosspkg", "installedPackages contains host", () -> {
            List<android.content.pm.PackageInfo> all =
                    ctx.getPackageManager().getInstalledPackages(0);
            int hostCount = 0;
            for (android.content.pm.PackageInfo pi : all) {
                if (pi.packageName != null && pi.packageName.contains("nextvm")) {
                    hostCount++;
                }
            }
            return "total=" + all.size() + " hostEntries=" + hostCount;
        });
        put("P15", "crosspkg", "/data/data listable", () -> {
            File d = new File("/data/data");
            String[] names = d.list();
            return "canList=" + (names != null) + " count=" + (names == null ? -1 : names.length);
        });
        put("P16", "crosspkg", "stat host data dir", () -> {
            File host = new File("/data/data/com.nextvm.app");
            return "exists=" + host.exists() + " canRead=" + host.canRead();
        });

        // X1（2026-11-27）：跨应用启动 —— 容器内 A 打开 B 的最小判据。
        // **前置守卫**：目标必须已在容器内安装，否则 startActivity 会落到容器外的真实 app
        // （实测 mark.via 未装进容器时会把真 via 拉起来，且 BinderWrap 不改写）。
        // 未安装时记 skipped（不是 ok）：否则"没跑"会被算成"通过"。
        final String xTarget = "mark.via";
        if (!isGuestInstalledInContainer(xTarget)) {
            putSkipped("X1.cross_guest_start", "crosspkg", "startActivity to another guest",
                    "SKIPPED (not installed in container: " + xTarget + ")");
            putSkipped("X2.open_url_in_via", "crosspkg", "让容器内 via 打开 URL（隐式 ACTION_VIEW + data）",
                    "SKIPPED (not installed in container: " + xTarget + ")");
        } else {
            put("X1.cross_guest_start", "crosspkg", "startActivity to another guest", () -> {
                final String target = xTarget;
                final String targetAct = "mark.via.Shell";
                try {
                    android.content.Intent i = new android.content.Intent();
                    i.setClassName(target, targetAct);
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "dispatched target=" + target + "/" + targetAct;
                } catch (Throwable t) {
                    return "THREW " + t.getClass().getSimpleName() + ": " + t.getMessage();
                }
            });

            // X2：跨应用 + 传参 + 隐式 intent —— 让容器内 via 打开指定 URL。
            // 三件事一起验：①能否派发到另一个 guest（不走容器外）②隐式 ACTION_VIEW 是否被虚拟 PM 解析
            // ③URI 作为 data 能否到达目标。用 setPackage 限定目标，避免落到系统浏览器。
            put("X2.open_url_in_via", "crosspkg", "让容器内 via 打开 URL（隐式 ACTION_VIEW + data）", () -> {
                final String target = xTarget;
                final String url = "https://www.bing.com";
                try {
                    android.content.Intent i =
                            new android.content.Intent(android.content.Intent.ACTION_VIEW);
                    i.setData(android.net.Uri.parse(url));
                    i.setPackage(target);
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    return "dispatched action=VIEW data=" + url + " pkg=" + target;
                } catch (Throwable t) {
                    return "THREW " + t.getClass().getSimpleName() + ": " + t.getMessage();
                }
            });
        }
    }

    /** guest 是否已安装进容器：看容器实例目录下有没有 `<pkg>_<ts>`。 */
    private static boolean isGuestInstalledInContainer(String pkg) {
        java.io.File root = new java.io.File("/data/user/0/com.nextvm.app/files/virtual/data");
        String[] dirs = root.list();
        if (dirs == null) {
            return false;
        }
        for (String d : dirs) {
            if (d.startsWith(pkg + "_")) {
                return true;
            }
        }
        return false;
    }

    // --------------------------------------- Java 系统属性（新大类）

    /**
     * 新大类 #5：JVM 系统属性。容器会改 Context/文件，但经常忘记改这些，
     * 它们是「一行 println 就能暴露宿主」的典型。
     */
    private void probeSysProps() {
        put("P17", "prop", "java.class.path", () -> System.getProperty("java.class.path"));
        put("P18", "prop", "java.library.path", () -> {
            String v = System.getProperty("java.library.path");
            return v == null ? "null" : (v.length() > 300 ? v.substring(0, 300) + "..." : v);
        });
        put("P19", "prop", "java.vm.name + user.dir", () ->
                "vm=" + System.getProperty("java.vm.name")
                        + " userDir=" + System.getProperty("user.dir"));
    }

    // ------------------------------------------ fd 视图（新大类）

    /**
     * 新大类 #6：/proc/self/fd。打开的 fd 指向的真实路径，
     * 是「路径翻译是否彻底」的照妖镜——翻译只在 open 时刻发生，
     * 已经打开的 fd 会直接暴露物理路径。
     */
    private void probeFd() {
        put("P20", "fd", "fd count", () -> {
            String[] list = new File("/proc/self/fd").list();
            return "count=" + (list == null ? -1 : list.length);
        });
        put("P21", "fd", "fd targets sample", () -> {
            File dir = new File("/proc/self/fd");
            String[] list = dir.list();
            if (list == null) {
                return "cannot list";
            }
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (String name : list) {
                try {
                    String target = new File(dir, name).getCanonicalPath();
                    if (sb.length() > 0) {
                        sb.append(" ;; ");
                    }
                    sb.append(name).append("->").append(target);
                    if (++shown >= 5) {
                        break;
                    }
                } catch (Throwable ignore) {
                    // fd 可能在遍历时被关闭
                }
            }
            return sb.toString();
        });
    }

    /**
     * F01-F08：文件系统读写能力。
     *
     * 覆盖容器 path-redirection 必须处理的四类操作：
     *   mkdir（目录创建）/ opendir（目录列举）/ rename（重命名）/ unlink（删除）。
     * 前三条任一缺失 -> 应用"写了却看不到"；unlink 缺失 -> 删到宿主真实文件。
     *
     * 两个根同时测：
     *   sandboxRoot = getExternalFilesDir()            期望落在沙箱
     *   hostRoot    = .../Android/data/<getOpPackageName>/files  期望也被兜底重定向
     */
    private void probeFs() {
        File sandboxRoot = ctx.getExternalFilesDir("fsprobe");
        String opPkg = ctx.getOpPackageName();
        File hostRoot = new File(
                android.os.Environment.getExternalStorageDirectory(),
                "Android/data/" + opPkg + "/files/fsprobe");

        put("F01", "fs", "sandboxRoot path", () ->
                sandboxRoot == null ? "null" : sandboxRoot.getAbsolutePath());
        put("F02", "fs", "hostRoot path", () -> hostRoot.getAbsolutePath());

        put("F03", "fs", "mkdir vs mkdirs", () -> {
            String r1 = sandboxRoot == null ? "skip" : String.valueOf(sandboxRoot.mkdir());
            String r2 = sandboxRoot == null ? "skip" : String.valueOf(sandboxRoot.mkdirs());
            return "mkdir=" + r1 + " mkdirs=" + r2 + " exists="
                    + (sandboxRoot != null && sandboxRoot.isDirectory());
        });

        put("F04", "fs", "write+read", () -> {
            if (sandboxRoot == null) return "skip";
            sandboxRoot.mkdirs();
            File f = new File(sandboxRoot, "a.txt");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                out.write("hello-fsprobe".getBytes("UTF-8"));
            }
            String back;
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[64];
                int n = in.read(buf);
                back = n <= 0 ? "" : new String(buf, 0, n, "UTF-8");
            }
            return "len=" + f.length() + " content=" + back;
        });

        put("F05", "fs", "listFiles sees it", () -> {
            if (sandboxRoot == null) return "skip";
            String[] names = sandboxRoot.list();
            return "names=" + (names == null ? "null" : java.util.Arrays.toString(names));
        });

        put("F06", "fs", "renameTo", () -> {
            if (sandboxRoot == null) return "skip";
            File a = new File(sandboxRoot, "a.txt");
            File b = new File(sandboxRoot, "b.txt");
            boolean ok = a.renameTo(b);
            String[] names = sandboxRoot.list();
            return "ok=" + ok + " aExists=" + a.exists() + " bExists=" + b.exists()
                    + " names=" + (names == null ? "null" : java.util.Arrays.toString(names));
        });

        put("F07", "fs", "delete", () -> {
            if (sandboxRoot == null) return "skip";
            File b = new File(sandboxRoot, "b.txt");
            boolean ok = b.delete();
            return "deleted=" + ok + " stillExists=" + b.exists();
        });

        put("F08", "fs", "hostRoot mkdir probe", () -> {
            // 走"宿主形态"的路径：若容器兜底，应被重定向到沙箱；若否，会真的建在宿主
            boolean made = hostRoot.exists() || hostRoot.mkdirs();
            String[] names = hostRoot.list();
            return "path=" + hostRoot.getAbsolutePath()
                    + " made=" + made
                    + " list=" + (names == null ? "null" : java.util.Arrays.toString(names));
        });

        // ---- F09-F14：复刻 via 离线列表（ha/e.f + ha/e.e）的完整判断链 ----
        // 真机对照用的证据链：哪一条坏，就对应哪一个 hook 没生效。
        //   F09 写入侧目录        -> getExternalFilesDir("offline") 能否建目录+写文件
        //   F10 六项判断          -> 复刻 ha/e.f 的 canRead/exists/isFile/listFiles/length/lastModified
        //   F11 读取侧宿主形态    -> getOpPackageName() 拼出来的路径能否列到同一批文件
        //   F12 MediaStore 查询   -> 复刻 ha/e.e 的 content://media/external/file
        //   F13 mime/扩展名判定   -> 复刻 ha/e.d 的 mht/pdf 判定
        //   F14 file:// Uri 链路  -> Uri.fromFile -> getPath -> new File -> exists/length

        put("F09", "fs", "offline dir write", () -> {
            try {
                File offline = ctx.getExternalFilesDir("offline");
                if (offline == null) return "getExternalFilesDir(offline)=null";
                boolean made = offline.exists() || offline.mkdirs();
                File mht = new File(offline, "probe-a.mht");
                File txt = new File(offline, "probe-b.txt");
                try (FileOutputStream o1 = new FileOutputStream(mht)) {
                    o1.write("<html><body>probe-a</body></html>".getBytes("UTF-8"));
                }
                try (FileOutputStream o2 = new FileOutputStream(txt)) {
                    o2.write("probe-b".getBytes("UTF-8"));
                }
                return "path=" + offline.getAbsolutePath()
                        + " made=" + made
                        + " mhtLen=" + mht.length()
                        + " txtLen=" + txt.length();
            } catch (Throwable t) {
                return "EX " + t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        });

        put("F10", "fs", "via-filter replica", () -> {
            try {
                File offline = ctx.getExternalFilesDir("offline");
                if (offline == null) return "offline=null";
                // 复刻 ha/e.f 对目录本身的三个判断
                StringBuilder sb = new StringBuilder();
                sb.append("dir.canRead=").append(offline.canRead());
                sb.append(" dir.exists=").append(offline.exists());
                sb.append(" dir.isFile=").append(offline.isFile());
                File[] files = offline.listFiles();
                sb.append(" listFiles=").append(files == null ? "null" : String.valueOf(files.length));
                if (files != null) {
                    for (File f : files) {
                        // 复刻 ha/e.f 循环体里对每个条目的取值
                        sb.append(" [").append(f.getName())
                                .append(" len=").append(f.length())
                                .append(" mtime=").append(f.lastModified())
                                .append(" canRead=").append(f.canRead())
                                .append(" isFile=").append(f.isFile())
                                .append("]");
                    }
                }
                return sb.toString();
            } catch (Throwable t) {
                return "EX " + t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        });

        put("F11", "fs", "host-form list (via read side)", () -> {
            try {
                File hostOffline = new File(
                        Environment.getExternalStorageDirectory(),
                        "Android/data/" + opPkg + "/files/offline");
                String[] names = hostOffline.list();
                File[] files = hostOffline.listFiles();
                StringBuilder sb = new StringBuilder();
                sb.append("opPkg=").append(opPkg);
                sb.append(" path=").append(hostOffline.getAbsolutePath());
                sb.append(" exists=").append(hostOffline.exists());
                sb.append(" list=").append(names == null ? "null" : java.util.Arrays.toString(names));
                if (files != null) {
                    for (File f : files) {
                        sb.append(" [").append(f.getName())
                                .append(" len=").append(f.length()).append("]");
                    }
                }
                return sb.toString();
            } catch (Throwable t) {
                return "EX " + t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        });

        put("F12", "fs", "MediaStore query (via ha/e.e)", () -> {
            android.database.Cursor c = null;
            try {
                android.net.Uri uri = android.provider.MediaStore.Files.getContentUri("external");
                String[] proj = {"_id", "_display_name", "date_added", "mime_type", "_size", "relative_path"};
                c = ctx.getContentResolver().query(
                        uri, proj, "relative_path like ?", new String[]{"%"}, "date_added DESC");
                if (c == null) return "uri=" + uri + " cursor=null";
                StringBuilder sb = new StringBuilder();
                sb.append("uri=").append(uri).append(" count=").append(c.getCount());
                int shown = 0;
                while (c.moveToNext() && shown < 5) {
                    sb.append(" [").append(c.getString(1))
                            .append(" size=").append(c.getLong(4))
                            .append(" mime=").append(c.getString(3))
                            .append(" path=").append(c.getString(5))
                            .append("]");
                    shown++;
                }
                // 另外单独统计「有没有 .mht」
                return sb.toString();
            } catch (Throwable t) {
                return "EX " + t.getClass().getSimpleName() + ": " + t.getMessage();
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) { }
            }
        });

        put("F13", "fs", "mime/ext verdict (via ha/e.d)", () -> {
            try {
                File offline = ctx.getExternalFilesDir("offline");
                if (offline == null) return "offline=null";
                File[] files = offline.listFiles();
                if (files == null) return "listFiles=null";
                StringBuilder sb = new StringBuilder();
                for (File f : files) {
                    String name = f.getName();
                    int dot = name.lastIndexOf('.');
                    String ext = dot < 0 ? null : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
                    String mime = null;
                    try {
                        mime = ctx.getContentResolver().getType(android.net.Uri.fromFile(f));
                    } catch (Throwable ignored) {
                    }
                    boolean isMht = "multipart/related".equals(mime) && "mht".equals(ext);
                    boolean isPdf = "application/pdf".equals(mime) && "pdf".equals(ext);
                    // ha/e.d 的判定：既非 mht 也非 pdf 时返回 null（条目被丢）
                    sb.append(" [").append(name)
                            .append(" ext=").append(ext)
                            .append(" mime=").append(mime)
                            .append(" isMht=").append(isMht)
                            .append(" isPdf=").append(isPdf)
                            .append(" keep=").append(isMht || isPdf || mime == null)
                            .append("]");
                }
                return sb.toString();
            } catch (Throwable t) {
                return "EX " + t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        });

        put("F14", "fs", "file uri chain (via ha/e.f)", () -> {
            try {
                File offline = ctx.getExternalFilesDir("offline");
                if (offline == null) return "offline=null";
                File[] files = offline.listFiles();
                if (files == null || files.length == 0) return "no entries";
                StringBuilder sb = new StringBuilder();
                for (File f : files) {
                    android.net.Uri u = android.net.Uri.fromFile(f);
                    String p = u.getPath();
                    File back = p == null ? null : new File(p);
                    sb.append(" [uri=").append(u.getScheme()).append("://")
                            .append(" path=").append(p)
                            .append(" exists=").append(back != null && back.exists())
                            .append(" len=").append(back == null ? -1 : back.length())
                            .append("]");
                }
                return sb.toString();
            } catch (Throwable t) {
                return "EX " + t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        });
    }

    // ---------------------------------------- 挂载表（新大类）

    /**
     * 新大类 #7：/proc/self/mountinfo。容器若用 mount namespace 伪装路径，
     * 这里会留下痕迹；反之如果有不该出现在沙箱里的挂载点，也在这里暴露。
     */
    private void probeMount() {
        put("P22", "mount", "mountinfo readable", () -> {
            File f = new File("/proc/self/mountinfo");
            boolean canRead = f.canRead();
            int lines = 0;
            if (canRead) {
                String s = readText(f, 1 << 20);
                for (String l : s.split("\n")) {
                    if (!l.isEmpty()) {
                        lines++;
                    }
                }
            }
            return "canRead=" + canRead + " lines=" + lines;
        });
        put("P23", "mount", "sandbox mount points", () -> {
            File f = new File("/proc/self/mountinfo");
            if (!f.canRead()) {
                return "unreadable";
            }
            String s = readText(f, 1 << 20);
            int sandbox = 0;
            StringBuilder sb = new StringBuilder();
            for (String l : s.split("\n")) {
                if (l.contains("com.nextvm.app") || l.contains("/virtual/")) {
                    sandbox++;
                    if (sb.length() < 200) {
                        int idx = l.indexOf(" - ");
                        sb.append(idx > 0 ? l.substring(idx) : l).append(" ;; ");
                    }
                }
            }
            return "sandboxMounts=" + sandbox + " " + sb;
        });
    }

    /**
     * 合并 UiProbe 在 UI 线程采到的结果（PopupWindow / 子窗口，uiprobe 大类 P24-P27）。
     * 必须在 ProbeActivity 里先跑过 UiProbe.run()，否则这些项会记 skipped。
     */
    private void probeUiEntries() {
        // UiProbe 已改到 onWindowFocusChanged（主线程）执行；这里最多等 3s 让它跑完。
        for (int i = 0; i < 60 && !UiProbe.isDone(); i++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        JSONArray ui = null;
        try {
            ui = UiProbe.takeEntries();
        } catch (Throwable ignored) {
            // 落到下面统一记账，绝不静默消失
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (ui != null) {
            synchronized (sink.entries) {
                for (int i = 0; i < ui.length(); i++) {
                    try {
                        JSONObject o = ui.getJSONObject(i);
                        sink.entries.put(o);
                        seen.add(o.optString("id"));
                    } catch (Throwable ignored) {
                        // 单条失败不影响其余
                    }
                }
            }
        }
        // 缺项必须显式记账：同一 suite 两轮运行的项数不能变（2026-11-26 实测 98 vs 94 都判绿）
        for (String[] e : UI_ENTRIES) {
            if (!seen.contains(e[0])) putSkipped(e[0], "uiprobe", e[1]);
        }
    }

    /** uiprobe 的固定项表（缺项时按此补 skipped，保证报告项数稳定）。 */
    private static final String[][] UI_ENTRIES = {
        {"P24", "new View(activity)"},
        {"P25", "PopupWindow.showAtLocation"},
        {"P26", "addView(ATTACHED_DIALOG)"},
        {"P27", "window/decorView"},
    };

    // ------------------------------------------------------------------ native

    /**
     * T-3：G3 白名单是否真生效。
     *
     * 期望来自容器在 bind 时写进本实例 files/lib-allow.json（只写文件、不改行为）；
     * 实际值取容器 debug 包的 hook stats（guest 同 uid 可读）。
     * 期望非空而 applied==0 ⇒ 抛异常 ⇒ 该条记 fail。
     */
    private void probeLibAllowApplied() {
        put("H2.lib_allow_applied", "native", "G3 白名单是否真生效（读容器 hook stats）", () -> {
            File expect = new File(ctx.getFilesDir(), "lib-allow.json");
            if (!expect.canRead()) {
                return "SKIPPED (no lib-allow.json)";
            }
            String ej = readText(expect, 4096);
            JSONObject eo = new JSONObject(ej);
            String libAllow = eo.optString("libAllow", "");
            if (libAllow.isEmpty()) {
                return "SKIPPED (libAllow empty)";
            }
            String pkgAllow = eo.optString("pkgAllow", "");
            if (!pkgAllow.isEmpty() && !pkgAllow.contains(ctx.getPackageName())) {
                // 本 guest 不在白名单里 ⇒ applied=0 是正确行为，不能判 fail
                return "SKIPPED (self " + ctx.getPackageName() + " not in pkgAllow=" + pkgAllow + ")";
            }
            File stats = new File("/data/user/0/com.nextvm.app/files/debug-trace.log");
            if (!stats.canRead()) {
                return "SKIPPED (container log unreadable)";
            }
            String line = lastLineContaining(stats, "hook stats");
            if (line == null) {
                return "SKIPPED (no hook stats line)";
            }
            int applied = intField(line, "applied");
            int slots = intField(line, "slots");
            if (applied <= 0) {
                throw new IllegalStateException(
                        "libAllow=" + libAllow + " applied=0 slots=" + slots
                                + " → 白名单未生效");
            }
            return "libAllow=" + libAllow + " applied=" + applied + " slots=" + slots
                    + " verdict=ok";
        });
    }

    /**
     * H6：诊断路径前缀豁免是否生效。
     *
     * 判据：容器 `hook stats` 里出现 `diag_no_xlat=` 字段。
     * 说明见 docs/输出/变更/20261128-分层开关与日志配置计划.md §4.1.5
     */
    private void probeDiagWriteSafe() {
        put("H6.diag_write_safe", "native", "诊断路径豁免是否生效（读 hook stats 的 diag_no_xlat）", () -> {
            File stats = new File("/data/user/0/com.nextvm.app/files/debug-trace.log");
            if (!stats.canRead()) {
                return "SKIPPED (container log unreadable)";
            }
            String line = lastLineContaining(stats, "hook stats");
            if (line == null) {
                return "SKIPPED (no hook stats line)";
            }
            if (!line.contains("diag_no_xlat=")) {
                throw new IllegalStateException(
                        "hook stats 缺少 diag_no_xlat 字段（容器版本过旧或字段未接线）");
            }
            int v = intField(line, "diag_no_xlat");
            if (v < 0) {
                throw new IllegalStateException("diag_no_xlat 解析失败: " + line);
            }
            return "diag_no_xlat=" + v + " verdict=ok";
        });
    }

    /**
     * H7：加载监视是否生效 + "patch 是否晚于库的 .init_array"的量化。
     *
     * 判据一：`hook-syms.log` 里出现 `libart.so`/`libdl.so` 各一行且含 `jmprel=`/`rela_dyn=`。
     * 判据二：统计"路径 I/O 时间戳早于该库 patch 行"的库数（只观测，不 fail）。
     * 说明见 docs/设计/设计-嵌合方案v2-联网核实后完善.md §8.7
     */
    private void probeLoadMonitor() {
        final File syms = new File("/data/user/0/com.nextvm.app/files/hook-syms.log");
        // 未就绪/已关闭 → skipped（不是 ok）；否则"没生效"会被算成"通过"
        if (!syms.canRead()) {
            putSkipped("H7.load_monitor", "native",
                    "加载监视与 .init_array 时序量化（读 hook-syms.log）",
                    "SKIPPED (hook-syms.log unreadable)");
            return;
        }
        final String lm = readProp("debug.nextvm.loadMonitor");
        if ("0".equals(lm)) {
            putSkipped("H7.load_monitor", "native",
                    "加载监视与 .init_array 时序量化（读 hook-syms.log）",
                    "SKIPPED (loadMonitor=0)");
            return;
        }
        put("H7.load_monitor", "native", "加载监视与 .init_array 时序量化（读 hook-syms.log）", () -> {
            // 判据一：`load monitor allow` 各出现 libart.so/libdl.so 一行（含目标符号名）
            // 判据二：`patch syms` 行必须带 jmprel=/rela_dyn= 字段（否则容器过旧）
            java.util.List<String> patchLines = new java.util.ArrayList<>();
            java.util.List<String> allowLines = new java.util.ArrayList<>();
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(
                            new java.io.FileInputStream(syms), "UTF-8"))) {
                String l;
                while ((l = r.readLine()) != null) {
                    if (l.startsWith("patch syms:")) patchLines.add(l);
                    else if (l.startsWith("load monitor allow")) allowLines.add(l);
                }
            }
            if (patchLines.isEmpty()) {
                throw new IllegalStateException("no patch syms line yet");
            }
            boolean hasFields = patchLines.get(0).contains("jmprel=");
            if (!hasFields) {
                throw new IllegalStateException("hook-syms.log 缺少 jmprel=/rela_dyn= 字段（容器过旧）");
            }
            boolean artPatched = false;
            boolean dlPatched = false;
            for (String l : allowLines) {
                if (l.contains("libart.so") && l.contains("android_dlopen_ext")) artPatched = true;
                if (l.contains("libdl.so") && l.contains("__loader_android_dlopen_ext")) dlPatched = true;
            }
            String verdict = (artPatched && dlPatched) ? "both" : (artPatched || dlPatched ? "partial" : "none");
            if ("none".equals(verdict)) {
                // lm=1 却一个加载入口都没放行 ⇒ 加载监视真的没生效（2026-12-01 实测曾因只看 patch syms 行而误判 ok）
                throw new IllegalStateException("加载监视未生效: patch=" + patchLines.size()
                        + " allow=" + allowLines.size() + " lm=" + lm);
            }
            return "lines=" + patchLines.size() + " allow=" + allowLines.size()
                    + " fields=ok arm=" + (artPatched ? 1 : 0)
                    + " dl=" + (dlPatched ? 1 : 0) + " verdict=" + verdict;
        });
    }

    /**
     * H8：patch pass 是否过量（读 hook stats 的 late_passes / late_libs / libs / patch_merged）。
     * 判据（2026-12-14 修，见 记录-20261205-彻底卸载流程与干净基线）：`late_passes` 含 Kotlin 的 20s 兜底轮询，
     * 不是去抖效果的真实度量；**判据改看 `patch_pass`**（异步 patch 线程实际执行趟数），
     * `late_passes` 仍写入 summary 供对照。容器过旧（无 patch_pass 字段）时退回旧判据。
     */
    private void probePatchPasses() {
        put("H8.patch_passes", "native", "patch pass 次数与空跑率（读 hook stats）", () -> {
            File log = new File("/data/user/0/com.nextvm.app/files/debug-trace.log");
            if (!log.canRead()) {
                return "SKIPPED (debug-trace.log unreadable)";
            }
            final String line = lastLineContaining(log, "hook stats");
            if (line == null) {
                return "SKIPPED (no hook stats line yet)";
            }
            final int passes = intField(line, "late_passes");
            final int added = intField(line, "late_libs");
            final int scanned = intField(line, "libs");
            final int merged = intField(line, "patch_merged");
            final int patchPass = intField(line, "patch_pass");
            if (passes < 0 || added < 0) {
                throw new IllegalStateException("hook stats 缺少 late_passes/late_libs 字段（容器过旧）");
            }
            final int judged = patchPass >= 0 ? patchPass : passes;
            final int idle = Math.max(0, judged - added);
            final String summary = "passes=" + passes + " patch_pass=" + patchPass
                    + " libs_added=" + added + " scanned=" + scanned + " merged=" + merged
                    + " idle=" + idle + "/" + judged;
            if (judged > 8) {
                throw new IllegalStateException("pass 过多（去抖未生效？）: " + summary);
            }
            return summary;
        });
    }

    /**
     * P29：通知链路。发一条最小通知，记录**事实**，不判对错。
     *
     * **为什么不能只看 `active`**：容器在 `forward` 模式下会把通知的 owner 从 guest 改写成宿主
     * （否则系统会因为 uid/包名不匹配而丢弃）。而 `getActiveNotifications()` 只返回
     * **调用者自己**的通知 ⇒ 即使通知真的进了系统，guest 也查不到。
     *
     * 所以本项输出三块事实，判据在外部脚本：
     * - `notify=<ok|THREW:x>`：调用是否抛（抛 = 代理或系统明确拒绝）
     * - `active=<bool> total=<n>`：**guest 视角**能否看到（`forward` 下预期 false）
     * - `owner=host-expected`：说明上面那条是**预期行为**，不是失败
     *
     * 真实"通知有没有出现在通知栏"要用外部命令验证：
     * `adb shell dumpsys notification | grep -E 'pkg=com.nextvm.app'`
     */
    private void probeNotification() {
        put("P29", "notification", "post_and_readback", () -> {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    ctx.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return "nm=null";
            }
            final String chId = "probe_ch";
            boolean chOk = true;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                try {
                    nm.createNotificationChannel(new android.app.NotificationChannel(
                            chId, "probe", android.app.NotificationManager.IMPORTANCE_LOW));
                } catch (Throwable t) {
                    chOk = false;
                }
            }
            final int id = 1001;
            String notifyRes;
            try {
                android.app.Notification n = new android.app.Notification.Builder(ctx, chId)
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle("probe")
                        .setContentText("notif test")
                        .build();
                nm.notify(id, n);
                notifyRes = "ok";
            } catch (Throwable t) {
                notifyRes = "THREW:" + t.getClass().getSimpleName();
            }
            String readback;
            boolean active = false;
            try {
                android.service.notification.StatusBarNotification[] arr = nm.getActiveNotifications();
                if (arr != null) {
                    for (android.service.notification.StatusBarNotification s : arr) {
                        if (s != null && s.getId() == id) {
                            active = true;
                        }
                    }
                }
                readback = "active=" + active + " total=" + (arr == null ? -1 : arr.length);
            } catch (Throwable t) {
                readback = "THREW:" + t.getClass().getSimpleName();
            }
            // **故意不 cancel**：容器在 forward 模式下把 owner 改写成宿主，
            // guest 侧的 getActiveNotifications() 永远查不到（只返回调用者自己的）。
            // 真实"有没有进通知栏"只能由外部命令验证，而 cancel 会让那个窗口消失：
            //   adb shell dumpsys notification | grep -E 'pkg=com.nextvm.app'
            // 通知 id 固定为 1001（tag 为 null），探针跑完由外部或用户自行清理。
            // owner=host-expected：说明 active=false 是预期，不是失败。
            return "notify=" + notifyRes + " " + readback + " ch=" + chOk
                    + " id=" + id + " owner=host-expected activeFromGuest=expected-false";
        });
    }

    /** 读文件尾部 256 KiB，返回最后一条包含 needle 的行。 */
    private static String lastLineContaining(File f, String needle) {        String[] lines = tailLines(f, 256 * 1024);
        for (int i = lines.length - 1; i >= 0; i--) {
            if (lines[i].contains(needle)) {
                return lines[i];
            }
        }
        return null;
    }

    /** 解析 `key=<int>`。 */
    private static int intField(String line, String key) {
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile(key + "=(\\d+)").matcher(line);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /**
     * 轮询 `hook-syms.log` 直到 **libprobe.so 的 GOT 真打上**（最多 timeoutMs）。
     * 判据不能用 `hook stats` 的 `applied>0`：那只是"规则命中数"，启动早期就 >0，
     * 而 libprobe.so 的符号要等 patch pass 才写进来（实测 +5s 才到 applied=3）。
     * 超时返回 false，调用方按"未就绪"记 skipped（规则 18.5 三态）。
     */
    private boolean awaitLibprobePatched(long timeoutMs) {
        File syms = new File("/data/user/0/com.nextvm.app/files/hook-syms.log");
        // hook-syms.log 是容器级累积文件：历史轮次已写过 libprobe 行，
        // 所以只能认"进入本函数之后新增"的行（否则会被旧行骗过，R2 实测如此）。
        final long base = syms.length();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (libprobePatchedSince(syms, base)) {
                return true;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return libprobePatchedSince(syms, base);
    }

    /** `hook-syms.log` 在 offset 之后是否出现了 libprobe.so 的 `patch syms` 行。 */
    private static boolean libprobePatchedSince(File f, long base) {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            long len = raf.length();
            if (len <= base) {
                return false;
            }
            int cap = (int) Math.min(len - base, 64 * 1024L);
            byte[] buf = new byte[cap];
            raf.seek(len - cap);
            raf.readFully(buf);
            for (String l : new String(buf, java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                if (l.contains("patch syms") && l.contains("libprobe.so")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // 读失败按"未就绪"处理
        }
        return false;
    }

    /** 读文件尾部若干字节并按行切分；读失败返回空数组（不抛）。 */
    private static String[] tailLines(File f, int maxBytes) {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            long len = raf.length();
            int cap = (int) Math.min(len, maxBytes);
            byte[] buf = new byte[cap];
            raf.seek(len - cap);
            raf.readFully(buf);
            return new String(buf, java.nio.charset.StandardCharsets.UTF_8).split("\n");
        } catch (Throwable ignored) {
            return new String[0];
        }
    }

    private void probeNative() {
        // 等 libprobe.so 的 GOT 真打上再跑 N* 系列：否则 open/openat 不翻译，
        // N03–N09 会因访问真实路径而全 ENOENT（历史"ok"只是 patch 恰好快过 3s）。
        boolean patched = awaitLibprobePatched(10000);
        String dataDir = "/data/data/" + pkg;
        try {
            String out = NativeProbe.runAll(dataDir, pkg);
            if (out == null) {
                put("N00", "native", "runAll", () -> {
                    throw new IllegalStateException("native returned null");
                });
                return;
            }
            for (String line : out.split("\n")) {
                if (line.isEmpty()) {
                    continue;
                }
                String[] parts = line.split("\t", 3);
                if (parts.length < 3) {
                    continue;
                }
                final String id = parts[0];
                final String status = parts[1];
                final String value = parts[2];
                // native 结果绕过 put()，必须在这里也做套件过滤（N* / P28.sdcard_write 等）
                if (!suite.enabled(id)) {
                    putSkipped(id, "native", id);
                    continue;
                }
                // 走 Report.put：与其它项共用同一条去重/写入路径（T-2）
                final String fVal = value;
                final boolean fOk = "ok".equals(status);
                // 未就绪（libprobe 未 patch 完）时 N07/N09 的 ENOENT 是"时序未到"，
                // 不是行为偏移 → 记 skipped 而不是 fail（规则 18.5）。
                final boolean notReady = !patched
                        && (id.startsWith("N07.") || id.startsWith("N09."));
                if (notReady && !fOk) {
                    putSkipped(id, "native", id);
                    continue;
                }
                Report.put(sink.entries, id, "native", id, () -> {
                    if (!fOk) {
                        throw new IllegalStateException(fVal);
                    }
                    return fVal;
                });
            }
        } catch (Throwable t) {
            put("N00", "native", "runAll", () -> {
                throw t instanceof Exception ? (Exception) t : new RuntimeException(t);
            });
        }
    }

    // ------------------------------------------------------------------ utils

    private void put(String id, String group, String name, Report.Probe probe) {
        sink.put(id, group, name, probe);
    }

    private void putSkipped(String id, String group, String name) {
        sink.putSkipped(id, group, name);
    }

    private void putSkipped(String id, String group, String name, String cause) {
        sink.putSkipped(id, group, name, cause);
    }

    /**
     * 读一个 debug 属性（容器用它开/关能力）；读失败返回空串。
     *
     * 2026-12-08：随 `ProbeSuite.GETPROP_ENABLED` 一并停用 `Runtime.exec`（用户要求）。
     * 停用期间恒返回空串 —— 依赖它的判定（`loadMonitor` 相关的 N/J 项）会按"未开"处理；
     * 当前默认套件是 `X`，这些项本来就 skipped，无影响。
     */
    private static String readProp(String key) {
        if (!ProbeSuite.GETPROP_ENABLED) return "";
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[] {"getprop", key});
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
            String line = r.readLine();
            r.close();
            p.waitFor();
            return line == null ? "" : line.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 供各 Probe 族与 DiagProbes 复用（读大文件必须循环）。 */
    static String readText(File f, int max) throws Exception {
        // 必须循环读：单次 read() 对 /proc/self/maps 这类大文件会截断
        // （实测只读到 32 行，实际几百行），会让 P05/P06 的统计完全失真。
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try (FileInputStream fis = new FileInputStream(f)) {
            int n;
            while (bos.size() < max && (n = fis.read(buf)) > 0) {
                bos.write(buf, 0, Math.min(n, max - bos.size()));
            }
        }
        byte[] all = bos.toByteArray();
        return new String(all, 0, all.length, "UTF-8").trim();
    }

    /** 自动判断当前是「直接安装」还是「容器内」。 */
    private String detectMode() {
        try {
            int my = Process.myUid();
            int official = ctx.getApplicationInfo().uid;
            if (my != official) {
                return "container:uid-mismatch(" + my + "!=" + official + ")";
            }
            String dd = ctx.getDataDir().getAbsolutePath();
            if (!dd.startsWith("/data/user/0/" + pkg) && !dd.startsWith("/data/data/" + pkg)) {
                return "container:dir-other(" + dd + ")";
            }
            return "installed";
        } catch (Throwable t) {
            return "unknown:" + t;
        }
    }
}
