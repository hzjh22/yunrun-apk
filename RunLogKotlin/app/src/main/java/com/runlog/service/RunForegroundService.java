package com.runlog.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.runlog.MainActivity;

/**
 * 跑步会话期间的前台服务 + 部分唤醒锁。
 *
 * <p>为什么需要：跑步流程在主线程之外的普通 Thread 上按轨迹真实时间 sleep 推进，
 * 一次 3km 的任务要持续二十多分钟。没有前台服务和唤醒锁时，息屏会进入 Doze，
 * {@code SystemClock.elapsedRealtime()} 计时失真、sleep 被延后，实测出现过单批
 * 间隔从 20 秒拉长到 278 秒的情况；服务端据此判定「跑步未满足要求」
 * （isStandard=N）。加上前台服务可让系统把进程视为「正在为用户执行长任务」，
 * 配合 PARTIAL_WAKE_LOCK 保证 CPU 不休眠，时间轴才与轨迹一致。
 *
 * <p>只在真实提交期间启动；dry-run 与空闲时不占用。
 */
public class RunForegroundService extends Service {
    public static final String CHANNEL_ID = "runlog_active_run";
    public static final int NOTIFICATION_ID = 1001;
    private static final String EXTRA_TITLE = "extra_title";

    private PowerManager.WakeLock wakeLock;

    /** 启动或更新前台服务；title 用于通知栏展示当前阶段。 */
    public static void start(Context context, String title) {
        Intent intent = new Intent(context, RunForegroundService.class);
        intent.putExtra(EXTRA_TITLE, title == null ? "跑步会话进行中" : title);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /** 结束会话后调用，释放唤醒锁并撤下通知。 */
    public static void stop(Context context) {
        context.stopService(new Intent(context, RunForegroundService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        acquireWakeLock();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String title = intent == null ? "跑步会话进行中" : intent.getStringExtra(EXTRA_TITLE);
        startForeground(NOTIFICATION_ID, buildNotification(title == null ? "跑步会话进行中" : title));
        // 若被系统回收后重启，保持粘性，继续保活直到显式 stop
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseWakeLock();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "跑步会话", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("跑步数据提交期间的常驻通知，防止系统休眠中断计时");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification(String title) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setContentTitle(title)
                .setContentText("保持屏幕外的计时连续，请勿强制停止")
                .setSmallIcon(android.R.drawable.ic_menu_directions)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    @SuppressWarnings("deprecation")
    private void acquireWakeLock() {
        if (wakeLock != null) return;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RunLog::activeRun");
        wakeLock.setReferenceCounted(false);
        // 上限 3 小时，防止异常退出后长期持有
        wakeLock.acquire(3 * 60 * 60 * 1000L);
    }

    private void releaseWakeLock() {
        if (wakeLock == null) return;
        try {
            if (wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {
            // 释放失败不影响流程
        }
        wakeLock = null;
    }
}
