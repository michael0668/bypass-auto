package com.michael.bypassauto;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 旁路供电探针。
 * 用途：确认 su 是否可用、导出 ColorOS 充电相关设置与 sysfs 节点，
 * 并通过"旁路关闭/开启"两次快照的差分，定位真正控制旁路的开关。
 */
public class ProbeActivity extends Activity {

    private static final String SNAP_A = "snap_a.txt";
    private static final String SNAP_B = "snap_b.txt";

    // 只把与充电/供电相关的差异放到"关键差异"里
    private static final Pattern KEY = Pattern.compile(
            "(?i)(charg|batt|bypass|power|current|voltage|capacity|input|vooc|suspend|disable|online)");

    private TextView out;
    private ScrollView scroll;
    private final List<Button> buttons = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        append("旁路探针 v0.1");
        append("顺序：① 插着电运行探测   ② 关闭旁路磁贴后拍快照A   ③ 开启旁路后拍快照B   ④ 比对 A/B");
        append("两次快照都要保持插电，只切换旁路开关，差异才干净。");
        append("报告可用「复制输出」导出。");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
    }

    private View buildUi() {
        int pad = dp(12);
        LinearLayout rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("一加旁路供电探针");
        title.setTextSize(19);
        title.setGravity(Gravity.START);
        rootLayout.addView(title);

        TextView hint = new TextView(this);
        hint.setText("需要临时 root。仅读取信息，不修改任何节点。");
        hint.setTextSize(12);
        hint.setPadding(0, dp(4), 0, dp(10));
        rootLayout.addView(hint);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button bProbe = addButton(row1, "运行探测", 1f);
        Button bCopy = addButton(row1, "复制输出", 1f);
        rootLayout.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button bA = addButton(row2, "快照A 旁路关", 1f);
        Button bB = addButton(row2, "快照B 旁路开", 1f);
        Button bDiff = addButton(row2, "比对 A/B", 1f);
        rootLayout.addView(row2);

        scroll = new ScrollView(this);
        out = new TextView(this);
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextSize(10.5f);
        out.setTextIsSelectable(true);
        scroll.addView(out, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(10);
        rootLayout.addView(scroll, lp);

        bProbe.setOnClickListener(v -> runTask("探测", () -> runRoot("probe")));
        bCopy.setOnClickListener(v -> copyAll());
        bA.setOnClickListener(v -> snapshot("A"));
        bB.setOnClickListener(v -> snapshot("B"));
        bDiff.setOnClickListener(v -> doDiff());
        return rootLayout;
    }

    private Button addButton(LinearLayout parent, String text, float weight) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        parent.addView(b, lp);
        buttons.add(b);
        return b;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void append(String s) {
        out.append(s + "\n");
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void setBusy(boolean busy) {
        for (Button b : buttons) b.setEnabled(!busy);
    }

    private String now() {
        return new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
    }

    private void runTask(String name, Callable<String> task) {
        setBusy(true);
        append("\n===== " + name + "  " + now() + " =====");
        pool.execute(() -> {
            String res;
            try {
                res = task.call();
            } catch (Throwable t) {
                res = "出错：" + t;
            }
            final String r = res == null ? "(无输出)" : res;
            ui.post(() -> {
                append(r);
                setBusy(false);
            });
        });
    }

    private void snapshot(String which) {
        runTask("快照 " + which, () -> {
            String raw = runRoot("snap");
            int idx = raw.indexOf("##SNAP##");
            if (idx < 0) {
                return "快照失败，未取到数据：\n" + raw;
            }
            String body = raw.substring(idx + "##SNAP##".length()).trim();
            if (body.isEmpty()) {
                return "快照为空，su 可能未生效。\n" + raw;
            }
            File f = new File(getFilesDir(), "A".equals(which) ? SNAP_A : SNAP_B);
            writeFile(f, body);
            return "已保存快照 " + which + "：" + body.split("\n").length + " 行";
        });
    }

    private void copyAll() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText("probe", out.getText().toString()));
        toast("已复制 " + out.getText().length() + " 字符");
    }

    // ---------- 执行 ----------

    private static class Res {
        int code;
        String out = "";
        String err = "";
    }

    private String runRoot(String mode) {
        File script;
        try {
            script = ensureScript();
        } catch (Exception e) {
            return "释放探测脚本失败：" + e;
        }
        String cmd = "sh " + script.getAbsolutePath() + " " + mode;
        Res r = exec(new String[]{"su", "-c", cmd}, 240);
        if (r.code == 0 && !r.out.isEmpty()) {
            return r.err.isEmpty() ? r.out : r.out + "\n[stderr]\n" + r.err;
        }
        // su 不可用时回退，便于判断是 root 问题还是脚本问题
        Res r2 = exec(new String[]{"/system/bin/sh", "-c", cmd}, 120);
        StringBuilder sb = new StringBuilder();
        sb.append("[su 不可用] exit=").append(r.code).append("  err=").append(clip(r.err, 400)).append("\n");
        sb.append("[已回退为应用自身权限，多数节点会读取失败]\n\n");
        sb.append(r2.out);
        if (!r2.err.isEmpty()) sb.append("\n[stderr]\n").append(r2.err);
        return sb.toString();
    }

    private Res exec(String[] cmd, int timeoutSec) {
        Res r = new Res();
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(false);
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
            t1.join(2000);
            t2.join(2000);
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
            byte[] buf = new byte[8192];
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

    private File ensureScript() throws Exception {
        File f = new File(getFilesDir(), "probe.sh");
        try (InputStream in = getAssets().open("probe.sh");
             FileOutputStream os = new FileOutputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        f.setReadable(true, false);
        f.setExecutable(true, false);
        return f;
    }

    // ---------- 差分 ----------

    private void doDiff() {
        runTask("比对 A/B", () -> {
            File fa = new File(getFilesDir(), SNAP_A);
            File fb = new File(getFilesDir(), SNAP_B);
            if (!fa.exists() || !fb.exists()) {
                return "缺少快照文件，请先拍 A 和 B。";
            }
            Map<String, String> a = loadMap(fa);
            Map<String, String> b = loadMap(fb);
            TreeSet<String> keys = new TreeSet<>();
            keys.addAll(a.keySet());
            keys.addAll(b.keySet());

            List<String> keyDiffs = new ArrayList<>();
            List<String> others = new ArrayList<>();
            for (String k : keys) {
                String va = a.get(k);
                String vb = b.get(k);
                if (va == null ? vb == null : va.equals(vb)) continue;
                String line = k + " = " + (va == null ? "<无>" : va) + "  ->  " + (vb == null ? "<无>" : vb);
                if (KEY.matcher(k).find()) keyDiffs.add(line);
                else others.add(line);
            }

            StringBuilder sb = new StringBuilder();
            sb.append("A=").append(a.size()).append(" 项  B=").append(b.size()).append(" 项");
            sb.append("  差异 ").append(keyDiffs.size() + others.size()).append(" 项\n\n");
            sb.append("## 关键差异（充电/供电）\n");
            if (keyDiffs.isEmpty()) sb.append("(无)\n");
            for (int i = 0; i < keyDiffs.size() && i < 300; i++) sb.append(keyDiffs.get(i)).append("\n");
            if (keyDiffs.size() > 300) sb.append("... 另有 ").append(keyDiffs.size() - 300).append(" 项\n");

            sb.append("\n## 其他差异（仅列前 40 项，共 ").append(others.size()).append(" 项）\n");
            for (int i = 0; i < others.size() && i < 40; i++) sb.append(others.get(i)).append("\n");
            return sb.toString();
        });
    }

    private Map<String, String> loadMap(File f) {
        Map<String, String> m = new TreeMap<>();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] all = new byte[(int) f.length()];
            int off = 0;
            while (off < all.length) {
                int n = in.read(all, off, all.length - off);
                if (n < 0) break;
                off += n;
            }
            String text = new String(all, 0, off, StandardCharsets.UTF_8);
            for (String line : text.split("\n")) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim();
                if (k.isEmpty()) continue;
                m.put(k, line.substring(i + 1).trim());
            }
        } catch (Exception ignored) {
        }
        return m;
    }

    private void writeFile(File f, String text) {
        try (FileOutputStream os = new FileOutputStream(f)) {
            os.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            toast("写文件失败：" + e.getMessage());
        }
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        s = s.trim();
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
