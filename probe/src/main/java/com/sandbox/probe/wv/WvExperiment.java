package com.sandbox.probe.wv;

/**
 * 一个 WebView 实验的数据（id / 标题 / 期望 / 结果）。
 *
 * 空骨架（2026-12-13）：先把数据结构定下来，功能从 {@code WebViewProbeActivity} 逐批搬入。
 * 只承载数据，不含执行逻辑，也不碰 View。
 */
public final class WvExperiment {

    /** 实验编号，如 "W2" / "E1"。 */
    public final String id;
    /** 一句话标题。 */
    public final String title;
    /** 期望结果（用于 UI 上对比显示）。 */
    public final String expectation;
    /** 实测结果；未跑为空串。 */
    public String result;

    public WvExperiment(String id, String title, String expectation) {
        this.id = id;
        this.title = title;
        this.expectation = expectation;
        this.result = "";
    }

    public WvExperiment withResult(String result) {
        this.result = result == null ? "" : result;
        return this;
    }

    /** 结果是否为期望值（仅精确前缀比对，给 UI 打 ✓/✗ 用）。 */
    public boolean matched() {
        return !expectation.isEmpty() && result.startsWith(expectation);
    }
}
