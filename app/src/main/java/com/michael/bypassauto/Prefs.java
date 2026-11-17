package com.michael.bypassauto;

import android.content.Context;
import android.content.SharedPreferences;

/** 应用设置 */
public final class Prefs {

    private static final String FILE = "bypass";
    private static final String K_ENABLED = "enabled";
    private static final String K_THRESHOLD = "threshold";
    private static final String K_HYSTERESIS = "hysteresis";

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

    public static boolean hideRecents(Context c) {
        return sp(c).getBoolean("hide_recents", false);
    }

    public static void setHideRecents(Context c, boolean v) {
        sp(c).edit().putBoolean("hide_recents", v).apply();
    }
}
