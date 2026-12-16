package com.sandbox.probe.identity;

import android.app.Activity;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;

import com.sandbox.probe.wv.WvRunner;

/** OAID 步骤公共工具（脱敏 / 异常短串 / resolve 摘要 / provider query）。 */
final class OaidUtil {

    private OaidUtil() {
    }

    static String ex(Throwable t) {
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    static String svc(ResolveInfo ri) {
        return ri == null || ri.serviceInfo == null
                ? "null" : ri.serviceInfo.packageName + "/" + ri.serviceInfo.name;
    }

    static String mask(String v) {
        if (v == null) {
            return "null";
        }
        if (v.isEmpty()) {
            return "";
        }
        if (v.length() <= 6) {
            return v;
        }
        String zero = "";
        if (v.matches("0+")) {
            zero = "(allzero)";
        }
        return "len" + v.length() + ":" + v.substring(0, 2) + "****"
                + v.substring(v.length() - 2) + zero;
    }

    static void queryValue(Activity act, WvRunner.Sink sink, String tag, String uriStr, String[] selArgs) {
        try (Cursor c = act.getContentResolver().query(Uri.parse(uriStr), null, null, selArgs, null)) {
            if (c == null) {
                sink.onLine("OAID " + tag + " cursor=null");
                return;
            }
            String[] cols = c.getColumnNames();
            String value = "(no-value-col)";
            int idx = c.getColumnIndex("value");
            if (c.moveToFirst() && idx >= 0) {
                value = mask(c.getString(idx));
            }
            sink.onLine("OAID " + tag + " cols=" + (cols == null ? "null" : String.join(",", cols))
                    + " rows=" + c.getCount() + " value=" + value);
        } catch (Throwable t) {
            sink.onLine("OAID " + tag + " EX=" + ex(t));
        }
    }
}
