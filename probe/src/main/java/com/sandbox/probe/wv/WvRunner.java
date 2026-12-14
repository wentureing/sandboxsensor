package com.sandbox.probe.wv;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * WebView 实验清单与执行（无 View 代码）。
 *
 * 空骨架（2026-12-13）：功能待从 {@code WebViewProbeActivity} 逐批搬入；
 * 迁移期旧类保留（不删除），`WebViewProbeActivity` 仍按原路径调用旧逻辑。
 */
public final class WvRunner {

    /** 结果输出回调（UI / 文件 / logcat 都通过它，执行逻辑不碰 View）。 */
    public interface Sink {
        void onLine(String line);
    }

    private final Context ctx;
    private final Sink sink;
    private final List<WvExperiment> experiments = new ArrayList<>();

    public WvRunner(Context ctx, Sink sink) {
        this.ctx = ctx;
        this.sink = sink;
    }

    /** 当前登记的实验（供 UI 展示）。 */
    public List<WvExperiment> experiments() {
        return experiments;
    }

    /**
     * TODO(2026-12-13): 搬入 W 系列（按回归必需清单），并新增 E 系列。
     * 迁移顺序见 docs/计划/计划-探针WebView部分整理-20261213.md 的 B-1..B-5。
     */
    public void runAll() {
        // 骨架：留空，先保证编译通过且不改变既有行为。
    }
}
