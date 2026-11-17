package com.michael.bypassauto;

import android.content.Context;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * 旁路开关控制。
 * 探测已确认：ColorOS 把旁路状态存在 Settings.System 的 bypass_charge_state，
 * 磁贴组件是 com.oplus.battery/com.oplus.powermanager.fuelgaue.bypasscharge.BypassChargeTile。
 * 两条通道都用 root 执行，写完立刻读回校验。
 */
public final class BypassController {

    public static final String TILE =
            "com.oplus.battery/com.oplus.powermanager.fuelgaue.bypasscharge.BypassChargeTile";
    public static final String KEY_STATE = "bypass_charge_state";
    public static final String KEY_VALUE = "bypass_charge_value";

    private static final String BATT = "/sys/class/power_supply/battery";

    public static final class Result {
        public int code = -1;
        public String out = "";
        public String err = "";

        public boolean ok() {
            return code == 0;
        }

        public String text() {
            String s = out.trim();
            return s.isEmpty() ? err.trim() : s;
        }
    }

    private BypassController() {
    }

    public static Result sh(String cmd) {
        return exec(new String[]{"su", "-c", cmd}, 20);
    }

    public static Result sh(String cmd, int timeoutSec) {
        return exec(new String[]{"su", "-c", cmd}, timeoutSec);
    }

    /** 读取旁路开关：1 开，0 关，null 读取失败 */
    public static Integer readState() {
        Result r = sh("settings get system " + KEY_STATE);
        if (!r.ok()) return null;
        return parseInt(r.out.trim());
    }

    /** 免 root 读取：Settings.System 的读不需要权限 */
    public static int readStateCtx(Context c) {
        try {
            return Settings.System.getInt(c.getContentResolver(), KEY_STATE, 0);
        } catch (Exception e) {
            return 0;
        }
    }

    public static boolean canWriteSettings(Context c) {
        try {
            return Settings.System.canWrite(c);
        } catch (Exception e) {
            return false;
        }
    }

    /** 免 root 写入，需要用户在系统设置里授予「修改系统设置」 */
    public static Integer writeViaSettings(Context c, boolean on) {
        try {
            boolean written = Settings.System.putInt(c.getContentResolver(), KEY_STATE, on ? 1 : 0);
            if (!written) return null;
            sleep(300);
            return readStateCtx(c);
        } catch (Exception e) {
            return null;
        }
    }

    public static final class Apply {
        public boolean ok;
        public String channel = "无";
        public Integer state;
        public int current;
        public String status = "";
    }

    /**
     * full 版控制顺序：root -> Shizuku -> 系统设置 -> 磁贴。
     * shizuku 版只走 Shizuku：先点原生磁贴，再退回写设置。
     */
    public static Apply apply(Context c, boolean on) {
        Apply r = new Apply();
        int want = on ? 1 : 0;

        if ("shizuku".equals(BuildConfig.FLAVOR)) {
            return applyShizukuOnly(c, on, want, r);
        }

        Integer vRoot = writeState(on);
        if (vRoot != null && vRoot == want) {
            r.ok = true;
            r.channel = "root";
            r.state = vRoot;
            fillHardware(r);
            return r;
        }

        if (ShizukuHelper.granted()) {
            Integer vSh = writeStateViaShizuku(on);
            if (vSh != null && vSh == want) {
                r.ok = true;
                r.channel = "Shizuku";
                r.state = vSh;
                fillHardware(r);
                return r;
            }
        }

        if (canWriteSettings(c)) {
            Integer v = writeViaSettings(c, on);
            if (v != null && v == want) {
                r.ok = true;
                r.channel = "系统设置";
                r.state = v;
                fillHardware(r);
                return r;
            }
        }

        Integer vTile = clickTileAny();
        if (vTile != null && vTile == want) {
            r.ok = true;
            r.channel = "磁贴";
            r.state = vTile;
            fillHardware(r);
            return r;
        }

        r.state = readStateCtx(c);
        fillHardware(r);
        return r;
    }

    /** 仅 Shizuku：shell 身份先点原生磁贴，再退回直接写设置 */
    private static Apply applyShizukuOnly(Context c, boolean on, int want, Apply r) {
        if (!ShizukuHelper.granted()) {
            r.state = readStateCtx(c);
            r.channel = "Shizuku 未授权";
            fillHardware(r);
            return r;
        }

        Integer vTile = clickTileViaShizuku();
        if (vTile != null && vTile == want) {
            r.ok = true;
            r.channel = "Shizuku 磁贴";
            r.state = vTile;
            fillHardware(r);
            return r;
        }

        Integer vSet = writeStateViaShizuku(on);
        if (vSet != null && vSet == want) {
            r.ok = true;
            r.channel = "Shizuku 设置";
            r.state = vSet;
            fillHardware(r);
            return r;
        }

        r.state = readStateCtx(c);
        fillHardware(r);
        return r;
    }

    /** Shizuku 身份点一次原生磁贴 */
    public static Integer clickTileViaShizuku() {
        ShizukuHelper.sh("cmd statusbar click-tile " + TILE);
        sleep(1200);
        return readStateViaShizuku();
    }

    private static void fillHardware(Apply r) {
        r.current = readCurrentNow();
        r.status = readStatus();
    }

    /** ColorOS 充电保护开关，开启后会在上限处停充 */
    public static int readChargeProtection(Context c) {
        try {
            return Settings.System.getInt(c.getContentResolver(),
                    "regular_charge_protection_switch_state", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    public static int readProtectionLevel(Context c) {
        try {
            return Settings.System.getInt(c.getContentResolver(),
                    "regular_charge_protection_open_power_level", 0);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 读取系统原生阈值 */
    public static Integer readNativeThreshold() {
        Result r = sh("settings get system " + KEY_VALUE);
        if (!r.ok()) return null;
        return parseInt(r.out.trim());
    }

    /**
     * 通道 A：直接写 Settings，比重比点击磁贴更稳定。
     * 返回写入后读回的值，用于判断系统是否接受。
     */
    public static Integer writeState(boolean on) {
        sh("settings put system " + KEY_STATE + " " + (on ? 1 : 0));
        sleep(900);
        return readState();
    }

    /** 通道 S：写系统设置，不需要 root，只要求 Shizuku 已授权 */
    public static Integer writeStateViaShizuku(boolean on) {
        BypassController.Result r = ShizukuHelper.sh(
                "settings put system " + KEY_STATE + " " + (on ? 1 : 0)
                        + "; settings get system " + KEY_STATE);
        if (r.out.trim().isEmpty()) return null;
        return parseInt(r.out.trim());
    }

    public static Integer readStateViaShizuku() {
        BypassController.Result r = ShizukuHelper.sh("settings get system " + KEY_STATE);
        return parseInt(r.out.trim());
    }

    /** 用任意可用身份点一次原生磁贴 */
    public static Integer clickTileAny() {
        if (readState() != null) {
            sh("cmd statusbar click-tile " + TILE, 15);
            sleep(1200);
            return readState();
        }
        if (ShizukuHelper.granted()) {
            ShizukuHelper.sh("cmd statusbar click-tile " + TILE);
            sleep(1200);
            return readStateViaShizuku();
        }
        return null;
    }

    /** 通道 B：点一次原生磁贴，属于切换语义 */
    public static Integer clickTile() {
        sh("cmd statusbar click-tile " + TILE, 15);
        sleep(1200);
        return readState();
    }

    /** 把系统原生阈值同步成应用设置，保证快捷开关和系统 UI 显示一致 */
    public static void syncNativeThreshold(int value) {
        sh("settings put system " + KEY_VALUE + " " + value);
    }

    public static int readCurrentNow() {
        return readInt(BATT + "/current_now", 0);
    }

    public static int readCapacity() {
        return readInt(BATT + "/capacity", -1);
    }

    public static String readStatus() {
        return readText(BATT + "/status").trim();
    }

    private static Integer parseInt(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.isEmpty() || "null".equals(s)) return null;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int readInt(String path, int def) {
        String s = readText(path).trim();
        if (s.isEmpty()) return def;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String readText(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] buf = new byte[256];
            int n = in.read(buf);
            if (n <= 0) return "";
            return new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    static Result exec(String[] cmd, int timeoutSec) {
        Result r = new Result();
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            p = pb.start();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            ByteArrayOutputStream e = new ByteArrayOutputStream();
            Thread t1 = pump(p.getInputStream(), o);
            Thread t2 = pump(p.getErrorStream(), e);
            boolean done = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                r.code = -9;
            } else {
                r.code = p.exitValue();
            }
            t1.join(1500);
            t2.join(1500);
            r.out = new String(o.toByteArray(), StandardCharsets.UTF_8);
            r.err = new String(e.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            r.code = -1;
            r.err = ex.toString();
            if (p != null) p.destroy();
        }
        return r;
    }

    private static Thread pump(InputStream in, ByteArrayOutputStream sink) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[4096];
            int n;
            try {
                while ((n = in.read(buf)) > 0) sink.write(buf, 0, n);
            } catch (Exception ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
