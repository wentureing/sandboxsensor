package com.sandbox.probe;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import java.io.File;
import java.io.FileOutputStream;

/**
 * W43（2026-12-15）：容器绘制链探针（独立 Activity；只观测，不依赖 Compose）。
 *
 * 目的：把 deepseek 崩溃栈里的那条链（ThreadedRenderer.draw → ViewGroup.dispatchGetDisplayList
 * → View.onDraw）在容器里复现一次：
 *   - 自定义 View + HARDWARE layer + Canvas/Path 绘制 + 连续 invalidate 30 帧；
 *   - 记录：onDraw 次数、异常（若有）类名/消息、帧是否提交、Activity 是否存活。
 * 用法：`LAUNCH_ACTIVITY --es pkg com.sandbox.probe --es activity com.sandbox.probe.ProbeDrawActivity`
 * 结果：guest `files/w43-result.txt` + logcat `WVP`（W 级）。
 */
public class ProbeDrawActivity extends Activity {

    private static final String TAG = "WVP";
    private static final String OUT = "w43-result.txt";
    private final StringBuilder sb = new StringBuilder();
    private int drawCount = 0;
    private Throwable lastError = null;
    private DrawView view;
    private int frame = 0;

    private void rec(String s) {
        sb.append(s).append('\n');
        Log.w(TAG, "W43 " + s);
    }

    private void flush() {
        try {
            File f = new File(getFilesDir(), OUT);
            FileOutputStream o = new FileOutputStream(f, false);
            o.write(sb.toString().getBytes("UTF-8"));
            o.close();
        } catch (Throwable t) {
            Log.w(TAG, "W43 flush FAIL: " + t);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rec("start pkg=" + getPackageName());
        try {
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            view = new DrawView(this);
            root.addView(view, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 200));
            setContentView(root);
            view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            rec("View created, layerType=HARDWARE");
        } catch (Throwable t) {
            rec("View create FAIL: " + t.getClass().getName() + ": " + t.getMessage());
            flush();
            return;
        }
        final Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                // 30 帧 invalidate（每帧 16ms），制造连续 draw
                if (frame < 30) {
                    frame++;
                    try {
                        view.invalidate();
                    } catch (Throwable t) {
                        lastError = t;
                        rec("invalidate FAIL: " + t.getClass().getName() + ": " + t.getMessage());
                    }
                    h.postDelayed(this, 16);
                } else {
                    rec("done draws=" + drawCount + " err=" +
                            (lastError == null ? "none" : lastError.getClass().getName() + ":" + lastError.getMessage()));
                    rec("isFinishing=" + isFinishing() + " isDestroyed=" + isDestroyed());
                    // W44（2026-12-15）：窗口服务代理返回给 app 的窗口几何/insets（与宿主对照）
                    try {
                        if (android.os.Build.VERSION.SDK_INT >= 30) {
                            android.view.WindowMetrics cur = getWindowManager().getCurrentWindowMetrics();
                            android.view.WindowMetrics max = getWindowManager().getMaximumWindowMetrics();
                            rec("W44 curBounds=" + cur.getBounds() + " maxBounds=" + max.getBounds());
                            rec("W44 curInsets=" + cur.getWindowInsets().getInsets(
                                    android.view.WindowInsets.Type.systemBars()));
                        }
                    } catch (Throwable t) {
                        rec("W44 metrics FAIL: " + t.getClass().getName() + ": " + t.getMessage());
                    }
                    try {
                        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                        rec("W44 display real=" + dm.widthPixels + "x" + dm.heightPixels + " density=" + dm.densityDpi);
                        rec("W44 rootInsets=" + (view.getRootWindowInsets() == null ? "null"
                                : String.valueOf(view.getRootWindowInsets())));
                    } catch (Throwable t) {
                        rec("W44 display FAIL: " + t.getClass().getName() + ": " + t.getMessage());
                    }
                    flush();
                }
            }
        }, 300);
    }

    @Override
    protected void onDestroy() {
        rec("onDestroy draws=" + drawCount);
        flush();
        super.onDestroy();
    }

    /** 自定义绘制：Path + 颜色 + 文字，复刻 Compose 常做的 Canvas 绘制 */
    private class DrawView extends View {
        private final Paint paint = new Paint();
        private final Path path = new Path();

        DrawView(Context c) {
            super(c);
            paint.setAntiAlias(true);
            paint.setColor(Color.RED);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            drawCount++;
            try {
                super.onDraw(canvas);
                canvas.drawColor(Color.WHITE);
                path.reset();
                path.moveTo(0, 0);
                path.lineTo(100, 50);
                path.lineTo(50, 100);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawText("W43 frame " + frame, 10, 150, paint);
            } catch (Throwable t) {
                lastError = t;
                rec("onDraw FAIL: " + t.getClass().getName() + ": " + t.getMessage());
            }
        }
    }
}
