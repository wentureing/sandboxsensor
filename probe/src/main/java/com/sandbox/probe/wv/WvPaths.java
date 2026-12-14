package com.sandbox.probe.wv;

import android.content.Context;

import java.io.File;

/**
 * WebView 实验用的路径构造（纯函数，无 Android 依赖之外的副作用）。
 *
 * 空骨架（2026-12-13）：**唯一**决定「测哪条路径」的地方，便于把 E1 的对照（真实 / 合成）集中管理。
 */
public final class WvPaths {

    private WvPaths() { }

    /** 探针自己的 files 目录下的文件（真实存在，宿主的 getFilesDir）。 */
    public static File sandbox(Context ctx, String name) {
        return new File(ctx.getFilesDir(), name);
    }

    /** 合成路径：/data/user/0/&lt;guestPkg&gt;/files/&lt;name&gt; —— 真实文件系统里通常不存在。 */
    public static String synthetic(Context ctx, String name) {
        return "/data/user/0/" + ctx.getPackageName() + "/files/" + name;
    }

    /** /data/local/tmp 下的文件（容器不该改写的路径，W14 用）。 */
    public static String tmp(String name) {
        return "/data/local/tmp/" + name;
    }

    /** 共享存储自建目录（不含包名才不被嗅探，W-e 用）。 */
    public static String sharedNoPkg(String name) {
        return "/storage/emulated/0/vsandbox/" + name;
    }

    /** 外部私有目录（含宿主包名，W-c 用）。 */
    public static String externalPrivate(Context ctx, String name) {
        return "/storage/emulated/0/Android/data/" + ctx.getPackageName() + "/files/" + name;
    }
}
