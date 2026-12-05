package com.sandbox.probe;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

import org.json.JSONObject;

/**
 * 触发全量探针。
 *
 * 重要设计（T2-pre 之后修正）：
 *   **不创建任何 View、不调用 setContentView。**
 *   在应用级虚拟化容器里，guest 的 Resources 往往没有正确绑定
 *   （ShitJumpingVM 上表现为 breadcrumb "getResources()=THREW"），
 *   一旦 new TextView(this) 就会抛 Resources$NotFoundException，
 *   整个探针在进入 ProbeRunner 之前就死了。
 *   探针的目的是测平台 API，不需要 UI，因此彻底去掉渲染依赖。
 */
public class ProbeActivity extends Activity {

    /** UiProbe 只跑一次（onWindowFocusChanged 可能多次回调）。 */
    private volatile boolean uiProbeDone = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Report.mark("Activity.onCreate");

        // UI 层探针（uiprobe 大类）**不在 onCreate 跑**：
        // PopupWindow.showAtLocation 会触发 enableHardwareAcceleration → nCreateProxy，
        // 而 onCreate 时 decor 尚未 attach，实测在容器里会让 main 线程卡死在
        // HardwareRenderer.nCreateProxy（native 崩溃，Java try-catch 抓不到）。
        // 改到 onWindowFocusChanged（窗口已 attach），见
        // docs/输出/调研/调查-探针nCreateProxy崩溃的根本原因.md

        new Thread(() -> {
            Report.setEntry("activity");
            JSONObject payload;
            try {
                payload = new ProbeRunner(this).run();
            } catch (Throwable t) {
                Log.e("PROBE", "fatal in ProbeRunner", t);
                payload = new JSONObject();
                Report.putFatal(payload, t);
            }
            Report.flush(this, payload, "activity");
            runOnUiThread(() -> {
                try {
                    finish();
                } catch (Throwable ignored) {
                    // 容器内可能不允许正常 finish，忽略
                }
            });
        }, "probe-runner").start();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || uiProbeDone) {
            return;
        }
        uiProbeDone = true;
        try {
            UiProbe.run(this);
        } catch (Throwable t) {
            Log.w("PROBE", "UiProbe failed: " + t);
        }
    }
}


