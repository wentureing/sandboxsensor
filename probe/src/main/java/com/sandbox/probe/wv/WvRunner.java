package com.sandbox.probe.wv;

import android.content.Context;
import android.webkit.WebView;

import java.util.ArrayList;
import java.util.List;

/**
 * WebView 实验的**栈式执行器**（2026-12-14；支持「栈嵌套栈」与开关）。
 *
 * 一个 {@link WvRunner} 本身就是一个 {@link WvStep}：`run(wv, next)` = 跑完自己的步骤后调 `next`。
 * 因此可以把**一组实验**（子栈）当成一个步骤塞进上层栈：{@link #addGroup}
 *
 * <pre>
 *   WvRunner root = new WvRunner("root").sink(rec::onLine);
 *   WvRunner eGroup = new WvRunner("E");
 *   eGroup.add("E2", (wv, nx) -> new WvDataAreaExperiment(ctx, sink).run(wv, nx));
 *   eGroup.add("E3", (wv, nx) -> new WvSymlinkExperiment(ctx, sink).run(wv, nx));
 *   root.addGroup(eGroup);
 *   root.onDone(() -> dumpReport());
 *   root.start(wv);
 * </pre>
 *
 * 开关：每个条目有 {@code label} 与 {@code enabled}；
 * {@link #enable(String, boolean)} / {@link #enableOnly(String)} 可按 label 控制。
 *
 * 只负责调度：不碰 View、不做 I/O。
 */
public final class WvRunner implements WvStep {

    /** 输出口。 */
    public interface Sink {
        void onLine(String line);
    }

    /** 一个步骤：执行完后必须调 next。 */
    public interface Step {
        void run(WebView wv, Runnable next);
    }

    private static final class Entry {
        final String label;
        final Step step;
        boolean enabled = true;

        Entry(String label, Step step) {
            this.label = label;
            this.step = step;
        }
    }

    private final String name;
    private final List<Entry> entries = new ArrayList<>();
    private int index = 0;
    private Runnable onAllDone;
    private Sink sink;

    public WvRunner() {
        this("");
    }

    public WvRunner(String name) {
        this.name = name == null ? "" : name;
    }

    /** 输出口（可选）：会打 BEGIN/END/SKIP 行。 */
    public WvRunner sink(Sink s) {
        this.sink = s;
        return this;
    }

    public WvRunner add(Step step) {
        return add("", step);
    }

    /** 追加一个带 label 的步骤。 */
    public WvRunner add(String label, Step step) {
        entries.add(new Entry(label == null ? "" : label, step));
        return this;
    }

    /** 追加一个「组」（栈嵌套栈）：组的名字成为它的 label。 */
    public WvRunner addGroup(WvRunner group) {
        return add(group.name, group);
    }

    /** 开关：把 label 匹配的条目启用/禁用（label 为 null/空 = 全部）。 */
    public WvRunner enable(String label, boolean on) {
        for (Entry e : entries) {
            if (label == null || label.isEmpty() || label.equals(e.label)) {
                e.enabled = on;
            }
        }
        return this;
    }

    /** 只启用 csv 里列出的 label（其余禁用）；空/ null = 不改。 */
    public WvRunner enableOnly(String csv) {
        if (csv == null || csv.trim().isEmpty()) {
            return this;
        }
        String[] parts = csv.split(",");
        for (Entry e : entries) {
            boolean hit = false;
            for (String p : parts) {
                if (e.label.equals(p.trim())) {
                    hit = true;
                    break;
                }
            }
            e.enabled = hit;
        }
        return this;
    }

    public WvRunner onDone(Runnable r) {
        this.onAllDone = r;
        return this;
    }

    public int size() {
        return entries.size();
    }

    /** 开始执行（主线程调用）。 */
    public void start(final WebView wv) {
        index = 0;
        advance(wv);
    }

    /** 作为一步被上层栈调用：跑完后调 next。 */
    @Override
    public void run(WebView wv, Runnable next) {
        this.onAllDone = next;
        start(wv);
    }

    private void advance(final WebView wv) {
        while (index < entries.size()) {
            final Entry e = entries.get(index++);
            if (!e.enabled) {
                line("SKIP " + labelOf(e));
                continue;
            }
            line("BEGIN " + labelOf(e));
            e.step.run(wv, new Runnable() {
                @Override
                public void run() {
                    line("END " + labelOf(e));
                    advance(wv);
                }
            });
            return;
        }
        if (onAllDone != null) {
            onAllDone.run();
        }
    }

    private String labelOf(Entry e) {
        if (!name.isEmpty() && !e.label.isEmpty()) {
            return name + "." + e.label;
        }
        return !name.isEmpty() ? name : e.label;
    }

    private void line(String s) {
        if (sink != null) {
            sink.onLine(s);
        }
    }

    /** 兼容旧签名（当前 `runAll` 用无参）。 */
    public WvRunner(Context ctx, Sink sink) {
        this("");
        this.sink = sink;
    }
}
