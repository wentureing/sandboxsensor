package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 运行时身份/钩子痕迹快照（RT 行；2026-12-16）。
 * 双轨包名、ClassLoader/路径、Instrumentation/ActivityThread、WebView 当前包、线程名。
 */
public final class RuntimeIdentityStep implements WvStep {

    private final Activity act;
    private final WvRunner.Sink sink;

    public RuntimeIdentityStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        sink.onLine("RT begin");

        try {
            sink.onLine("RT pkg act=" + act.getPackageName()
                    + " base=" + act.getBaseContext().getPackageName()
                    + " appCtx=" + act.getApplicationContext().getPackageName());
        } catch (Throwable t) {
            sink.onLine("RT pkg EX=" + t.getClass().getSimpleName());
        }

        try {
            sink.onLine("RT ctx files=" + act.getFilesDir()
                    + " cache=" + act.getCacheDir()
                    + " codeCache=" + act.getCodeCacheDir()
                    + " data=" + act.getDataDir()
                    + " extFiles=" + act.getExternalFilesDir(null));
        } catch (Throwable t) {
            sink.onLine("RT ctx EX=" + t.getClass().getSimpleName());
        }

        try {
            ClassLoader cl = act.getClassLoader();
            sink.onLine("RT cl class=" + (cl == null ? "null" : cl.getClass().getName())
                    + " codePath=" + act.getPackageCodePath());
            if (cl != null) {
                Field pl = cl.getClass().getSuperclass() == null ? null
                        : findField(cl.getClass(), "pathList");
                if (pl != null) {
                    pl.setAccessible(true);
                    Object pathList = pl.get(cl);
                    if (pathList != null) {
                        Field pe = findField(pathList.getClass(), "pathElements");
                        if (pe != null) {
                            pe.setAccessible(true);
                            Object arr = pe.get(pathList);
                            if (arr instanceof Object[]) {
                                Object[] els = (Object[]) arr;
                                List<String> paths = new ArrayList<>();
                                for (Object e : els) {
                                    if (e == null) {
                                        continue;
                                    }
                                    Field f = findField(e.getClass(), "path");
                                    if (f != null) {
                                        f.setAccessible(true);
                                        Object p = f.get(e);
                                        if (p != null) {
                                            paths.add(String.valueOf(p));
                                        }
                                    }
                                }
                                sink.onLine("RT cl paths=" + paths);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            sink.onLine("RT cl EX=" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }

        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentActivityThread");
            cur.setAccessible(true);
            Object inst = cur.invoke(null);
            String instCls = inst == null ? "null" : inst.getClass().getName();
            String ins = "null";
            if (inst != null) {
                Field f = findField(inst.getClass(), "mInstrumentation");
                if (f != null) {
                    f.setAccessible(true);
                    Object o = f.get(inst);
                    ins = o == null ? "null" : o.getClass().getName();
                }
            }
            sink.onLine("RT activityThread=" + instCls + " instrumentation=" + ins);
        } catch (Throwable t) {
            sink.onLine("RT activityThread EX=" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }

        try {
            PackageInfo wp = WebView.getCurrentWebViewPackage();
            sink.onLine("RT webview=" + (wp == null ? "null"
                    : wp.packageName + " ver=" + wp.versionName + " code=" + wp.versionCode));
        } catch (Throwable t) {
            sink.onLine("RT webview EX=" + t.getClass().getSimpleName());
        }

        try {
            android.os.Looper lp = android.os.Looper.getMainLooper();
            Object q = lp == null ? null : lp.getQueue();
            sink.onLine("RT looper queue=" + (q == null ? "null" : q.getClass().getName()));
        } catch (Throwable t) {
            sink.onLine("RT looper EX=" + t.getClass().getSimpleName());
        }

        try {
            Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
            List<String> names = new ArrayList<>();
            int nextvm = 0;
            for (Thread th : all.keySet()) {
                String n = th.getName();
                if (n == null) {
                    continue;
                }
                String low = n.toLowerCase();
                if (low.contains("nextvm") || low.contains("hook") || low.contains("sandbox")) {
                    nextvm++;
                    if (names.size() < 8) {
                        names.add(n);
                    }
                }
            }
            sink.onLine("RT threads total=" + all.size() + " suspect=" + nextvm + " names=" + names);
        } catch (Throwable t) {
            sink.onLine("RT threads EX=" + t.getClass().getSimpleName());
        }

        sink.onLine("RT end");
        next.run();
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        return null;
    }
}
