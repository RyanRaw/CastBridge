package dev.dsh.castbridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Display;

import java.util.HashSet;
import java.util.Set;

/**
 * Lightweight phone-side foreground service that waits for a Wi-Fi Display
 * presentation display. On each new cast connection it launches the transparent
 * projection request once. Root mode makes that launch and the consent click
 * unattended; without root the request is still attempted from the app.
 */
public final class CastMonitorService extends Service {
    public static final String ACTION_START_MONITOR = "dev.dsh.castbridge.action.START_MONITOR";
    public static final String ACTION_STOP_MONITOR = "dev.dsh.castbridge.action.STOP_MONITOR";
    private static final String TAG = "CastBridge";
    private static final String CHANNEL_ID = "castbridge_monitor";
    private static final int NOTIFICATION_ID = 0x4343;

    private DisplayManager displayManager;
    private SharedPreferences prefs;
    private Handler main;
    private final Set<Integer> attemptedDisplays = new HashSet<>();

    private final DisplayManager.DisplayListener displayListener =
            new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                    Display display = displayManager.getDisplay(displayId);
                    boolean presentation = display != null
                            && (display.getFlags() & Display.FLAG_PRESENTATION) != 0;
                    Log.i(TAG, "cast monitor display added id=" + displayId
                            + " presentation=" + presentation);
                    if (!presentation) return;
                    maybeAutoStart(displayId);
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                    attemptedDisplays.remove(displayId);
                    Log.i(TAG, "cast monitor display removed id=" + displayId);
                    main.postDelayed(CastMonitorService.this::stopRootCaptureIfCastGone, 400);
                }

                @Override
                public void onDisplayChanged(int displayId) {
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        main = new Handler(Looper.getMainLooper());
        displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        if (displayManager != null) {
            displayManager.registerDisplayListener(displayListener, main);
        }
        BridgeState.monitorRunning = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP_MONITOR.equals(intent.getAction())) {
            prefs.edit().putBoolean("auto_start_on_cast", false).apply();
            BridgeState.message = "已关闭投屏自动补音";
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!prefs.getBoolean("auto_start_on_cast", false)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground();
        return START_STICKY;
    }

    private void goForeground() {
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "投屏自动补音", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("等待 Miracast 连接后自动开始补音");
        channel.setShowBadge(false);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(channel);

        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 10, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, CastMonitorService.class)
                .setAction(ACTION_STOP_MONITOR);
        PendingIntent stopPi = PendingIntent.getService(this, 11, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action stopAction = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "关闭监听", stopPi).build();
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("投屏补音 · 等待投屏")
                .setContentText("Miracast 连接后自动开始 Root 采集")
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(stopAction)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void maybeAutoStart(int displayId) {
        if (!prefs.getBoolean("auto_start_on_cast", false)) return;
        if (BridgeState.senderRunning) {
            Log.i(TAG, "cast monitor: sender already running, no auto start");
            return;
        }
        if (!prefs.getBoolean("root_mode", false)) {
            Log.w(TAG, "cast monitor: auto-start requires Root mode");
            return;
        }
        if (!attemptedDisplays.add(displayId)) return;
        String host = prefs.getString("host", "192.168.4.123").trim();
        int port = prefs.getInt("port", Protocol.DEFAULT_PORT);
        if (host.isEmpty() || host.contains(" ") || port < 1 || port > 65535) {
            BridgeState.error = "电视 IP/端口无效，无法自动开始补音";
            BridgeState.message = BridgeState.error;
            return;
        }
        Log.i(TAG, "cast monitor auto-start root capture for display=" + displayId
                + " target=" + host + ":" + port);
        BridgeState.error = "";
        BridgeState.message = "检测到投屏连接，正在启动 Root 补音…";
        new Thread(() -> {
            boolean started = RootHelper.startRootSenderService(this, host, port);
            if (!started) {
                Log.w(TAG, "cast monitor root start failed; trying direct service start");
                try {
                    startForegroundService(new Intent(this, BridgeService.class)
                            .setAction(BridgeService.ACTION_START_ROOT_SENDER)
                            .putExtra(BridgeService.EXTRA_HOST, host)
                            .putExtra(BridgeService.EXTRA_PORT, port));
                } catch (Exception e) {
                    BridgeState.error = "无法自动启动 Root 补音: "
                            + e.getClass().getSimpleName();
                    BridgeState.message = BridgeState.error;
                    Log.w(TAG, "cast monitor direct service start failed", e);
                }
            }
        }, "CastBridge-RootStart").start();
    }

    private void stopRootCaptureIfCastGone() {
        if (!prefs.getBoolean("auto_start_on_cast", false)) return;
        if (!BridgeState.rootSenderRunning) return;
        if (displayManager == null) return;
        Display[] displays = displayManager.getDisplays(
                DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        if (displays == null || displays.length == 0) {
            Log.i(TAG, "cast disconnected; stopping root sender");
            try {
                startService(new Intent(this, BridgeService.class)
                        .setAction(BridgeService.ACTION_STOP));
            } catch (Exception e) {
                Log.w(TAG, "stop root sender after cast lost failed", e);
            }
        }
    }

    @Override
    public void onDestroy() {
        if (displayManager != null) {
            displayManager.unregisterDisplayListener(displayListener);
        }
        BridgeState.monitorRunning = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
