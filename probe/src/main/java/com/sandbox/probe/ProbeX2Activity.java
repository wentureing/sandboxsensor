package com.sandbox.probe;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * X2 单测入口：**只测"跨 guest 隐式 intent + data"**（让 via 打开指定 URL），不跑 runner。
 *
 * 三件事一起验：①能否派发到另一个 guest（不走容器外）②隐式 `ACTION_VIEW` 是否被虚拟 PM 解析
 * ③URI 作为 data 能否到达目标。用 `setPackage` 限定目标，避免落到系统浏览器。
 *
 * 命令单独调用（用户 2026-12-10 要求 activity 分割）：
 *   LAUNCH_ACTIVITY --es pkg com.sandbox.probe --es activity com.sandbox.probe.ProbeX2Activity
 *
 * 结果写 `files/x2-result.txt`（追加），容器 `CAT_OUT` 可读；页面是否渲染靠截图判。
 * 不建 View（容器内 guest Resources 常未绑好）。
 */
public class ProbeX2Activity extends Activity {

    private static final String TAG = "PROBE";
    private static final String TARGET_PKG = "mark.via";
    private static final String URL = "https://www.bing.com";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String line;
        long ts = System.currentTimeMillis();
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setData(Uri.parse(URL));
            i.setPackage(TARGET_PKG);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            line = "X2 dispatched ts=" + ts + " action=VIEW data=" + URL
                    + " pkg=" + TARGET_PKG + " ctx=activity";
        } catch (Throwable t) {
            line = "X2 FAIL ts=" + ts + " threw " + t.getClass().getSimpleName()
                    + ": " + t.getMessage();
            Log.e(TAG, "X2 threw", t);
        }
        appendLine("x2-result.txt", line);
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
