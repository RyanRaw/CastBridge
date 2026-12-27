package dev.dsh.castbridge;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

public final class BridgeService extends Service {
    public static final String ACTION_START_SENDER = "dev.dsh.castbridge.action.START_SENDER";
    public static final String ACTION_START_ROOT_SENDER = "dev.dsh.castbridge.action.START_ROOT_SENDER";
    public static final String ACTION_START_RECEIVER = "dev.dsh.castbridge.action.START_RECEIVER";
    public static final String ACTION_STOP = "dev.dsh.castbridge.action.STOP";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_PORT = "port";

    private static final String CHANNEL_ID = "castbridge";
    private static final int NOTIFICATION_ID = 0x4342;

    private SenderEngine sender;
    private RootSenderEngine rootSender;
    private ReceiverEngine receiver;
    private MediaProjection projection;
    private PowerManager.WakeLock wakeLock;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "投屏补音", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("手机内录发送 / 电视接收播放");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START_RECEIVER.equals(action)) {
            if (receiver != null) return START_NOT_STICKY;
            stopEngines();
            BridgeState.error = "";
            BridgeState.message = "";
            goForeground("电视端：正在接收声音", ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            int port = intent.getIntExtra(EXTRA_PORT, Protocol.DEFAULT_PORT);
            BridgeState.message = "正在启动接收...";
            receiver = new ReceiverEngine(this, port, this::stopSelf);
            if (!receiver.start()) {
                receiver = null;
                stopSelf();
                return START_NOT_STICKY;
            }
            acquireWakeLock();
            return START_NOT_STICKY;
        }
        if (ACTION_START_SENDER.equals(action)) {
            if (sender != null) return START_NOT_STICKY;
            stopEngines();
            BridgeState.error = "";
            BridgeState.message = "";
            goForeground("手机端：正在采集并发送声音",
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                BridgeState.message = "缺少录音权限，无法采集媒体声音";
                BridgeState.error = BridgeState.message;
                stopSelf();
                return START_NOT_STICKY;
            }
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            if (resultData == null) {
                BridgeState.message = "没有拿到屏幕投射授权";
                BridgeState.error = BridgeState.message;
                stopSelf();
                return START_NOT_STICKY;
            }
            String host = intent.getStringExtra(EXTRA_HOST);
            int port = intent.getIntExtra(EXTRA_PORT, Protocol.DEFAULT_PORT);
            if (host == null || host.trim().isEmpty()) {
                BridgeState.message = "电视 IP 为空";
                BridgeState.error = BridgeState.message;
                stopSelf();
                return START_NOT_STICKY;
            }
            try {
                MediaProjectionManager manager =
                        (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                projection = manager.getMediaProjection(resultCode, resultData);
            } catch (Exception e) {
                projection = null;
                BridgeState.message = "获取屏幕投射授权失败: " + e.getClass().getSimpleName();
                BridgeState.error = BridgeState.message;
                stopSelf();
                return START_NOT_STICKY;
            }
            if (projection == null) {
                BridgeState.message = "系统未返回屏幕投射会话";
                BridgeState.error = BridgeState.message;
                stopSelf();
                return START_NOT_STICKY;
            }
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    BridgeState.senderRunning = false;
                    BridgeState.message = "屏幕投射授权已结束";
                    BridgeState.error = BridgeState.message;
                    stopSelf();
                }
            }, main);

            BridgeState.message = "正在启动采集...";
            BridgeState.senderTarget = host.trim() + ":" + port;
            boolean allSounds = getSharedPreferences("settings", MODE_PRIVATE)
                    .getBoolean("audio_all_sounds", false);
            sender = new SenderEngine(projection, host.trim(), port, allSounds, this::stopSelf);
            if (!sender.start()) {
                sender = null;
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_START_ROOT_SENDER.equals(action)) {
            if (rootSender != null) return START_NOT_STICKY;
            stopEngines();
            BridgeState.error = "";
            BridgeState.message = "正在启动 Root 采集...";
            goForeground("手机端：Root 模式正在采集并发送声音",
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            String host = intent.getStringExtra(EXTRA_HOST);
            int port = intent.getIntExtra(EXTRA_PORT, Protocol.DEFAULT_PORT);
            if (host == null || host.trim().isEmpty()
                    || host.contains(" ") || port < 1 || port > 65535) {
                BridgeState.message = "电视 IP 或端口无效";
                BridgeState.error = BridgeState.message;
                stopSelf();
                return START_NOT_STICKY;
            }
            boolean allSounds = getSharedPreferences("settings", MODE_PRIVATE)
                    .getBoolean("audio_all_sounds", false);
            rootSender = new RootSenderEngine(this, host.trim(), port, allSounds, this::stopSelf);
            if (!rootSender.start()) {
                rootSender = null;
                BridgeState.message = "无法启动 Root 采集";
                BridgeState.error = BridgeState.message;
                stopSelf();
                return START_NOT_STICKY;
            }
            acquireWakeLock();
            return START_NOT_STICKY;
        }
        stopSelf();
        return START_NOT_STICKY;
    }

    private void goForeground(String text, int serviceType) {
        Notification notification = buildNotification(text);
        if (serviceType == ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                && Build.VERSION.SDK_INT < 34) {
            startForeground(NOTIFICATION_ID, notification);
        } else {
            startForeground(NOTIFICATION_ID, notification, serviceType);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, BridgeService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Action stopAction = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "停止", stopPi).build();

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("投屏补音")
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(stopAction)
                .build();
    }

    private void acquireWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) return;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CastBridge:receiver");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    private void releaseWakeLock() {
        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) wakeLock.release();
            } catch (Exception ignored) {
            }
            wakeLock = null;
        }
    }

    private void stopEngines() {
        SenderEngine s = sender;
        sender = null;
        if (s != null) s.stop();
        RootSenderEngine rs = rootSender;
        rootSender = null;
        if (rs != null) rs.stop();
        ReceiverEngine r = receiver;
        receiver = null;
        if (r != null) r.stop();
        MediaProjection p = projection;
        projection = null;
        if (p != null) {
            try {
                p.stop();
            } catch (Exception ignored) {
            }
        }
        releaseWakeLock();
        BridgeState.senderRunning = false;
        BridgeState.rootSenderRunning = false;
        BridgeState.receiverRunning = false;
        BridgeState.receiverPlaying = false;
        BridgeState.level = 0f;
    }

    @Override
    public void onDestroy() {
        stopEngines();
        if (BridgeState.error == null || BridgeState.error.isEmpty()) {
            BridgeState.message = "已停止";
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
