package com.michael.bypassauto;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.IBinder;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 常驻监控：插电后按阈值切换旁路。
 * 数据源用 ACTION_BATTERY_CHANGED 的粘性广播，省电且不依赖轮询。
 */
public class MonitorService extends Service {

    private static final String CHANNEL = "monitor";
    private static final int NOTI_ID = 1;

    private ExecutorService pool;
    private BroadcastReceiver receiver;

    private int lastLevel = -1;
    private int lastPlugged = -1;
    private volatile String lastText = "等待插电";

    public static void start(Context c) {
        Intent i = new Intent(c, MonitorService.class);
        try {
            c.startForegroundService(i);
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, MonitorService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        pool = Executors.newSingleThreadExecutor();
        createChannel();
        startForeground(NOTI_ID, buildNotification(lastText));
        // ZUI 的应用分身会在副用户里再跑一份同样的服务，只允许主用户控制硬件
        if (android.os.Process.myUid() / 100000 != 0) {
            stopSelf();
            return;
        }
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                handle(intent);
            }
        };
        Intent sticky = registerReceiver(receiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (sticky != null) {
            handle(sticky);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
        }
        if (pool != null) pool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void handle(Intent intent) {
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        boolean charging = plugged != 0;

        boolean plugChanged = plugged != lastPlugged;
        if (level == lastLevel && !plugChanged) {
            return;
        }
        lastLevel = level;
        lastPlugged = plugged;

        if (!Prefs.enabled(this)) {
            notify(charging ? "自动已关闭，充电中 " + level + "%" : "自动已关闭");
            return;
        }
        if (!plugChanged && !charging) {
            notify("未插电 " + level + "%");
            return;
        }

        final int lv = level;
        final boolean ch = charging;
        pool.execute(() -> evaluate(ch, lv));
    }

    private void evaluate(boolean charging, int level) {
        int threshold = Prefs.threshold(this);
        int state = BypassController.state(this);

        if (!charging) {
            if (state == 1) {
                setBypass(false, "拔电复位");
            } else {
                notify("已拔电，旁路关闭");
            }
            return;
        }

        // 到达预设阈值，或已经充满 100%，两种情况都开启旁路
        boolean reached = level >= threshold || level >= 100;
        if (reached) {
            if (state == 0) {
                String why = level >= 100
                        ? "电量已满 100%"
                        : "电量 " + level + "% 达到阈值 " + threshold + "%";
                setBypass(true, why);
            } else {
                notify("旁路保持中 " + level + "%");
            }
        } else {
            notify("充电中 " + level + "%（阈值 " + threshold + "%）");
        }
    }

    private void setBypass(boolean on, String reason) {
        BypassController.Apply r = BypassController.apply(this, on);
        String text = (r.ok ? "已" : "未能") + (on ? "开启" : "关闭")
                + "旁路（" + r.channel + "，" + reason + "，"
                + (r.current / 1000) + "mA " + r.status + "）";
        if (!r.ok && !r.err.isEmpty()) {
            text += " " + r.err;
        }
        notify(text);
    }

    private void notify(String text) {
        lastText = text;
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                    .notify(NOTI_ID, buildNotification(text));
        } catch (Exception ignored) {
        }
    }

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL, "旁路监控", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setSound(null, null);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(String text) {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .build();
    }
}
