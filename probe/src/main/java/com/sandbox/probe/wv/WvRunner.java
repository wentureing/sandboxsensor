package com.sandbox.probe.wv;

import android.content.Context;
import android.webkit.WebView;

import java.util.ArrayList;
import java.util.List;

/**
 * WebView 实验的**栈式执行器**（2026-12-14 重写）。
 *
 * 背景：`WebViewProbeActivity.runAll` 原来是 20 层嵌套回调
 * （`loadAndCheck(... () -> loadAndCheck(... () -> ...))`），无法维护。
 * 现在每个实验是一个 {@link WvStep}，由本类按栈/队列顺序推进：
 *
 * <pre>
 *   WvRunner r = new WvRunner();
 *   r.add((wv, next) -> new WvDataAreaExperiment(ctx, sink).run(wv, next));
 *   r.add((wv, next) -> new WvSymlinkExperiment(ctx, sink).run(wv, next));
 *   r.onDone(() -> dumpReport());
 *   r.start(wv);
 * </pre>
 *
 * 只负责调度；不碰 View、不做 I/O。
 */
public final class WvRunner {

    /** 输出口。 */
    public interface Sink {
        void onLine(String line);
    }

    private final List<WvStep> steps = new ArrayList<>();
    private int index = 0;
    private Runnable onAllDone;

    /** 追加一个步骤（按加入顺序执行）。 */
    public WvRunner add(WvStep step) {
        steps.add(step);
        return this;
    }

    /** 全部步骤完成后的回调（可为 null）。 */
    public WvRunner onDone(Runnable r) {
        this.onAllDone = r;
        return this;
    }

    /** 已登记的步骤数。 */
    public int size() {
        return steps.size();
    }

    /** 开始执行（主线程调用）。 */
    public void start(final WebView wv) {
        index = 0;
        advance(wv);
    }

    private void advance(final WebView wv) {
        if (index >= steps.size()) {
            if (onAllDone != null) onAllDone.run();
            return;
        }
        WvStep step = steps.get(index++);
        step.run(wv, new Runnable() {
            @Override
            public void run() {
                advance(wv);
            }
        });
    }

    /** 占位：旧版构造签名兼容（当前 `runAll` 未使用）。 */
    public WvRunner(Context ctx, Sink sink) {
    }

    /** 默认构造。 */
    public WvRunner() {
    }
}
