package com.michael.bypassauto;

import android.content.Context;
import android.content.SharedPreferences;

/** 应用设置 */
public final class Prefs {

    private static final String FILE = "bypass";
    private static final String K_ENABLED = "enabled";
    private static final String K_THRESHOLD = "threshold";
    private static final String K_HYSTERESIS = "hysteresis";
    private static final String K_PAUSE_UNTIL = "pause_until";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return sp(c).getBoolean(K_ENABLED, false);
    }

    public static void setEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(K_ENABLED, v).apply();
    }

    public static int threshold(Context c) {
        return sp(c).getInt(K_THRESHOLD, 80);
    }

    public static void setThreshold(Context c, int v) {
        sp(c).edit().putInt(K_THRESHOLD, v).apply();
    }

    /** 退出旁路时回落多少个百分点，避免在阈值附近反复切换 */
    public static int hysteresis(Context c) {
        return sp(c).getInt(K_HYSTERESIS, 3);
    }

    /** 手动关旁路后的静默截止时间，避免兜底巡检马上又打开 */
    public static long pauseUntil(Context c) {
        return sp(c).getLong(K_PAUSE_UNTIL, 0L);
    }

    public static void setPauseUntil(Context c, long v) {
        sp(c).edit().putLong(K_PAUSE_UNTIL, v).apply();
    }

    public static boolean hideRecents(Context c) {
        return sp(c).getBoolean("hide_recents", false);
    }

    public static void setHideRecents(Context c, boolean v) {
        sp(c).edit().putBoolean("hide_recents", v).apply();
    }
}
