package com.sandbox.probe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * X3 被调方：收到调用后立刻 setResult(RESULT_OK) 并 finish。
 *
 * 与 {@link ProbeX3Activity} 配对，用来验证「跨 guest 的
 * startActivityForResult 回调」能否回到发起方。
 *
 * 判据（写 `files/x3-result.txt`）：
 *   X3b received caller=<getCallingPackage()> seq=<时间戳>
 *
 * **不建 View**（同 ProbeX3Activity 的理由）。
 */
public class ProbeX3ResultActivity extends Activity {

    private static final String TAG = "PROBE";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long seq = System.currentTimeMillis();
        String caller;
        try {
            caller = getCallingPackage();
        } catch (Throwable t) {
            caller = "threw:" + t.getClass().getSimpleName();
        }
        appendLine("X3b received caller=" + (caller == null ? "-" : caller) + " seq=" + seq);
        Log.i(TAG, "X3b received caller=" + caller + " seq=" + seq);
        try {
            Intent out = new Intent();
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
