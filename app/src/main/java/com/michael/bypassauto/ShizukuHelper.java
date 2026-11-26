package com.michael.bypassauto;

import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** Shizuku 通道：以 shell 身份执行命令，免 root */
public final class ShizukuHelper {

    public static final int REQUEST_CODE = 1001;

    private ShizukuHelper() {
    }

    public static boolean running() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean granted() {
        try {
            if (!running()) return false;
            if (Shizuku.isPreV11()) return true;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void request() {
        try {
            if (running() && !Shizuku.isPreV11() && !granted()) {
                Shizuku.requestPermission(REQUEST_CODE);
            }
        } catch (Throwable ignored) {
        }
    }

    public static String status() {
        if (!running()) return "未运行";
        return granted() ? "已授权" : "未授权";
    }

    public static BypassController.Result sh(String cmd) {
        BypassController.Result r = new BypassController.Result();
        if (!granted()) {
            r.code = -2;
            r.err = "shizuku 未授权";
            return r;
        }
        Process p = null;
        try {
            p = spawn(new String[]{"sh", "-c", cmd});
            try {
                p.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            ByteArrayOutputStream e = new ByteArrayOutputStream();
            Thread t1 = pump(p.getInputStream(), o);
            Thread t2 = pump(p.getErrorStream(), e);
            boolean done = false;
            String waitErr = "";
            try {
                done = p.waitFor(10, TimeUnit.SECONDS);
            } catch (IllegalArgumentException iae) {
                // 某些 Shizuku 兼容实现（如 Stellar）不返回退出回调，只能靠输出判断
                waitErr = iae.toString();
            }
            t1.join(3000);
            t2.join(3000);
            r.out = new String(o.toByteArray(), "UTF-8");
            r.err = new String(e.toByteArray(), "UTF-8");
            if (done) {
                try {
                    r.code = p.exitValue();
                } catch (IllegalThreadStateException ite) {
                    r.code = -9;
                }
            } else {
                r.code = r.out.isEmpty() ? -9 : 0;
                if (!waitErr.isEmpty()) {
                    r.err = (r.err + " " + waitErr).trim();
                }
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            r.code = -1;
            r.err = t.toString();
            if (p != null) p.destroy();
        }
        return r;
    }

    /** Shizuku 13.x 把 newProcess 收成了 private，只能反射调用 */
    private static Process spawn(String[] cmd) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod(
                "newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, (Object) cmd, null, null);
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
}
