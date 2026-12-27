package dev.dsh.castbridge;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Forwards PCM from the root REMOTE_SUBMIX capture process to the TV.
 * This path has no MediaProjection and therefore no system capture prompt.
 */
public final class RootSenderEngine {
    private static final String TAG = "CastBridge";
    private static final int HEADER_MAGIC = 0x43425231; // "CBR1"

    private final Context context;
    private final String host;
    private final int port;
    private final Runnable onEnd;
    private final boolean allSounds;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile Process process;
    private volatile DatagramSocket socket;
    private Thread thread;

    public RootSenderEngine(Context context, String host, int port,
                            boolean allSounds, Runnable onEnd) {
        this.context = context.getApplicationContext();
        this.host = host;
        this.port = port;
        this.allSounds = allSounds;
        this.onEnd = onEnd;
    }

    public boolean start() {
        if (!running.compareAndSet(false, true)) return false;
        thread = new Thread(this::captureLoop, "CastBridge-RootSender");
        thread.start();
        return true;
    }

    public void stop() {
        running.set(false);
        try {
            DatagramSocket s = socket;
            if (s != null) s.close();
        } catch (Exception ignored) {
        }
        try {
            Process p = process;
            if (p != null) p.destroy();
        } catch (Exception ignored) {
        }
        Thread t = thread;
        if (t != null) t.interrupt();
    }

    private void captureLoop() {
        Process proc = null;
        DatagramSocket sock = null;
        try {
            InetAddress target = InetAddress.getByName(host);
            sock = new DatagramSocket();
            sock.setSendBufferSize(128 * 1024);
            socket = sock;

            String apk = context.getPackageCodePath();
            String command = "CLASSPATH=" + RootHelper.shellQuote(apk)
                    + " exec /system/bin/app_process /system/bin "
                    + "dev.dsh.castbridge.RootCaptureMain"
                    + (allSounds ? " all" : " media");
            Log.i(TAG, "root capture command: " + command);
            proc = new ProcessBuilder("su", "-c", command).start();
            process = proc;
            final Process p = proc;
            Thread stderr = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getErrorStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        Log.i(TAG, "root capture stderr: " + line);
                    }
                } catch (Exception ignored) {
                }
            }, "CastBridge-RootStderr");
            stderr.setDaemon(true);
            stderr.start();

            DataInputStream in = new DataInputStream(
                    new BufferedInputStream(proc.getInputStream(), 8192));
            int window = 0;
            int scanned = 0;
            while (window != HEADER_MAGIC) {
                int b = in.read();
                if (b < 0) throw new EOFException("root capture exited before header");
                window = (window << 8) | (b & 0xff);
                if (++scanned > 4096) throw new IllegalStateException("root capture header not found");
            }
            int rate = in.readInt();
            int channels = in.readInt();
            int frames = in.readInt();
            if (rate < 8000 || rate > 192000 || channels < 1 || channels > 2
                    || frames < 1 || frames > rate / 10) {
                throw new IllegalStateException("root capture header invalid: "
                        + rate + "/" + channels + "/" + frames);
            }

            int bytesPerPacket = frames * channels * 2;
            byte[] pcm = new byte[bytesPerPacket];
            ByteBuffer packet = ByteBuffer.allocate(Protocol.HEADER_BYTES + bytesPerPacket);
            final int sessionId = new java.util.Random().nextInt(0x10000);
            int seq = 0;
            float smoothed = 0f;
            BridgeState.sampleRate = rate;
            BridgeState.channels = channels;
            BridgeState.senderRunning = true;
            BridgeState.rootSenderRunning = true;
            BridgeState.sentPackets = 0;
            BridgeState.sentBytes = 0;
            BridgeState.level = 0f;
            BridgeState.message = "Root 模式正在发送到 " + host + ":" + port
                    + (allSounds ? "（全部声音）" : "（视频/媒体声音）");
            Log.i(TAG, "root sender started " + host + ":" + port + " rate=" + rate
                    + " ch=" + channels + " frames=" + frames + " session=" + sessionId
                    + " sounds=" + (allSounds ? "all" : "media"));

            while (running.get()) {
                try {
                    in.readFully(pcm);
                } catch (EOFException e) {
                    throw new IllegalStateException("Root 采集进程已退出");
                }
                packet.clear();
                packet.order(ByteOrder.BIG_ENDIAN);
                packet.putInt(Protocol.MAGIC);
                packet.put((byte) Protocol.VERSION);
                packet.put((byte) channels);
                packet.putShort((short) sessionId);
                packet.putInt(seq);
                packet.putInt(rate);
                packet.putShort((short) frames);
                packet.putShort((short) Protocol.BITS);
                packet.put(pcm);

                sock.send(new DatagramPacket(packet.array(), packet.position(), target, port));
                seq++;
                BridgeState.sentPackets = seq;
                BridgeState.sentBytes += packet.position();

                long sumSq = 0;
                for (int i = 0; i + 1 < pcm.length; i += 2) {
                    short s = (short) ((pcm[i] & 0xff) | ((pcm[i + 1] & 0xff) << 8));
                    sumSq += (long) s * (long) s;
                }
                float rms = (float) (Math.sqrt(sumSq / (double) (frames * channels)) / 32768.0);
                float instant = Math.min(1f, rms * 3.5f);
                smoothed = smoothed * 0.75f + instant * 0.25f;
                BridgeState.level = smoothed;
                if (seq % 100 == 0) {
                    Log.i(TAG, "root sent=" + seq + " level="
                            + String.format(java.util.Locale.US, "%.4f", smoothed));
                }
            }
        } catch (Exception e) {
            if (running.get()) {
                String message = e.getMessage();
                String error = "Root 采集失败: "
                        + (message == null ? e.getClass().getSimpleName() : message);
                Log.w(TAG, error, e);
                BridgeState.error = error;
                BridgeState.message = error;
            }
        } finally {
            running.set(false);
            BridgeState.rootSenderRunning = false;
            BridgeState.senderRunning = false;
            BridgeState.level = 0f;
            if (proc != null) {
                try {
                    proc.destroy();
                } catch (Exception ignored) {
                }
            }
            if (sock != null) {
                try {
                    sock.close();
                } catch (Exception ignored) {
                }
            }
            process = null;
            socket = null;
            if (onEnd != null) onEnd.run();
        }
    }
}
