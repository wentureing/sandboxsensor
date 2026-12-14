package com.sandbox.probe.wv;

import android.webkit.WebView;

/**
 * 一个可推进的测试步骤（2026-12-14 栈式执行）。
 *
 * {@code run(wv, next)} 执行完（含异步回调）后**必须**调用 {@code next.run()}，
 * 由 {@link WvRunner} 推进到下一个步骤。
 */
public interface WvStep {

    void run(WebView wv, Runnable next);
}
