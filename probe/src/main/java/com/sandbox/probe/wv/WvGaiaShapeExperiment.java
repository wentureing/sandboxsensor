package com.sandbox.probe.wv;

import android.content.Context;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * E4：Gaia 形态路径 —— 复现 Gaia 的路径形状，看是否 text/html。
 *
 * Gaia 实测（W35a，2026-11）：
 *   /data/user/0/com.app.hider.../gaia/data/user/0/com.sandbox.probe/files/x.html → text/html
 * 本实验在同一容器内构造同形路径：
 *   /data/user/0/com.nextvm.app/gaia/data/user/0/<guest>/files/e4_gaia.html
 * 以及简化形态：
 *   /data/user/0/com.nextvm.app/data/user/0/<guest>/files/e4_b.html
 *
 * 若 text/html ⇒ 路径形状（含 data/user/0/&lt;guest&gt;/files）是关键 ⇒ 可把沙箱改成该形状。
 */
public final class WvGaiaShapeExperiment {

    private static final String HTML = "<html><body><h1>E4</h1></body></html>";

    private final Context ctx;
    private final WvRunner.Sink sink;
    private Runnable onDone;

    public WvGaiaShapeExperiment(Context ctx, WvRunner.Sink sink) {
        this.ctx = ctx;
        this.sink = sink;
    }

    /** 主线程调用。 */
    public void run(final WebView wv) {
        run(wv, null);
    }

    /** 主线程调用；跑完后回调 onDone。 */
    public void run(final WebView wv, final Runnable onDone) {
        this.onDone = onDone;
        final String guest = ctx.getPackageName();
        // 动态沙箱根（不硬编码 com.nextvm.app，否则在 Gaia 里 E4 会写失败）
        final String root = ctx.getFilesDir().getParentFile().getAbsolutePath();
        final String p1 = root + "/gaia/data/user/0/" + guest + "/files/e4_gaia.html";
        final String p2 = root + "/data/user/0/" + guest + "/files/e4_b.html";
        loadOne(wv, p1, "E4.gaia", p2, "E4.b");
    }

    private void loadOne(final WebView wv, final String path, final String tag,
                         final String nextPath, final String nextTag) {
        String writeResult;
        try {
            File f = new File(path);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(HTML.getBytes(StandardCharsets.UTF_8));
            o.close();
            writeResult = "OK exists=" + f.exists() + " len=" + f.length();
        } catch (Throwable t) {
            writeResult = "FAIL " + t;
        }
        sink.onLine(tag + " write=" + writeResult + " path=" + path);
        WvMimeExperiments.loadAndReadMime(wv, "file://" + path, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String v) {
                sink.onLine(tag + " ct=" + v);
                if (nextPath != null) {
                    loadOne(wv, nextPath, nextTag, null, null);
                } else {
                    sink.onLine("E4 done");
                    if (onDone != null) onDone.run();
                }
            }
        });
    }
}
