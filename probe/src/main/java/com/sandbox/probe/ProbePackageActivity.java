package com.sandbox.probe;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * W45（2026-12-15）：包可见性白名单 + 跨包启动门探针（独立 Activity，只观测）。
 *
 * 验证：
 *   ① guest 视角读 `<filesDir>/package-config.json`（模板是否生成、内容）；
 *   ② getPackageInfo 对照：未白名单的宿主用户安装包应为 null，系统包应可见；
 *   ③ 未白名单宿主用户安装包的显式跨包 start 应抛 ANFE（容器门文案 "not installed in sandbox"）；
 *   ④ 把目标加入 visibleHostPackages（写文件）后：getPackageInfo 变真实值、start 不再被门拦；
 *      测完恢复原配置内容。
 *
 * 注意：
 *   - 目标包从 hostPackages 里**动态挑一个「隐身」的宿主包**（getPackageInfo 抛 NameNotFound 的都是
 *     宿主用户安装包且不是容器里的虚拟包；虚拟包会走虚拟分支返回 PackageInfo，不能当白名单测例）。
 *   - 所有 start 目标都用**不存在的 activity 类名**（.W45NoSuchActivity），
 *     即使被放行也不会真的把宿主应用拉到前台。
 *
 * 用法：LAUNCH_ACTIVITY --es pkg com.sandbox.probe --es activity com.sandbox.probe.ProbePackageActivity
 * 结果：guest `files/w45-result.txt` + logcat `WVP`（W 级）。
 */
public class ProbePackageActivity extends Activity {

    private static final String TAG = "WVP";
    private static final String OUT = "w45-result.txt";
    private static final String CONFIG = "package-config.json";
    private static final String NO_SUCH = "com.no.such.pkg.w45";
    private static final String NO_SUCH_ACT = ".W45NoSuchActivity";
    private static final String FALLBACK_TARGET = "com.tencent.mm";

    private final StringBuilder sb = new StringBuilder();

    private void rec(String s) {
        sb.append(s).append('\n');
        Log.w(TAG, "W45 " + s);
    }

    private void flush() {
        try {
            File f = new File(getFilesDir(), OUT);
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(sb.toString().getBytes("UTF-8"));
            o.close();
        } catch (Throwable t) {
            Log.w(TAG, "W45 flush FAIL: " + t);
        }
    }

    private String brief(PackageInfo pi) {
        if (pi == null) return "null";
        ApplicationInfo ai = pi.applicationInfo;
        return "pkg=" + pi.packageName
                + " ver=" + pi.versionName
                + " flags=0x" + (ai == null ? "?" : Integer.toHexString(ai.flags))
                + " system=" + (ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0);
    }

    private void query(String pkg) {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            rec("getPackageInfo(" + pkg + ") = " + brief(pi));
        } catch (Throwable t) {
            rec("getPackageInfo(" + pkg + ") EX " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void tryStart(String pkg, String act) {
        Intent i = new Intent().setClassName(pkg, pkg + act);
        try {
            startActivity(i);
            rec("start(" + pkg + act + ") -> no exception");
        } catch (ActivityNotFoundException e) {
            rec("start(" + pkg + act + ") ANFE msg=" + e.getMessage());
        } catch (Throwable t) {
            rec("start(" + pkg + act + ") EX " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private String readText(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private void writeText(File f, String text) {
        try {
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(text.getBytes("UTF-8"));
            o.close();
        } catch (Throwable t) {
            rec("writeConfig FAIL " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * 从 hostPackages 里挑一个「guest 看不见」的宿主包：
     *  - 系统包/虚拟包会返回 PackageInfo（跳过）；
     *  - 抛出 NameNotFoundException 的才是宿主用户安装包且不在容器虚拟包表里 → 白名单测例。
     */
    private String pickHiddenHostPackage(String configText) {
        try {
            JSONObject j = new JSONObject(configText);
            JSONArray arr = j.optJSONArray("hostPackages");
            if (arr == null) return FALLBACK_TARGET;
            for (int i = 0; i < arr.length(); i++) {
                String p = arr.optString(i);
                if (p == null || p.isEmpty()) continue;
                if (p.equals("android") || p.startsWith("android.") || p.startsWith("com.android.")) continue;
                if (p.equals("com.nextvm.app") || p.equals("com.sandbox.probe")) continue;
                try {
                    getPackageManager().getPackageInfo(p, 0);
                } catch (PackageManager.NameNotFoundException e) {
                    return p;
                } catch (Throwable t) {
                    // skip
                }
            }
        } catch (Throwable t) {
            rec("pickHostOnly FAIL " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        return FALLBACK_TARGET;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rec("start pkg=" + getPackageName() + " filesDir=" + getFilesDir());
        rec("dataDir=" + getDataDir());

        // ① 首次查询（触发 PackageConfigStore 模板生成），再读配置文件
        query(FALLBACK_TARGET);
        File cfg = new File(getFilesDir(), CONFIG);
        String orig = cfg.exists() ? readText(cfg) : null;
        rec("config path=" + cfg.getAbsolutePath() + " exists=" + cfg.exists());
        rec("config content=" + (orig == null ? "null"
                : orig.replace("\n", " ").replace("\r", "").substring(0, Math.min(600, orig.length()))));

        final String target = (orig != null) ? pickHiddenHostPackage(orig) : FALLBACK_TARGET;
        rec("target=" + target);

        // ② getPackageInfo 对照
        query("android");
        query(target);
        query(NO_SUCH);
        query(FALLBACK_TARGET);

        // ③ 未白名单的显式跨包 start（全部用不存在的 activity 类名，放行也不会真拉起）
        tryStart(NO_SUCH, NO_SUCH_ACT);
        tryStart(target, NO_SUCH_ACT);

        // ④ 把 target 临时写入 visibleHostPackages，1.3s 后复查，再恢复原文件
        final String restore = orig;
        final File cfgFile = cfg;
        if (orig != null) {
            try {
                JSONObject j = new JSONObject(orig);
                JSONArray arr = j.optJSONArray("visibleHostPackages");
                if (arr == null) arr = new JSONArray();
                boolean has = false;
                for (int i = 0; i < arr.length(); i++) {
                    if (target.equals(arr.optString(i))) has = true;
                }
                if (!has) arr.put(target);
                j.put("visibleHostPackages", arr);
                writeText(cfgFile, j.toString(2));
                rec("config written (+" + target + ")");
            } catch (Throwable t) {
                rec("config edit FAIL " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    query(target);
                    tryStart(target, NO_SUCH_ACT);
                    writeText(cfgFile, restore);
                    rec("config restored");
                    rec("done pkg=" + getPackageName());
                    flush();
                    finish();
                }
            }, 1300);
        } else {
            rec("config missing -> skip whitelist phase");
            rec("done pkg=" + getPackageName());
            flush();
            finish();
        }
    }
}
