package dev.dsh.castbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.util.Log;

/**
 * Starts the TV receiver after a cold boot or after this package is replaced.
 * The phone always uses a user-granted MediaProjection session, so it must not
 * auto-start a receiver from these broadcasts.
 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        if (!isTelevision(context)) {
            if (!context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                    .getBoolean("auto_start_on_cast", false)) {
                return;
            }
            Intent monitor = new Intent(context, CastMonitorService.class)
                    .setAction(CastMonitorService.ACTION_START_MONITOR);
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(monitor);
                } else {
                    context.startService(monitor);
                }
                Log.i("CastBridge", "auto-start phone cast monitor for " + action);
            } catch (Exception e) {
                Log.w("CastBridge", "phone cast monitor auto-start failed for " + action, e);
            }
            return;
        }
        if (BridgeState.receiverRunning) return;
        Intent service = new Intent(context, BridgeService.class)
                .setAction(BridgeService.ACTION_START_RECEIVER)
                .putExtra(BridgeService.EXTRA_PORT, Protocol.DEFAULT_PORT);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(service);
            } else {
                context.startService(service);
            }
            Log.i("CastBridge", "auto-start receiver for " + action);
        } catch (Exception e) {
            Log.w("CastBridge", "auto-start failed for " + action, e);
        }
    }

    private static boolean isTelevision(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_TYPE_MASK;
        return mode == Configuration.UI_MODE_TYPE_TELEVISION
                || context.getPackageManager().hasSystemFeature(
                "android.hardware.type.television");
    }
}
