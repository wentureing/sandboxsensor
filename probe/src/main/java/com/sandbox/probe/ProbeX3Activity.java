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
 * X3 发起方（**只发起 + 接收回调**，不负责被调）。
 *
 * 与 {@link ProbeX3ResultActivity}（在 `com.sandbox.probe.p2` 里，**只负责回调**）配对，
 * 验证**跨 guest 的 startActivityForResult 回调**能否带着**字符串**正常返回。
 *
 * 协议（用字符串自证，不只看 resultCode）：
 *   X3a 发起：带 `token = X3-<ts>-<rand>`，requestCode = 0x1234
 *   X3b 被调：`setResult(RESULT_OK, {echo: token, seq: <ts>})`
 *   X3c 回调：**必须** `echo == token` 才算 ok —— 这样能证明
 *             "回调来自本次请求"，而不是某个串了的结果
 *
 * 为什么不建 View：容器内 guest Resources 常未绑好，`new TextView(this)` 会抛
 * `Resources$NotFoundException`，探针在进入逻辑前就死。
 *
 * 目标包名从 `getFilesDir()/probe-x3-target.txt` 读（缺省 `DEFAULT_TARGET`）；
 * `getprop` 源已随 `ProbeSuite.GETPROP_ENABLED` 停用。
 */
public class ProbeX3Activity extends Activity {

    private static final String TAG = "PROBE";
    private static final int REQ_X3 = 0x1234;   // 4660
    /** 第二个探针变体的包名（`probe/build.gradle.kts` 的 `p2` flavor：applicationIdSuffix=".p2"）。 */
    private static final String DEFAULT_TARGET = "com.sandbox.probe.p2";

    private static final String EXTRA_TOKEN = "x3_token";
    private static final String EXTRA_ECHO = "x3_echo";

    /** 本次请求的 token（发起时生成，回调时比对）。 */
    private String token;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String target = readTarget();
        token = "X3-" + System.currentTimeMillis() + "-" + (int) (Math.random() * 100000);
        appendLine("X3a launch req=" + REQ_X3 + " target=" + target
                + "/com.sandbox.probe.ProbeX3ResultActivity token=" + token);
        Log.i(TAG, "X3a launch req=" + REQ_X3 + " target=" + target + " token=" + token);
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setClassName(target, "com.sandbox.probe.ProbeX3ResultActivity");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra(EXTRA_TOKEN, token);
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
        String echo = data == null ? null : data.getStringExtra(EXTRA_ECHO);
        long seq = data == null ? -1L : data.getLongExtra("seq", -1L);
        boolean reqOk = requestCode == REQ_X3;
        boolean resOk = resultCode == RESULT_OK;
        boolean echoOk = token != null && token.equals(echo);
        String verdict = (reqOk && resOk && echoOk) ? "ok" : "FAIL";
        String line = "X3c cb " + verdict
                + " req=" + requestCode + " res=" + resultCode
                + " seq=" + seq
                + " tokenIn=" + token + " echo=" + echo
                + " reqOk=" + reqOk + " resOk=" + resOk + " echoOk=" + echoOk;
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

    /** 读目标包名：只读磁盘 `getFilesDir()/probe-x3-target.txt`，缺省 `DEFAULT_TARGET`。 */
    private String readTarget() {
        String fromFile = null;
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
        String a = fromFile == null ? null : fromFile.trim();
        if (a != null && !a.isEmpty()) return a;
        return DEFAULT_TARGET;
    }
}
