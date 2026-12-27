package dev.dsh.castbridge;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Captures the phone's media output with AudioPlaybackCapture and sends
 * 10 ms PCM chunks over UDP. Video continues to use the system Miracast path.
 */
public final class SenderEngine {
    private final MediaProjection projection;
    private final String host;
    private final int port;
    private final Runnable onEnd;
    private final boolean allSounds;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile AudioRecord record;
    private volatile DatagramSocket socket;
    private Thread thread;

    public SenderEngine(MediaProjection projection, String host, int port,
                        boolean allSounds, Runnable onEnd) {
        this.projection = projection;
        this.host = host;
        this.port = port;
        this.allSounds = allSounds;
        this.onEnd = onEnd;
    }

    public boolean start() {
        if (!running.compareAndSet(false, true)) return false;
        thread = new Thread(this::captureLoop, "CastBridge-Sender");
        thread.start();
        return true;
    }

    public void stop() {
        running.set(false);
        try {
            AudioRecord r = record;
            if (r != null) r.stop();
        } catch (Exception ignored) {
        }
        try {
            DatagramSocket s = socket;
            if (s != null) s.close();
        } catch (Exception ignored) {
        }
        Thread t = thread;
        if (t != null) t.interrupt();
    }

    @SuppressLint("MissingPermission")
    private void captureLoop() {
        AudioRecord rec = null;
        DatagramSocket sock = null;
        try {
            InetAddress target = InetAddress.getByName(host);
            sock = new DatagramSocket();
            sock.setSendBufferSize(128 * 1024);
            socket = sock;

            int rate = Protocol.SAMPLE_RATE;
            rec = createRecord(rate);
            if (rec == null) {
                rate = 44100;
                rec = createRecord(rate);
            }
            if (rec == null) {
                throw new IllegalStateException("无法创建音频采集，请确认已允许录音且系统支持内录");
            }
            record = rec;

            final int channels = Protocol.CHANNELS;
            final int framesPerRead = rate / 100;
            final int shortsPerRead = framesPerRead * channels;
            final short[] pcm = new short[shortsPerRead];
            final ByteBuffer packet =
                    ByteBuffer.allocate(Protocol.HEADER_BYTES + shortsPerRead * 2);

            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("音频采集未能启动，可能被系统或音源 App 禁止内录");
            }

            BridgeState.sampleRate = rate;
            BridgeState.channels = channels;
            BridgeState.senderRunning = true;
            BridgeState.sentPackets = 0;
            BridgeState.sentBytes = 0;
            BridgeState.level = 0f;
            BridgeState.message = "正在发送到 " + host + ":" + port;
            Log.i("CastBridge", "sender started " + host + ":" + port + " rate=" + rate
                    + " sounds=" + (allSounds ? "all" : "media"));

            final int sessionId = new java.util.Random().nextInt(0x10000);
            Log.i("CastBridge", "sender session=" + sessionId);
            int seq = 0;
            float smoothed = 0f;
            while (running.get()) {
                int got = rec.read(pcm, 0, pcm.length, AudioRecord.READ_BLOCKING);
                if (got < 0) {
                    if (!running.get()) break;
                    if (got == AudioRecord.ERROR_DEAD_OBJECT) {
                        throw new IllegalStateException("音频采集被系统终止");
                    }
                    continue;
                }
                if (got == 0) continue;

                int frames = got / channels;
                if (frames <= 0) continue;
                int count = frames * channels;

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
                packet.order(ByteOrder.LITTLE_ENDIAN);

                long sumSq = 0;
                for (int i = 0; i < count; i++) {
                    short s = pcm[i];
                    packet.putShort(s);
                    sumSq += (long) s * (long) s;
                }

                sock.send(new DatagramPacket(packet.array(), packet.position(), target, port));
                seq++;
                BridgeState.sentPackets = seq;
                BridgeState.sentBytes += packet.position();

                float rms = (float) (Math.sqrt(sumSq / (double) count) / 32768.0);
                float instant = Math.min(1f, rms * 3.5f);
                smoothed = smoothed * 0.75f + instant * 0.25f;
                BridgeState.level = smoothed;
                if (seq % 100 == 0) {
                    Log.i("CastBridge", "sender sent=" + seq + " level="
                            + String.format(java.util.Locale.US, "%.4f", smoothed));
                }
            }
        } catch (Exception e) {
            if (running.get()) {
                String msg = e.getMessage();
                String error = "发送失败: " + (msg == null ? e.getClass().getSimpleName() : msg);
                Log.w("CastBridge", error, e);
                BridgeState.error = error;
                BridgeState.message = error;
            }
        } finally {
            running.set(false);
            BridgeState.senderRunning = false;
            BridgeState.level = 0f;
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                try {
                    rec.release();
                } catch (Exception ignored) {
                }
            }
            if (sock != null) {
                try {
                    sock.close();
                } catch (Exception ignored) {
                }
            }
            record = null;
            socket = null;
            if (onEnd != null) onEnd.run();
        }
    }

    private AudioRecord createRecord(int rate) {
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        AudioPlaybackCaptureConfiguration.Builder builder =
                new AudioPlaybackCaptureConfiguration.Builder(projection);
        for (int usage : CaptureUsages.forScope(allSounds)) {
            try {
                builder.addMatchingUsage(usage);
            } catch (IllegalArgumentException e) {
                Log.w("CastBridge", "usage " + usage + " not supported for capture", e);
            }
        }
        AudioPlaybackCaptureConfiguration config = builder.build();
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return null;
        // Use the HAL minimum plus two 10 ms chunks instead of 2*min.
        int buffer = Math.max(min, (rate / 100) * Protocol.CHANNELS * 2 * 2);
        Log.i("CastBridge", "sender AudioRecord rate=" + rate
                + " min=" + min + " buffer=" + buffer);
        try {
            AudioRecord r = new AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(buffer)
                    .setAudioPlaybackCaptureConfig(config)
                    .build();
            if (r.getState() != AudioRecord.STATE_INITIALIZED) {
                r.release();
                return null;
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }
}
