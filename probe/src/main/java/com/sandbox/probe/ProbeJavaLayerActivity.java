package com.sandbox.probe;

import android.app.Activity;
import android.os.Bundle;

/**
 * 手动入口：采集逻辑在 {@link JavaLayerChecks}，Application 启动时已默认执行过。
 *
 * 本 Activity 只做一次重跑（便于"改完设置后再采一次"），不建 View。
 * 用法：`adb shell am start -n com.sandbox.probe/.ProbeJavaLayerActivity`。
 */
public class ProbeJavaLayerActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        JavaLayerChecks.rerun(this);
        finish();
    }
}
