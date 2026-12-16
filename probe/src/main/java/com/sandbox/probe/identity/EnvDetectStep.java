package com.sandbox.probe.identity;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Intent;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 进程/环境检测快照（ENV 行；2026-12-16，按 deepseek SDK 检测手段调研）。
 * cgroup 格式 / status TracerPid / cmdline / maps 可疑路径 / 同 uid 进程 /
 * qemu 痕迹 / resolveActivity(MAIN) / 退出原因 / 安装来源 / gids。
 */
public final class EnvDetectStep implements WvStep {

    private static final Pattern CGROUP_UID = Pattern.compile("^0::/uid_\\d+/pid_\\d+$");
    private static final Pattern CGROUP_APPS = Pattern.compile("^0::/apps/uid_\\d+/pid_\\d+$");
    private static final int MAX_READ = 512 * 1024;

    private final Activity act;
    private final WvRunner.Sink sink;

    public EnvDetectStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        sink.onLine("ENV begin");
        String pkg = act.getPackageName();

        try {
            String first = firstNonEmptyLine(readText("/proc/self/cgroup"));
            boolean fmt = first != null
                    && (CGROUP_UID.matcher(first).matches() || CGROUP_APPS.matcher(first).matches());
            sink.onLine("ENV cgroup=" + (first == null ? "null" : first) + " fmtUidPid=" + fmt);
        } catch (Throwable t) {
            sink.onLine("ENV cgroup EX=" + t.getClass().getSimpleName());
        }

        try {
            String st = readText("/proc/self/status");
            sink.onLine("ENV status " + pick(st, "Name:") + " " + pick(st, "TracerPid:"));
        } catch (Throwable t) {
            sink.onLine("ENV status EX=" + t.getClass().getSimpleName());
        }

        try {
            sink.onLine("ENV cmdline=" + readText("/proc/self/cmdline").replace('\0', ' ').trim());
        } catch (Throwable t) {
            sink.onLine("ENV cmdline EX=" + t.getClass().getSimpleName());
        }

        try {
            int nNextvm = 0;
            int nVirtual = 0;
            int nFrida = 0;
            int nXposed = 0;
            String sample = "";
            for (String line : readText("/proc/self/maps").split("\n")) {
                String low = line.toLowerCase();
                boolean hit = false;
                if (line.contains("nextvm")) {
                    nNextvm++;
                    hit = true;
                }
                if (low.contains("virtual/apks") || low.contains("virtual/data")) {
                    nVirtual++;
                    hit = true;
                }
                if (low.contains("frida")) {
                    nFrida++;
                    hit = true;
                }
                if (low.contains("xposed") || low.contains("substrate")) {
                    nXposed++;
                    hit = true;
                }
                if (hit && sample.isEmpty()) {
                    sample = line.length() > 140 ? line.substring(0, 140) : line;
                }
            }
            sink.onLine("ENV maps nextvm=" + nNextvm + " virtual=" + nVirtual
                    + " frida=" + nFrida + " xposed=" + nXposed + " sample=" + sample);
        } catch (Throwable t) {
            sink.onLine("ENV maps EX=" + t.getClass().getSimpleName());
        }

        try {
            int myUid = android.os.Process.myUid();
            int count = 0;
            List<String> names = new ArrayList<>();
            File[] procs = new File("/proc").listFiles();
            if (procs != null) {
                for (File f : procs) {
                    String n = f.getName();
                    if (n.isEmpty() || !Character.isDigit(n.charAt(0))) {
                        continue;
                    }
                    String st = readText("/proc/" + n + "/status");
                    if (!uidMatches(st, myUid)) {
                        continue;
                    }
                    count++;
                    if (names.size() < 6) {
                        String cmd = "";
                        try {
                            cmd = readText("/proc/" + n + "/cmdline").replace('\0', ' ').trim();
                        } catch (Throwable ignored) {
                        }
                        names.add(cmd.isEmpty() ? n : cmd);
                    }
                }
            }
            sink.onLine("ENV peers count=" + count + " names=" + names);
        } catch (Throwable t) {
            sink.onLine("ENV peers EX=" + t.getClass().getSimpleName());
        }

        try {
            boolean qp = new File("/dev/qemu_pipe").exists();
            String cpu = readText("/proc/cpuinfo").toLowerCase();
            boolean gold = cpu.contains("goldfish") || cpu.contains("ranchu");
            sink.onLine("ENV emulator qemu_pipe=" + qp + " cpuinfo_goldfish=" + gold);
        } catch (Throwable t) {
            sink.onLine("ENV emulator EX=" + t.getClass().getSimpleName());
        }

        try {
            PackageManager pm = act.getPackageManager();
            ResolveInfo ri = pm.resolveActivity(new Intent(Intent.ACTION_MAIN), 0);
            String r = (ri == null || ri.activityInfo == null)
                    ? "null" : ri.activityInfo.packageName + "/" + ri.activityInfo.name;
            sink.onLine("ENV resolveMain=" + r);
        } catch (Throwable t) {
            sink.onLine("ENV resolveMain EX=" + t.getClass().getSimpleName());
        }

        try {
            ActivityManager am = (ActivityManager) act.getSystemService(ActivityManager.class);
            List<ApplicationExitInfo> ex = am == null
                    ? null : am.getHistoricalProcessExitReasons(pkg, 0, 1);
            sink.onLine("ENV exitReasons=" + (ex == null ? "null" : "n=" + ex.size()));
        } catch (Throwable t) {
            sink.onLine("ENV exitReasons EX=" + t.getClass().getSimpleName()
                    + ": " + t.getMessage());
        }

        try {
            InstallSourceInfo is = act.getPackageManager().getInstallSourceInfo(pkg);
            sink.onLine("ENV installSource init=" + is.getInitiatingPackageName()
                    + " inst=" + is.getInstallingPackageName());
        } catch (Throwable t) {
            sink.onLine("ENV installSource EX=" + t.getClass().getSimpleName());
        }

        try {
            int[] gids = act.getPackageManager().getPackageGids(pkg);
            sink.onLine("ENV gids=" + Arrays.toString(gids));
        } catch (Throwable t) {
            sink.onLine("ENV gids EX=" + t.getClass().getSimpleName());
        }

        sink.onLine("ENV end");
        next.run();
    }

    private static boolean uidMatches(String status, int uid) {
        if (status == null) {
            return false;
        }
        for (String line : status.split("\n")) {
            if (!line.startsWith("Uid:")) {
                continue;
            }
            String[] parts = line.substring(4).trim().split("\\s+");
            try {
                return parts.length > 0 && Integer.parseInt(parts[0]) == uid;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    private static String pick(String text, String key) {
        if (text == null) {
            return key + "null";
        }
        for (String line : text.split("\n")) {
            if (line.startsWith(key)) {
                return line.trim();
            }
        }
        return key + "null";
    }

    private static String firstNonEmptyLine(String text) {
        if (text == null) {
            return null;
        }
        for (String line : text.split("\n")) {
            if (!line.trim().isEmpty()) {
                return line.trim();
            }
        }
        return null;
    }

    private static String readText(String path) throws Exception {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] buf = new byte[8192];
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0 && total < MAX_READ) {
                out.write(buf, 0, n);
                total += n;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
