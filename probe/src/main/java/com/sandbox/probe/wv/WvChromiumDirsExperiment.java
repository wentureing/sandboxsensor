package com.sandbox.probe.wv;

import android.content.Context;
import android.util.Log;
import android.webkit.WebView;

import java.io.File;

/**
 * E8：Chromium 用哪些目录判「app 数据区」—— 逐个打印并算与 URL 的 startsWith。
 *
 * 源码依据：Chromium `base/android/java/.../PathUtils.java`：
 *   dataDir  = appContext.getDir(sDataDirectorySuffix, MODE_PRIVATE)   ← 走 Context.getDir
 *   cacheDir = appContext.getCacheDir()
 * 因此把 getDir(...) 也纳入观测（容器 override 过它）。
 */
public final class WvChromiumDirsExperiment {

    private static final String TAG = "WVP";

    private final Context ctx;
    private final WvRunner.Sink sink;
    /** 对比用的 URL 路径：取当前容器的 getFilesDir()/wvprobe18.html（不能硬编码 com.nextvm.app）。 */
    private final String urlPath;

    public WvChromiumDirsExperiment(Context ctx, WvRunner.Sink sink) {
        this.ctx = ctx;
        this.sink = sink;
        this.urlPath = ctx.getFilesDir().getAbsolutePath() + "/wvprobe18.html";
    }

    /** 主线程调用；本实验同步，跑完直接调 onDone。 */
    public void run(final WebView wv, final Runnable onDone) {
        sink.onLine("E8 url=" + urlPath);
        report("getDir(chrome)", safe(() -> ctx.getDir("chrome", Context.MODE_PRIVATE)));
        report("getDir(webview)", safe(() -> ctx.getDir("webview", Context.MODE_PRIVATE)));
        report("getFilesDir", ctx.getFilesDir());
        report("getCacheDir", ctx.getCacheDir());
        report("getCodeCacheDir", ctx.getCodeCacheDir());
        report("getDataDir", ctx.getDataDir());
        report("getDatabasePath(x)", ctx.getDatabasePath("x"));
        report("getExternalFilesDir(null)", ctx.getExternalFilesDir(null));
        report("getExternalCacheDir", ctx.getExternalCacheDir());
        report("getExternalMediaDirs[0]", first(ctx.getExternalMediaDirs()));
        sink.onLine("E8 done");
        if (onDone != null) onDone.run();
    }

    private void report(String tag, File f) {
        if (f == null) {
            sink.onLine("E8." + tag + " = null");
            return;
        }
        String p = f.getAbsolutePath();
        boolean exists;
        try {
            exists = f.exists();
        } catch (Throwable t) {
            exists = false;
        }
        sink.onLine("E8." + tag + " path=" + p + " exists=" + exists
                + " urlStartsWith=" + urlPath.startsWith(p));
    }

    private static File first(File[] arr) {
        return arr != null && arr.length > 0 ? arr[0] : null;
    }

    private interface Supplier {
        File get();
    }

    private static File safe(Supplier s) {
        try {
            return s.get();
        } catch (Throwable t) {
            Log.w(TAG, "E8 dir supplier failed: " + t);
            return null;
        }
    }
}
