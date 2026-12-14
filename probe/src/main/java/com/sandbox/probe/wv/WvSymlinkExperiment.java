package com.sandbox.probe.wv;

import android.content.Context;
import android.system.Os;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * E3：symlink 判定 —— 区分「判据是 URL 字符串」还是「判据是实际路径」。
 *
 * target 在 /data/user/0/&lt;host&gt;/files/e3_target.html；
 * 在 /data/local/tmp/e3_link.html 建符号链接指向它（该目录探针可能无写权限，
 * 失败时输出提示，由 adb 建好后再跑）。
 *
 * loadUrl(link)：text/html ⇒ URL 字符串判据；text/plain ⇒ 实际路径判据。
 */
public final class WvSymlinkExperiment {

    private static final String HTML = "<html><body><h1>E3</h1></body></html>";
    private static final String LINK = "/data/local/tmp/e3_link.html";

    private final Context ctx;
    private final WvRunner.Sink sink;

    public WvSymlinkExperiment(Context ctx, WvRunner.Sink sink) {
        this.ctx = ctx;
        this.sink = sink;
    }

    /** 主线程调用。 */
    public void run(final WebView wv) {
        run(wv, null);
    }

    /** 主线程调用；跑完后回调 onDone。 */
    public void run(final WebView wv, final Runnable onDone) {
        final String target = ctx.getFilesDir().getParentFile().getAbsolutePath() + "/files/e3_target.html";
        // 1) 写 target
        try {
            File f = new File(target);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(HTML.getBytes(StandardCharsets.UTF_8));
            o.close();
            sink.onLine("E3 target=" + target + " exists=" + f.exists());
        } catch (Throwable t) {
            sink.onLine("E3 target write FAIL: " + t);
            if (onDone != null) onDone.run();
            return;
        }
        // 2) 尝试建 symlink（无权限则输出提示）
        try {
            new File(LINK).delete();
            Os.symlink(target, LINK);
            sink.onLine("E3 symlink OK " + LINK + " -> " + target);
        } catch (Throwable t) {
            sink.onLine("E3 symlink FAIL (" + t.getClass().getSimpleName() + ") —— 需 adb: ln -s " + target + " " + LINK);
        }
        // 3) 两个 URL 对比
        loadThen(wv, "file://" + target, "E3.target", new Runnable() {
            @Override
            public void run() {
                loadThen(wv, "file://" + LINK, "E3.link", new Runnable() {
                    @Override
                    public void run() {
                        sink.onLine("E3 done");
                        if (onDone != null) onDone.run();
                    }
                });
            }
        });
    }

    private void loadThen(final WebView wv, final String url, final String tag, final Runnable next) {
        WvMimeExperiments.loadAndReadMime(wv, url, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String v) {
                sink.onLine(tag + " url=" + url + " ct=" + v);
                next.run();
            }
        });
    }
}
