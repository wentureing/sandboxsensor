package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.security.MessageDigest;

/**
 * 自身 getPackageInfo / getApplicationInfo 字段快照（PKGINFO 行；2026-12-16）。
 * 对照真机字段：路径 / uid / className / metaData / 组件详情 / receivers /
 * requestedPermissionsFlags / signatures / signingInfo / 自定义权限。
 */
public final class SelfPkgInfoStep implements WvStep {

    private final Activity act;
    private final WvRunner.Sink sink;

    public SelfPkgInfoStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        sink.onLine("PKGINFO begin");
        String pkg = act.getPackageName();
        sink.onLine("PKGINFO self=" + pkg);
        try {
            PackageManager pm = act.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            if (pi == null) {
                sink.onLine("PKGINFO base=null");
            } else {
                long lc = android.os.Build.VERSION.SDK_INT >= 28
                        ? pi.getLongVersionCode() : pi.versionCode;
                sink.onLine("PKGINFO base ver=" + pi.versionName
                        + " code=" + pi.versionCode + " long=" + lc);
                ApplicationInfo ai = pi.applicationInfo;
                if (ai == null) {
                    sink.onLine("PKGINFO app=null");
                } else {
                    sink.onLine("PKGINFO app uid=" + ai.uid
                            + " className=" + ai.className
                            + " process=" + ai.processName
                            + " target=" + ai.targetSdkVersion
                            + " min=" + ai.minSdkVersion
                            + " enabled=" + ai.enabled
                            + " flags=0x" + Integer.toHexString(ai.flags));
                    sink.onLine("PKGINFO dirs source=" + ai.sourceDir
                            + " data=" + ai.dataDir
                            + " lib=" + ai.nativeLibraryDir);
                    sink.onLine("PKGINFO meta="
                            + (ai.metaData == null ? "null" : "n=" + ai.metaData.size()));
                }
                sink.onLine("PKGINFO times install=" + pi.firstInstallTime
                        + " update=" + pi.lastUpdateTime);
            }

            PackageInfo perm = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            int rn = perm.requestedPermissions == null ? 0 : perm.requestedPermissions.length;
            int rf = perm.requestedPermissionsFlags == null ? -1 : perm.requestedPermissionsFlags.length;
            int sp = perm.permissions == null ? 0 : perm.permissions.length;
            String sample = (perm.requestedPermissionsFlags == null
                    || perm.requestedPermissionsFlags.length == 0)
                    ? "none" : Integer.toString(perm.requestedPermissionsFlags[0]);
            sink.onLine("PKGINFO perms req=" + rn + " reqFlags=" + rf
                    + " flags0=" + sample + " custom=" + sp);

            PackageInfo sig = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            if (sig.signatures == null || sig.signatures.length == 0) {
                sink.onLine("PKGINFO signatures=(none)");
            } else {
                sink.onLine("PKGINFO signatures=" + sig.signatures.length
                        + " sha1=" + sha1(sig.signatures[0]));
            }
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                PackageInfo si = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                sink.onLine("PKGINFO signingInfo="
                        + (si.signingInfo == null ? "null" : "present"));
            }

            PackageInfo comp = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES
                    | PackageManager.GET_SERVICES | PackageManager.GET_PROVIDERS
                    | PackageManager.GET_RECEIVERS);
            int an = comp.activities == null ? 0 : comp.activities.length;
            int sn = comp.services == null ? 0 : comp.services.length;
            int pn = comp.providers == null ? 0 : comp.providers.length;
            int rrn = comp.receivers == null ? 0 : comp.receivers.length;
            sink.onLine("PKGINFO comp activities=" + an + " services=" + sn
                    + " providers=" + pn + " receivers=" + rrn);
            if (an > 0) {
                ActivityInfo a0 = comp.activities[0];
                sink.onLine("PKGINFO act0 name=" + a0.name + " exported=" + a0.exported
                        + " theme=0x" + Integer.toHexString(a0.theme)
                        + " appInfo=" + (a0.applicationInfo != null));
            }
            if (sn > 0) {
                ServiceInfo s0 = comp.services[0];
                sink.onLine("PKGINFO svc0 name=" + s0.name
                        + " appInfo=" + (s0.applicationInfo != null));
            }

            ApplicationInfo ai2 = pm.getApplicationInfo(pkg, 0);
            sink.onLine("PKGINFO appInfo uid=" + (ai2 == null ? "null" : ai2.uid)
                    + " className=" + (ai2 == null ? "null" : ai2.className)
                    + " source=" + (ai2 == null ? "null" : ai2.sourceDir)
                    + " data=" + (ai2 == null ? "null" : ai2.dataDir));

            try {
                PackageInfo c = pm.getPackageInfo("com.nextvm.app", 0);
                sink.onLine("PKGINFO container=" + (c == null ? "null" : "pkg:" + c.packageName));
            } catch (Throwable t) {
                sink.onLine("PKGINFO container EX=" + t.getClass().getSimpleName());
            }
        } catch (Throwable t) {
            sink.onLine("PKGINFO FAIL " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        sink.onLine("PKGINFO end");
        next.run();
    }

    private static String sha1(android.content.pm.Signature sig) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(sig.toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "err:" + t.getClass().getSimpleName();
        }
    }
}
