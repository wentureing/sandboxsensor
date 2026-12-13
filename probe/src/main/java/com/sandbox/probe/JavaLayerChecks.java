package com.sandbox.probe;

import android.content.Context;

/**
 * Java 层环境检查（默认执行）：采集宿主/容器两侧可比的 Java 面事实。
 *
 * 三通道输出：`files/java-layer.txt`、逐行 logcat（TAG=`PROBE_JL`）、结束时的 `R| ` 重放。
 * 重放是 Gaia 场景的唯一出口 —— Gaia 的私有目录 adb 取不到（见
 * docs/计划/计划-SDK行为测试靶.md §9.1）。
 */
public final class JavaLayerChecks {

    /** logcat 唯一出口用；与既有 `PROBE`/`WVP` 区分。 */
    public static final String TAG = "PROBE_JL";

    private JavaLayerChecks() { }

    /** TODO(9.2): 采集九组 + 三通道输出（从 ProbeJavaLayerActivity 搬迁）。 */
    public static void run(Context ctx) {
        // 骨架：留空以保证零行为变化，搬迁在下一批完成。
    }
}
