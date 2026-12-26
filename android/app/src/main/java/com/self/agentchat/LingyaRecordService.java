package com.self.agentchat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 本地录屏：MediaProjection + MediaRecorder，保存到 Movies/LingYa。 */
public class LingyaRecordService extends Service {
    public static final String ACTION_START = "com.self.linger.record.START";
    public static final String ACTION_STOP = "com.self.linger.record.STOP";
    private static final String CHANNEL_ID = "lingya_record";
    private static final int NOTIFY_ID = 1002;

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private MediaRecorder recorder;
    private ParcelFileDescriptor pfd;
    private Uri videoUri;
    private boolean recording = false;
    private boolean stopping = false;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopRecording();
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundNotification();
        if (intent != null && intent.hasExtra("data")) {
            startCapture(intent.getIntExtra("resultCode", 0), (Intent) intent.getParcelableExtra("data"));
        }
        return START_NOT_STICKY;
    }

    private void startForegroundNotification() {
        try {
            createChannel();
            Notification n = buildNotification("灵芽正在准备录屏", "正在等待系统授权");
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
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
            NotificationChannel c = new NotificationChannel(CHANNEL_ID, "灵芽录屏", NotificationManager.IMPORTANCE_LOW);
            c.setDescription("灵芽屏幕录制");
            c.setShowBadge(false);
            nm.createNotificationChannel(c);
        } catch (Exception e) { }
    }

    private Notification buildNotification(String title, String text) {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open, flags);
        Intent stop = new Intent(this, LingyaRecordService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_pause, "停止录屏", stopPi).build())
            .build();
    }

    private void updateNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFY_ID, buildNotification("灵芽正在录屏", text));
        } catch (Exception e) { }
    }

    private void startCapture(int resultCode, Intent data) {
        if (recording) return;
        try {
            MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mgr == null) throw new Exception("系统不支持录屏");
            projection = mgr.getMediaProjection(resultCode, data);
            if (projection == null) throw new Exception("录屏授权无效");
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    if (recording && !stopping) stopRecording();
                }
            }, new Handler(Looper.getMainLooper()));

            ContentValues v = new ContentValues();
            String name = "LingYa_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date()) + ".mp4";
            v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/LingYa");
            videoUri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            if (videoUri == null) throw new Exception("无法创建录像文件");
            pfd = getContentResolver().openFileDescriptor(videoUri, "w");
            if (pfd == null) throw new Exception("无法写入录像文件");

            recorder = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int w = (dm.widthPixels / 16) * 16;
            int h = (dm.heightPixels / 16) * 16;
            recorder.setVideoSize(w, h);
            recorder.setVideoFrameRate(30);
            recorder.setVideoEncodingBitRate(8000000);
            recorder.setOutputFile(pfd.getFileDescriptor());
            recorder.prepare();

            virtualDisplay = projection.createVirtualDisplay("LingYaRecord", w, h, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, recorder.getSurface(), null, null);
            recorder.start();
            recording = true;
            updateNotification("正在录制，点通知可停止");
            Toast.makeText(this, "录屏已开始", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            cleanup();
            Toast.makeText(this, "录屏失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            stopSelf();
        }
    }

    private void stopRecording() {
        if (stopping) return;
        stopping = true;
        try { if (recorder != null) { if (recording) recorder.stop(); } } catch (Exception e) { }
        try { if (recorder != null) recorder.reset(); } catch (Exception e) { }
        try { if (recorder != null) recorder.release(); } catch (Exception e) { }
        recorder = null;
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception e) { }
        virtualDisplay = null;
        MediaProjection mp = projection;
        projection = null;
        try { if (mp != null) mp.stop(); } catch (Exception e) { }
        try { if (pfd != null) pfd.close(); } catch (Exception e) { }
        pfd = null;
        boolean wasRecording = recording;
        recording = false;
        stopping = false;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_ID);
        } catch (Exception e) { }
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception e) { }
        if (wasRecording) Toast.makeText(this, "录屏已保存到 相册 Movies/LingYa", Toast.LENGTH_LONG).show();
    }

    private void cleanup() {
        try { if (recorder != null) recorder.release(); } catch (Exception e) { }
        recorder = null;
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception e) { }
        virtualDisplay = null;
        MediaProjection mp = projection;
        projection = null;
        try { if (mp != null) mp.stop(); } catch (Exception e) { }
        try { if (pfd != null) pfd.close(); } catch (Exception e) { }
        pfd = null;
        recording = false;
        stopping = false;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_ID);
        } catch (Exception e) { }
    }

    @Override
    public void onDestroy() {
        if (recording) stopRecording(); else cleanup();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
