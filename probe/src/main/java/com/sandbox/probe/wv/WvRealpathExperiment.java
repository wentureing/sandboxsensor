package com.sandbox.probe.wv;

import android.content.Context;

import java.io.File;

/**
 * E 系列：realpath 判定（决定 WebView `file://` 的 MIME 是否按扩展名来）。
 *
 * 依据 `content/browser/loader/file_url_loader_factory.cc`：
 * `full_path = base::MakeAbsoluteFilePath(path)`（= realpath）→ `GetMimeTypeFromFile(full_path)`；
 * 失败才 `SniffMimeType`，而 `file://` + `ForceSniffFileUrlsForHtml::kDisabled` 不给 text/html。
 * ⇒ 「guest 看到但真实 FS 不存在的路径」必然 `text/plain`。
 *
 * 本类只做观测（不碰 View、不改容器）；输出通过 {@link WvRunner.Sink}。
 */
public final class WvRealpathExperiment {

    private final Context ctx;
    private final WvRunner.Sink sink;

    public WvRealpathExperiment(Context ctx, WvRunner.Sink sink) {
        this.ctx = ctx;
        this.sink = sink;
    }

    /** 对同一文件取「真实沙箱路径」与「合成路径」两条，比较 exists / len / canonicalPath。 */
    public WvExperiment run(File realFile) {
        WvExperiment e = new WvExperiment("E1", "realpath 判定", "synth canonical 失败 或 与 real 不同");
        if (realFile == null) {
            sink.onLine("E1 skip: no file");
            return e.withResult("skip");
        }
        String realPath = realFile.getAbsolutePath();
        String synth = WvPaths.synthetic(ctx, realFile.getName());
        sink.onLine("E1.0 real=" + realPath);
        sink.onLine("E1.1 synthetic=" + synth);
        String realInfo = check("E1.real", realPath);
        String synthInfo = check("E1.synth", synth);
        return e.withResult(realInfo + " || " + synthInfo);
    }

    private String check(String tag, String path) {
        File f = new File(path);
        String exists;
        String len;
        String canon;
        try { exists = String.valueOf(f.exists()); } catch (Throwable t) { exists = "EX:" + t.getClass().getSimpleName(); }
        try { len = String.valueOf(f.length()); } catch (Throwable t) { len = "EX:" + t.getClass().getSimpleName(); }
        try {
            canon = f.getCanonicalPath();
        } catch (Throwable t) {
            canon = "EX:" + t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ":" + t.getMessage());
        }
        sink.onLine(tag + " exists=" + exists + " len=" + len + " canonical=" + canon);
        return "exists=" + exists + " canonical=" + canon;
    }
}
