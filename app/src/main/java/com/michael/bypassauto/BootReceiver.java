package com.michael.bypassauto;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机或更新后按需恢复前台服务 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Prefs.enabled(context)) return;
        MonitorService.start(context);
        // 系统限制自启时，用 Shizuku 以 shell 身份兜底拉起前台服务
        if (ShizukuHelper.granted()) {
            ShizukuHelper.sh("am start-foreground-service -n "
                    + context.getPackageName() + "/.MonitorService");
        }
    }
}
