package com.sandbox.probe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * X1 单测入口：**只测"跨 guest 显式启动"**，不跑 runner、不碰别的项。
 *
 * 为什么单独做成 Activity（用户 2026-12-10 要求 activity 分割）：
 * 原来 X1 只能在 `ProbeRunner` 里跟着一整个 suite 跑，命令无法单独触发。
 * 现在 `LAUNCH_ACTIVITY --es activity com.sandbox.probe.ProbeX1Activity` 就能单独验。
 *
 * 与 `ProbeRunner` 里 X1 的**唯一区别**：这里的 `startActivity` 来自 **Activity 上下文**
 * （`mSourceRecord != null` ⇒ AOSP 走 `mSourceRecord.getTask()`），而 runner 里可能来自
 * `ProbeProvider` 上下文（`mSourceRecord == null` ⇒ 走 `getOrCreateRootTask`）。
 * 两条路径在 `TASKS` 上表现不同（进源 task vs 新建 task），所以两个入口都有价值。
 *
 * 结果写 `files/x1-result.txt`（追加），容器 `CAT_OUT` 可读。
 * 不建 View（容器内 guest Resources 常未绑好）。
 */
public class ProbeX1Activity extends Activity {

    private static final String TAG = "PROBE";
    /** 目标（容器内已安装的 guest）。 */
    private static final String TARGET_PKG = "mark.via";
    private static final String TARGET_ACT = "mark.via.Shell";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String line;
        long ts = System.currentTimeMillis();
        try {
            Intent i = new Intent();
            i.setClassName(TARGET_PKG, TARGET_ACT);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            line = "X1 dispatched ts=" + ts + " target=" + TARGET_PKG + "/" + TARGET_ACT
                    + " ctx=activity";
        } catch (Throwable t) {
            line = "X1 FAIL ts=" + ts + " threw " + t.getClass().getSimpleName()
                    + ": " + t.getMessage();
            Log.e(TAG, "X1 threw", t);
        }
        appendLine("x1-result.txt", line);
        Log.i(TAG, line);
        finish();
    }

    private void appendLine(String name, String line) {
        try {
            File f = new File(getFilesDir(), name);
            FileOutputStream out = new FileOutputStream(f, true);
            try {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            Log.w(TAG, name + " write failed: " + t.getMessage());
        }
    }
}
