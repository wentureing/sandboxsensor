package com.sandbox.probe.wv;

import android.content.Context;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * E7：WebSettings 开关 —— 显式打开 file access 相关开关后，同一路径的 content-type 是否变化。
 *
 * 对 /data/user/0/com.nextvm.app/files/e7_settings.html 做两次 loadUrl：
 *   ① 当前 settings（只打日志看值）
 *   ② setAllowFileAccess / setAllowFileAccessFromFileURLs / setAllowUniversalAccessFromFileURLs = true 后
 *
 * 若 ② 变 text/html ⇒ 根因是 settings；若仍是 text/plain ⇒ settings 无关（排除该方向）。
 */
public final class WvSettingsExperiment {

    private static final String HTML = "<html><body><h1>E7</h1></body></html>";

    private final Context ctx;
    private final WvRunner.Sink sink;

    public WvSettingsExperiment(Context ctx, WvRunner.Sink sink) {
        this.ctx = ctx;
        this.sink = sink;
    }

    /** 主线程调用；跑完后回调 onDone（可为 null）。 */
    public void run(final WebView wv, final Runnable onDone) {
        final String path = ctx.getFilesDir().getParentFile().getAbsolutePath() + "/files/e7_settings.html";
        try {
            File f = new File(path);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(HTML.getBytes(StandardCharsets.UTF_8));
            o.close();
            sink.onLine("E7 write OK exists=" + f.exists());
        } catch (Throwable t) {
            sink.onLine("E7 write FAIL: " + t);
            if (onDone != null) onDone.run();
            return;
        }
        WebSettings s = wv.getSettings();
        sink.onLine("E7 before: allowFileAccess=" + s.getAllowFileAccess()
                + " fromFileUrls=" + s.getAllowFileAccessFromFileURLs()
                + " universal=" + s.getAllowUniversalAccessFromFileURLs());
        load(wv, path, "E7.before", new Runnable() {
            @Override
            public void run() {
                WebSettings s2 = wv.getSettings();
                s2.setAllowFileAccess(true);
                s2.setAllowFileAccessFromFileURLs(true);
                s2.setAllowUniversalAccessFromFileURLs(true);
                sink.onLine("E7 after: allowFileAccess=" + s2.getAllowFileAccess()
                        + " fromFileUrls=" + s2.getAllowFileAccessFromFileURLs()
                        + " universal=" + s2.getAllowUniversalAccessFromFileURLs());
                load(wv, path, "E7.after", new Runnable() {
                    @Override
                    public void run() {
                        sink.onLine("E7 done");
                        if (onDone != null) onDone.run();
                    }
                });
            }
        });
    }

    private void load(final WebView wv, final String path, final String tag, final Runnable next) {
        WvMimeExperiments.loadAndReadMime(wv, "file://" + path, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String v) {
                sink.onLine(tag + " ct=" + v);
                next.run();
            }
        });
    }
}
