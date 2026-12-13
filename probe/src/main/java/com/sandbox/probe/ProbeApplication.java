package com.sandbox.probe;

import android.app.Application;
import android.content.Context;

/**
 * 记录最早的启动时序点。
 *
 * 目的：验证「承接必须在 Provider 之前完成」这一结论（见 07 文档 §2）：
 *   attachBaseContext → ContentProvider.onCreate → Application.onCreate
 * 注意顺序不是直觉上的 Application 先于 Provider。
 */
public class ProbeApplication extends Application {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Report.mark("Application.attachBaseContext");
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Report.mark("Application.onCreate");
        // 验证 Application.mBase 是否已在本回调之前换成 VirtualContext。
        // Provider/Activity 的 getPackageName() 走它们自己的 ctx，测不到这一点。
        Report.appIdentity(this);
        // 环境检查默认执行（Gaia 里只能靠 logcat，见计划 §9）。
        JavaLayerChecks.run(this);
    }
}
