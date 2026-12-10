package com.sandbox.probe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * X3 发起方：验证**跨 guest 的 startActivityForResult 回调**能否正常返回。
 *
 * 为什么必须用两个包名：容器解析启动目标时按**包名**取实例
 * （`ActivityBinderWrap.rewriteGuestStartIntent` → `virtualApps[pkg]`），
 * 同一个 APK 装两次包名相同 ⇒ 只能命中一个实例，无法构造"跨实例"调用。
 *
 * 目标包名可配：`adb shell setprop debug.probe.x3.target com.sandbox.probe.p2`
 * （缺省 `com.sandbox.probe.p2`，即 p2 flavor）。目标 Activity 类名固定为
 * `com.sandbox.probe.ProbeX3ResultActivity`（两个变体的 namespace 相同，类名一致）。
 *
 * 判据（写 `files/x3-result.txt`，容器用 `COLLECT_OUT` 回收）：
 *   X3a 发起：requestCode=4660 target=<pkg>/ProbeX3ResultActivity
 *   X3c 回调：resultCode=-1(RESULT_OK)、seq 与 X3b 写回的一致 ⇒ ok
 *
 * 不建任何 View（容器内 guest Resources 常未绑好，new TextView 会抛
 * Resources$NotFoundException，整个探针在进入逻辑前就死）。
 */
public class ProbeX3Activity extends Activity {

    private static final String TAG = "PROBE";
    private static final int REQ_X3 = 0x1234;   // 4660
    /** 第二个探针变体的包名（`probe/build.gradle.kts` 的 `p2` flavor：applicationIdSuffix=".p2"）。 */
    private static final String DEFAULT_TARGET = "com.sandbox.probe.p2";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String target = readTarget();
        appendLine("X3a launch req=" + REQ_X3 + " target=" + target
                + "/com.sandbox.probe.ProbeX3ResultActivity");
        Log.i(TAG, "X3a launch req=" + REQ_X3 + " target=" + target);
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setClassName(target, "com.sandbox.probe.ProbeX3ResultActivity");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivityForResult(i, REQ_X3);
        } catch (Throwable t) {
            appendLine("X3a FAIL launch threw " + t.getClass().getSimpleName()
                    + ": " + t.getMessage());
            Log.e(TAG, "X3a launch threw", t);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        String seq = data == null ? "-" : String.valueOf(data.getLongExtra("seq", -1L));
        boolean reqOk = requestCode == REQ_X3;
        boolean resOk = resultCode == RESULT_OK;
        boolean seqOk = data != null && data.getLongExtra("seq", -1L) > 0;
        String verdict = (reqOk && resOk && seqOk) ? "ok" : "FAIL";
        String line = "X3c cb " + verdict
                + " req=" + requestCode + " res=" + resultCode + " seq=" + seq
                + " reqOk=" + reqOk + " resOk=" + resOk + " seqOk=" + seqOk;
        appendLine(line);
        Log.i(TAG, line);
        finish();
    }

    /** 结果文件与探针其它输出同目录，容器 `COLLECT_OUT` 可整批回收。 */
    private void appendLine(String line) {
        try {
            File f = new File(getFilesDir(), "x3-result.txt");
            FileOutputStream out = new FileOutputStream(f, true);
            try {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, "x3 write failed: " + t.getMessage());
        }
    }

    /** 读目标包名：磁盘优先（`getFilesDir()/probe-x3-target.txt`），其次 `getprop`，矛盾时用磁盘。 */
    private String readTarget() {
        String fromFile = null;
        String fromProp = null;
        try {
            File f = new File(getFilesDir(), "probe-x3-target.txt");
            if (f.isFile()) {
                FileInputStream in = new FileInputStream(f);
                try {
                    BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    fromFile = r.readLine();
                } finally {
                    in.close();
                }
            }
        } catch (Throwable ignored) { }
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"getprop", "debug.probe.x3.target"});
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                fromProp = r.readLine();
                r.close();
                p.waitFor();
            } finally {
                p.destroy();
            }
        } catch (Throwable ignored) { }
        String a = fromFile == null ? null : fromFile.trim();
        String b = fromProp == null ? null : fromProp.trim();
        if (a != null && !a.isEmpty() && b != null && !b.isEmpty() && !a.equals(b)) {
            Log.w(TAG, "x3 target conflict: disk=" + a + " prop=" + b + " => use disk");
            return a;
        }
        if (a != null && !a.isEmpty()) return a;
        if (b != null && !b.isEmpty()) return b;
        return DEFAULT_TARGET;
    }
}
