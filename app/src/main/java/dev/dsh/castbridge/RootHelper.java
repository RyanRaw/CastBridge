package dev.dsh.castbridge;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Root-side helpers for the phone.
 *
 * Root mode avoids MediaProjection completely: RootSenderEngine starts a
 * separate app_process running as uid 0, which records AudioSource
 * REMOTE_SUBMIX (source 8) and writes PCM to stdout. The app only forwards that
 * PCM as UDP. No capture consent dialog is created in this mode.
 */
public final class RootHelper {
    private static final String TAG = "CastBridge";

    private RootHelper() {}

    public static final class Result {
        public final int exitCode;
        public final String output;

        Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }
    }

    public static Result run(String command, long timeoutMs) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            final Process p = process;
            final StringBuilder output = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (output.length() < 16000) output.append(line).append('\n');
                    }
                } catch (Exception ignored) {
                }
            }, "CastBridge-RootReader");
            reader.setDaemon(true);
            reader.start();
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroy();
            }
            reader.join(500);
            int exit = finished ? process.exitValue() : -1;
            return new Result(exit, output.toString().trim());
        } catch (Exception e) {
            return new Result(-1, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static boolean isRootUsable() {
        Result r = run("id", 2500);
        boolean ok = r.exitCode == 0 && r.output.contains("uid=0");
        Log.i(TAG, "root check rc=" + r.exitCode + " ok=" + ok + " out=" + oneLine(r.output));
        return ok;
    }

    /** Root mode only needs the notification permission for its foreground status. */
    public static boolean grantNotificationPermission(String packageName) {
        String command = "pm grant " + packageName
                + " android.permission.POST_NOTIFICATIONS >/dev/null 2>&1; id";
        Result r = run(command, 3000);
        boolean ok = r.exitCode == 0 && r.output.contains("uid=0");
        Log.i(TAG, "root notification grant rc=" + r.exitCode + " ok=" + ok);
        return ok;
    }

    /**
     * Used by CastMonitorService after a Wi-Fi Display connects: starting a
     * foreground service from an app background is restricted, so root asks
     * ActivityManager to do it. The service then launches the root capture
     * process without any MediaProjection prompt.
     */
    public static boolean startRootSenderService(Context context, String host, int port) {
        String pkg = context.getPackageName();
        String command = "am start-foreground-service -n " + pkg + "/" + pkg
                + ".BridgeService -a " + BridgeService.ACTION_START_ROOT_SENDER
                + " --es " + BridgeService.EXTRA_HOST + " " + shellQuote(host)
                + " --ei " + BridgeService.EXTRA_PORT + " " + port;
        Result r = run(command, 5000);
        boolean ok = r.exitCode == 0 && !r.output.toLowerCase().contains("error");
        Log.i(TAG, "root start sender service rc=" + r.exitCode + " ok=" + ok
                + " out=" + oneLine(r.output));
        return ok;
    }

    static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String oneLine(String value) {
        if (value == null) return "";
        return value.replace('\n', ' ').replace('\r', ' ').trim();
    }
}
