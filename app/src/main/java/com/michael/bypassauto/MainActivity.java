package com.michael.bypassauto;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private TextView status;
    private TextView logView;
    private TextView thresholdLabel;
    private Switch autoSwitch;
    private Switch hideSwitch;
    private SeekBar seek;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private boolean ticking;
    private boolean binding;
    private volatile int zuiState = -1;
    private volatile long zuiStateAt;
    private volatile boolean zuiPolling;

    private final Shizuku.OnRequestPermissionResultListener shizukuListener =
            (code, grant) -> {
                if (code != ShizukuHelper.REQUEST_CODE) return;
                say("Shizuku 授权" + (grant == PackageManager.PERMISSION_GRANTED ? "成功" : "被拒绝"));
                refresh();
            };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            if (ticking) ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        Shizuku.addRequestPermissionResultListener(shizukuListener);
        if (Prefs.hideRecents(this)) {
            ui.postDelayed(() -> applyRecents(true), 300);
        }
        ticking = true;
        ui.post(tick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!ticking) {
            ticking = true;
            ui.post(tick);
        }
        syncSwitch();
        // 放在可见之后再拉起前台服务，避免部分系统在 onCreate 阶段拦住 FGS
        if (Prefs.enabled(this)) {
            MonitorService.start(this);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ticking = false;
        ui.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuListener);
        } catch (Throwable ignored) {
        }
        pool.shutdownNow();
    }

    private View buildUi() {
        int pad = dp(14);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextSize(20);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("插电后按阈值自动开启旁路供电");
        sub.setTextSize(12);
        sub.setPadding(0, dp(2), 0, dp(10));
        root.addView(sub);

        status = new TextView(this);
        status.setTypeface(Typeface.MONOSPACE);
        status.setTextSize(12.5f);
        status.setPadding(0, dp(6), 0, dp(10));
        root.addView(status);

        autoSwitch = new Switch(this);
        autoSwitch.setText("插电自动旁路");
        autoSwitch.setTextSize(14);
        root.addView(autoSwitch);

        hideSwitch = new Switch(this);
        hideSwitch.setText("从最近任务隐藏");
        hideSwitch.setTextSize(14);
        hideSwitch.setChecked(Prefs.hideRecents(this));
        root.addView(hideSwitch);

        thresholdLabel = new TextView(this);
        thresholdLabel.setTextSize(13);
        thresholdLabel.setPadding(0, dp(10), 0, 0);
        root.addView(thresholdLabel);

        seek = new SeekBar(this);
        seek.setMax(70);
        root.addView(seek);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button on = addButton(row1, "立即开旁路");
        Button off = addButton(row1, "立即关旁路");
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button test = addButton(row2, "通道自检");
        Button probe = addButton(row2, "探针");
        root.addView(row2);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        Button shizuku = addButton(row3, "Shizuku 授权");
        Button battery = addButton(row3, "电池白名单");
        root.addView(row3);

        TextView logTitle = new TextView(this);
        logTitle.setText("日志");
        logTitle.setTextSize(13);
        logTitle.setPadding(0, dp(12), 0, dp(4));
        root.addView(logTitle);

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(10.5f);
        logView.setTextIsSelectable(true);
        logView.setGravity(Gravity.TOP);
        logView.setMinLines(8);
        root.addView(logView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(root);

        int saved = Prefs.threshold(this);
        seek.setProgress(clamp(saved - 30));
        updateThresholdLabel(saved);

        autoSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (binding) return;
            Prefs.setEnabled(this, checked);
            if (checked) MonitorService.start(this);
            else MonitorService.stop(this);
            append("自动：" + (checked ? "开启" : "关闭"));
            if (checked && BypassController.isLenovo() && !ShizukuHelper.granted()) {
                append("联想机型需要 Shizuku（或 root）才能控制旁路，请安装 Shizuku 并授权");
            }
        });

        hideSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (binding) return;
            Prefs.setHideRecents(this, checked);
            applyRecents(checked);
            append(checked
                    ? "最近任务：已隐藏，回到桌面后再打开最近任务查看"
                    : "最近任务：已恢复显示");
        });

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                updateThresholdLabel(progress + 30);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                int v = sb.getProgress() + 30;
                Prefs.setThreshold(MainActivity.this, v);
                BypassController.syncNativeThreshold(v);
                append("阈值已设为 " + v + "%");
                if (v >= 100 && !BypassController.isLenovo()) {
                    int on = BypassController.readChargeProtection(MainActivity.this);
                    int cap = BypassController.readProtectionLevel(MainActivity.this);
                    if (on == 1) {
                        append("注意：系统充电保护已开启（上限 " + cap + "%），电量到不了 100%，"
                                + "需在 设置-电池-电池健康 里关闭");
                    }
                }
            }
        });

        on.setOnClickListener(v -> act("立即开旁路", () -> doSet(true)));
        off.setOnClickListener(v -> act("立即关旁路", () -> doSet(false)));
        test.setOnClickListener(v -> act("通道自检", this::selfTest));
        probe.setOnClickListener(v -> startActivity(new Intent(this, ProbeActivity.class)));
        shizuku.setOnClickListener(v -> {
            if (!ShizukuHelper.running()) {
                append("Shizuku 未运行：先打开 Shizuku，用无线调试或 root 启动服务");
                return;
            }
            ShizukuHelper.request();
            append("已请求 Shizuku 授权");
        });
        battery.setOnClickListener(v -> requestIgnoreBattery());

        return scroll;
    }

    private Button addButton(LinearLayout parent, String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), dp(4), dp(2), dp(4));
        parent.addView(b, lp);
        return b;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(70, v));
    }

    private void updateThresholdLabel(int v) {
        thresholdLabel.setText(v >= 100
                ? "阈值 100%：充满后开启旁路"
                : "阈值 " + v + "% 起开启旁路");
    }

    private void syncSwitch() {
        binding = true;
        autoSwitch.setChecked(Prefs.enabled(this));
        hideSwitch.setChecked(Prefs.hideRecents(this));
        binding = false;
    }

    /** 把当前任务从最近任务列表排除，仅影响卡片显示，不影响任务本身 */
    private void applyRecents(boolean hide) {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am == null) return;
            List<ActivityManager.AppTask> tasks = am.getAppTasks();
            for (ActivityManager.AppTask task : tasks) {
                task.setExcludeFromRecents(hide);
            }
        } catch (Exception ignored) {
        }
    }

    private void refresh() {
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = bi == null ? -1 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int plugged = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        boolean zui = BypassController.isLenovo();
        int state;
        if (zui) {
            pollZuiState();
            state = zuiState;
        } else {
            state = fastState();
        }
        int cur = BypassController.readCurrentNow(this) / 1000;
        String text = String.format(Locale.CHINA,
                "设备     %s\n插电     %s\n电量     %s%%\n旁路     state=%s\n电流     %s mA\n阈值     %d%%\nShizuku  %s\n服务     %s",
                zui ? "联想 ZUI（zuibattery）" : "ColorOS（Settings）",
                plugged != 0 ? "是" : "否",
                level < 0 ? "-" : String.valueOf(level),
                state < 0 ? "-" : String.valueOf(state),
                cur,
                Prefs.threshold(this),
                ShizukuHelper.status(),
                Prefs.enabled(this) ? "运行中" : "已关闭");
        status.setText(text);
    }

    /** ZUI 读一次状态要起 shell 进程，界面每秒刷新，这里做 5 秒节流 */
    private void pollZuiState() {
        long now = SystemClock.elapsedRealtime();
        if (zuiPolling || now - zuiStateAt < 5000) return;
        zuiPolling = true;
        pool.execute(() -> {
            try {
                zuiState = BypassController.state(MainActivity.this);
            } finally {
                zuiStateAt = SystemClock.elapsedRealtime();
                zuiPolling = false;
            }
        });
    }

    private int fastState() {
        try {
            return Settings.System.getInt(getContentResolver(), BypassController.KEY_STATE, -1);
        } catch (Exception e) {
            return -1;
        }
    }

    private interface Job {
        void run();
    }

    private void act(String name, Job job) {
        append("> " + name);
        pool.execute(() -> {
            try {
                job.run();
            } catch (Throwable t) {
                say("出错：" + t);
            }
        });
    }

    private void doSet(boolean on) {
        // 手动关旁路时静默 10 分钟，别让兜底巡检立刻纠回来
        Prefs.setPauseUntil(this, on ? 0L : System.currentTimeMillis() + 10 * 60_000L);
        BypassController.Apply r = BypassController.apply(this, on);
        say("结果 " + (r.ok ? "成功" : "未生效") + "，通道=" + r.channel
                + "，state=" + r.state + "，电流=" + (r.current / 1000) + "mA，" + r.status
                + (r.ok || r.err.isEmpty() ? "" : "，" + r.err));
    }

    /** 真实开一次旁路并对比电流，判断当前通道是否驱动硬件 */
    private void selfTest() {
        StringBuilder sb = new StringBuilder();
        int c0 = BypassController.readCurrentNow(this) / 1000;
        sb.append("初始     state=").append(BypassController.state(this))
                .append("  current=").append(c0).append("mA\n");
        if (BypassController.isLenovo()) {
            sb.append("通道     ").append(ShizukuHelper.granted()
                    ? "Shizuku → zuibattery" : "无（需要 Shizuku 或 root）").append("\n");
            BypassController.Result dr = ShizukuHelper.sh("id; which service; service call zuibattery 21");
            sb.append("诊断     code=").append(dr.code)
                    .append(" out=").append(dr.out.trim().replace("\n", " | "))
                    .append(" err=").append(dr.err.trim()).append("\n");
        } else {
            sb.append("写权限   ").append(BypassController.canWriteSettings(this) ? "已授予" : "未授予，只能走 root")
                    .append("\n");
        }

        BypassController.Apply r = BypassController.apply(this, true);
        BypassController.sleep(2500);
        int c1 = BypassController.readCurrentNow(this) / 1000;
        sb.append("开启     ok=").append(r.ok).append(" channel=").append(r.channel)
                .append(" state=").append(r.state).append(" current=").append(c1).append("mA\n");

        boolean dropped = c1 < c0 - 300;
        if (!r.ok) {
            sb.append("结论     通道未生效");
        } else if (dropped) {
            sb.append("结论     有效，电流下降约 ").append(c0 - c1).append("mA");
        } else {
            sb.append("结论     state 已变但电流未明显下降，可能只改了系统状态");
        }
        say(sb.toString());
    }

    private void requestIgnoreBattery() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                Toast.makeText(this, "无法打开设置", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void say(String s) {
        ui.post(() -> append(s));
    }

    private void append(String s) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
        logView.append("[" + t + "] " + s + "\n");
    }
}
