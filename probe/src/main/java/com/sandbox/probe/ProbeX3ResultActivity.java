package com.sandbox.probe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * X3 被调方（**只回调，不发起任何东西**）。
 *
 * 与 {@link ProbeX3Activity}（在 `com.sandbox.probe` 里，**只发起 + 接收回调**）配对。
 * 本类只做三件事，**绝不调用 `startActivity`**（否则会把发起方的前台抢走，回调就收不到）：
 *   ① 读入参 `x3_token`
 *   ② `setResult(RESULT_OK, {echo: token, seq: <ts>})` —— **原样回显**，让发起方用字符串自证
 *   ③ `finish()`
 *
 * 不建 View（容器内 guest Resources 常未绑好）。
 */
public class ProbeX3ResultActivity extends Activity {

    private static final String TAG = "PROBE";
    private static final String EXTRA_TOKEN = "x3_token";
    private static final String EXTRA_ECHO = "x3_echo";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long seq = System.currentTimeMillis();
        String token = null;
        try {
            Intent in = getIntent();
            token = in == null ? null : in.getStringExtra(EXTRA_TOKEN);
        } catch (Throwable t) {
            appendLine("X3b FAIL read token threw " + t.getClass().getSimpleName());
        }
        String caller;
        try {
            caller = getCallingPackage();
        } catch (Throwable t) {
            caller = "threw:" + t.getClass().getSimpleName();
        }
        appendLine("X3b received caller=" + (caller == null ? "-" : caller)
                + " seq=" + seq + " token=" + token);
        Log.i(TAG, "X3b received caller=" + caller + " token=" + token);
        try {
            Intent out = new Intent();
            out.putExtra(EXTRA_ECHO, token);   // 原样回显，发起方用字符串比对
            out.putExtra("seq", seq);
            setResult(RESULT_OK, out);
        } catch (Throwable t) {
            appendLine("X3b FAIL setResult threw " + t.getClass().getSimpleName());
            Log.e(TAG, "X3b setResult threw", t);
        }
        finish();
    }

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
}
