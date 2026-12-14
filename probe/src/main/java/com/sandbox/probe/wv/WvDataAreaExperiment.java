package com.sandbox.probe.wv;

import android.content.Context;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * E2：data 区假设 —— 同一份 HTML 放到 7 条路径，逐条 loadUrl 对比 content-type。
 *
 * 依据当前容器（ad79f66）实测：W2/W18（URL 在 /data/user/0/<host>/...）→ text/plain；
 * W19（URL 是 /sdcard/...，实际文件同样落在沙箱）→ text/html；W14（/data/local/tmp）→ text/html。
 * 假设：**判据是 URL 路径是否落在 /data/user/0/<host>/... 下**，而不是文件实际在哪。
 */
public final class WvDataAreaExperiment {

    private static final String HTML = "<html><body><h1>E2</h1></body></html>";

    private final Context ctx;
    private final WvRunner.Sink sink;
    private final List<String> paths = new ArrayList<>();
    private int index = 0;
    private Runnable onDone;

    public WvDataAreaExperiment(Context ctx, WvRunner.Sink sink) {
        this.ctx = ctx;
        this.sink = sink;
        // 动态沙箱根（getFilesDir 的父）—— 不能硬编码 com.nextvm.app（Gaia 里没有这个目录，E2 会全写失败）
        String root = ctx.getFilesDir().getParentFile().getAbsolutePath();
        paths.add(root + "/files/e2_files.html");
        paths.add(root + "/vsdata/e2_nonstd.html");
        paths.add(root + "/cache/e2_cache.html");
        paths.add(root + "/e2_root.html");
        paths.add("/data/data/" + ctx.getPackageName() + "/files/e2_data.html");
        paths.add("/storage/emulated/0/vsandbox/e2_vsbox.html");
        paths.add("/data/local/tmp/e2_tmp.html");
    }

    /** 主线程调用。 */
    public void run(final WebView wv) {
        run(wv, null);
    }

    /** 主线程调用；全部跑完后回调 onDone（用于串联 E3/E4 与 dumpReportToLogcat）。 */
    public void run(final WebView wv, final Runnable onDone) {
        this.onDone = onDone;
        next(wv);
    }

    private void next(final WebView wv) {
        if (index >= paths.size()) {
            sink.onLine("E2 done");
            if (onDone != null) onDone.run();
            return;
        }
        final String p = paths.get(index++);
        String writeResult;
        try {
            File f = new File(p);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(HTML.getBytes(StandardCharsets.UTF_8));
            o.close();
            writeResult = "OK exists=" + f.exists() + " len=" + f.length();
        } catch (Throwable t) {
            writeResult = "FAIL " + t;
        }
        sink.onLine("E2 " + p + " write=" + writeResult);
        WvMimeExperiments.loadAndReadMime(wv, "file://" + p, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String v) {
                sink.onLine("E2 " + p + " ct=" + v);
                next(wv);
            }
        });
    }
}
