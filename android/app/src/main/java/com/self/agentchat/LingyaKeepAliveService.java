package com.self.agentchat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import com.self.agentchat.admin.AgentDeviceAdminReceiver;

/** 前台常驻服务：让灵芽进程和后台对话在切换 App 后尽量不被系统回收。 */
public class LingyaKeepAliveService extends Service {
    private static final String CHANNEL_ID = "lingya_keepalive";
    private static final int NOTIFY_ID = 1001;
    private PowerManager.WakeLock screenLock;
    private Handler watchdog;
    private final Runnable watchdogTask = new Runnable() {
        @Override
        public void run() {
            try { keepScreenOnForDeviceOwner(); } catch (Exception e) { }
            try { ensureWirelessDebuggingForDeviceOwner(); } catch (Exception e) { }
            if (watchdog != null) watchdog.postDelayed(this, 15000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startAsForeground();
        keepScreenOnForDeviceOwner();
        watchdog = new Handler(Looper.getMainLooper());
        watchdog.postDelayed(watchdogTask, 15000);
    }

    private void keepScreenOnForDeviceOwner() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            if (dpm == null || !dpm.isDeviceOwnerApp(getPackageName())) return;
            if (screenLock != null && screenLock.isHeld()) return;
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            if (screenLock != null && screenLock.isHeld()) {
                if (pm.isInteractive()) return;
                try { screenLock.release(); } catch (Exception e) { }
                screenLock = null;
            }
            screenLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "Lingya:screenOn");
            screenLock.setReferenceCounted(false);
            screenLock.acquire();
        } catch (Exception e) { }
    }

    private void ensureWirelessDebuggingForDeviceOwner() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            if (dpm == null || !dpm.isDeviceOwnerApp(getPackageName())) return;
            int on = Settings.Global.getInt(getContentResolver(), "adb_wifi_enabled", -1);
            if (on == 0) {
                ComponentName admin = new ComponentName(this, AgentDeviceAdminReceiver.class);
                dpm.setGlobalSetting(admin, "adb_wifi_enabled", "1");
            }
        } catch (Exception e) { }
    }

    @Override
    public void onDestroy() {
        try { if (watchdog != null) watchdog.removeCallbacks(watchdogTask); } catch (Exception e) { }
        try { if (screenLock != null && screenLock.isHeld()) screenLock.release(); } catch (Exception e) { }
        super.onDestroy();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startAsForeground();
        return START_STICKY;
    }

    private void startAsForeground() {
        try {
            createChannel();
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFY_ID, n);
            }
        } catch (Exception e) { }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel c = new NotificationChannel(CHANNEL_ID, "灵芽待命", NotificationManager.IMPORTANCE_LOW);
            c.setDescription("灵芽悬浮语音对话的常驻通知");
            c.setShowBadge(false);
            nm.createNotificationChannel(c);
        } catch (Exception e) { }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("灵芽正在待命")
            .setContentText("悬浮语音对话可用")
            .setOngoing(true)
            .setContentIntent(pi)
            .build();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
