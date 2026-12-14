package com.sandbox.probe.wv;

import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * MIME 类 WebView 实验（W2 / W14 / W16 / W19 / W11）。
 *
 * 自包含的加载 + 读取（不依赖 {@code WebViewProbeActivity} 的 Next 链），
 * 通过 {@link Sink} 输出。只观测，不碰容器。
 */
public final class WvMimeExperiments {

    /** 输出口。 */
    public interface Sink {
        void onLine(String line);
    }

    /** 读 contentType 与 body 长度用的 JS（与既有 W 系列同一口径）。 */
    private static final String JS_PROBE =
            "(function(){try{return document.contentType+'|'+(document.body?document.body.innerText.length:-1);}catch(e){return 'JSERR|'+e;}})()";

    private WvMimeExperiments() { }

    /**
     * 加载一个 file:// URL 并读回 contentType 与 body 长度。
     *
     * @param wv   已建好的 WebView（主线程调用）
     * @param url  完整 url（如 file:///.../x.html）
     * @param cb   回调：value 形如 "text/html|123"
     */
    public static void loadAndReadMime(final WebView wv, final String url, final ValueCallback<String> cb) {
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String u) {
                view.evaluateJavascript(JS_PROBE, cb);
            }
        });
        wv.loadUrl(url);
    }

    /** W2：真实沙箱路径（getFilesDir() 下的文件）→ 期望 text/html，实测多为 text/plain。 */
    public static void runSandbox(final WebView wv, final java.io.File file, final Sink sink) {
        if (file == null) {
            sink.onLine("W2 skip: no file");
            return;
        }
        String url = "file://" + file.getAbsolutePath();
        sink.onLine("W2 url=" + url);
        loadAndReadMime(wv, url, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String v) {
                sink.onLine("W2 result=" + v);
            }
        });
    }
}
