package dev.dsh.castbridge;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Receives the phone's PCM datagrams and plays them while the system Miracast
 * receiver continues to show the mirrored video.
 */
public final class ReceiverEngine {
    private final Context context;
    private final int port;
    private final Runnable onFatal;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ArrayBlockingQueue<PcmPacket> queue =
            new ArrayBlockingQueue<>(Protocol.QUEUE_PACKETS);

    private volatile DatagramSocket socket;
    private volatile AudioTrack track;
    private volatile AudioManager audioManager;
    private volatile AudioFocusRequest focusRequest;
    private volatile boolean hasAudioFocus;
    private volatile long lastFocusRequestAt;
    private Thread readerThread;
    private Thread playerThread;

    public ReceiverEngine(int port, Runnable onFatal) {
        this(null, port, onFatal);
    }

    public ReceiverEngine(Context context, int port, Runnable onFatal) {
        this.context = context == null ? null : context.getApplicationContext();
        this.port = port;
        this.onFatal = onFatal;
    }

    public boolean start() {
        if (!running.compareAndSet(false, true)) return true;
        setupAudioFocus();
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true);
            s.setReceiveBufferSize(64 * 1024);
            s.bind(new InetSocketAddress(port));
            socket = s;
        } catch (Exception e) {
            running.set(false);
            String error = "接收端口 " + port + " 启动失败: " + e.getMessage();
            BridgeState.error = error;
            BridgeState.message = error;
            return false;
        }

        BridgeState.receiverRunning = true;
        BridgeState.receiverPlaying = false;
        BridgeState.receivedPackets = 0;
        BridgeState.lostPackets = 0;
        BridgeState.level = 0f;
        BridgeState.message = "等待手机发送到 " + port + " 端口";
        Log.i("CastBridge", "receiver started on port " + port);

        readerThread = new Thread(this::readLoop, "CastBridge-Receiver");
        playerThread = new Thread(this::playLoop, "CastBridge-Player");
        readerThread.start();
        playerThread.start();
        return true;
    }

    private void setupAudioFocus() {
        if (context == null) return;
        try {
            audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            Handler handler = new Handler(Looper.getMainLooper());
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(this::onAudioFocusChange, handler)
                    .build();
        } catch (Exception e) {
            Log.w("CastBridge", "audio focus setup failed", e);
            audioManager = null;
            focusRequest = null;
        }
    }

    private void onAudioFocusChange(int focusChange) {
        if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            hasAudioFocus = true;
            Log.i("CastBridge", "audio focus gain");
            resumePlayback();
        } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            hasAudioFocus = false;
            Log.i("CastBridge", "audio focus loss " + focusChange);
        }
    }

    /**
     * The TCL Miracast receiver takes AUDIOFOCUS_GAIN while casting. A raw
     * AudioTrack without focus is left paused by this TV's audio service, so
     * re-request focus whenever media packets are arriving.
     */
    private void requestFocusIfNeeded() {
        AudioManager am = audioManager;
        AudioFocusRequest request = focusRequest;
        if (am == null || request == null || hasAudioFocus) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastFocusRequestAt < 2000L) return;
        lastFocusRequestAt = now;
        try {
            int result = am.requestAudioFocus(request);
            Log.i("CastBridge", "requestAudioFocus -> " + result);
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                hasAudioFocus = true;
                resumePlayback();
            }
        } catch (Exception e) {
            Log.w("CastBridge", "requestAudioFocus failed", e);
        }
    }

    private void resumePlayback() {
        AudioTrack t = track;
        if (t == null) return;
        try {
            if (t.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                t.play();
            }
        } catch (Exception e) {
            Log.w("CastBridge", "resume playback failed", e);
        }
    }

    public void stop() {
        running.set(false);
        cleanup();
    }

    private void cleanup() {
        AudioManager am = audioManager;
        AudioFocusRequest request = focusRequest;
        focusRequest = null;
        hasAudioFocus = false;
        if (am != null && request != null) {
            try {
                am.abandonAudioFocusRequest(request);
            } catch (Exception ignored) {
            }
        }
        DatagramSocket s = socket;
        socket = null;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
        AudioTrack t = track;
        if (t != null) {
            try {
                t.pause();
            } catch (Exception ignored) {
            }
            try {
                t.flush();
            } catch (Exception ignored) {
            }
        }
        queue.clear();
        if (readerThread != null) readerThread.interrupt();
        if (playerThread != null) playerThread.interrupt();
    }

    private void fatal(String message, Throwable error) {
        if (error != null) message = message + ": " + error.getClass().getSimpleName();
        BridgeState.error = message;
        BridgeState.message = message;
        boolean wasRunning = running.getAndSet(false);
        cleanup();
        BridgeState.receiverRunning = false;
        BridgeState.receiverPlaying = false;
        BridgeState.level = 0f;
        if (wasRunning && onFatal != null) onFatal.run();
    }

    private void readLoop() {
        byte[] buffer = new byte[Protocol.MAX_DATAGRAM];
        try {
            while (running.get()) {
                DatagramSocket s = socket;
                if (s == null) break;
                DatagramPacket dp = new DatagramPacket(buffer, buffer.length);
                s.receive(dp);
                PcmPacket pkt = parse(dp.getData(), dp.getOffset(), dp.getLength());
                if (pkt == null) continue;
                BridgeState.receivedPackets++;
                if (BridgeState.receivedPackets % 100 == 0) {
                    Log.i("CastBridge", "receiver packets=" + BridgeState.receivedPackets
                            + " lost=" + BridgeState.lostPackets);
                }
                if (!queue.offer(pkt)) {
                    queue.poll();
                    BridgeState.lostPackets++;
                    queue.offer(pkt);
                }
            }
        } catch (SocketException e) {
            if (running.get()) fatal("接收 socket 异常", e);
        } catch (Exception e) {
            if (running.get()) fatal("接收失败", e);
        }
    }

    private PcmPacket parse(byte[] data, int offset, int length) {
        if (length < Protocol.HEADER_BYTES) return null;
        ByteBuffer b = ByteBuffer.wrap(data, offset, length).order(ByteOrder.BIG_ENDIAN);
        int magic = b.getInt();
        int version = b.get() & 0xff;
        int channels = b.get() & 0xff;
        int session = b.getShort() & 0xffff;
        int seq = b.getInt();
        int rate = b.getInt();
        int frames = b.getShort() & 0xffff;
        int bits = b.getShort() & 0xffff;
        if (magic != Protocol.MAGIC || version != Protocol.VERSION) return null;
        if (channels < 1 || channels > 2 || bits != Protocol.BITS) return null;
        if (rate < 8000 || rate > 192000 || frames < 1) return null;
        int payload = frames * channels * (bits / 8);
        if (length < Protocol.HEADER_BYTES + payload) return null;
        byte[] pcm = Arrays.copyOfRange(data, offset + Protocol.HEADER_BYTES,
                offset + Protocol.HEADER_BYTES + payload);
        return new PcmPacket(session, seq, rate, channels, frames, pcm);
    }

    private void playLoop() {
        AudioTrack local = null;
        int currentRate = 0;
        int currentChannels = 0;
        int currentSession = -1;
        long expectedSeq = -1;
        boolean resumeNeeded = false;
        boolean announced = false;
        try {
            while (running.get()) {
                // Bound queued audio to ~40 ms. If the TV was busy and the
                // queue backed up, drop old packets rather than increasing
                // lip-sync delay.
                while (queue.size() > 4) {
                    if (queue.poll() == null) break;
                }
                PcmPacket pkt = queue.poll(500, TimeUnit.MILLISECONDS);
                if (pkt == null) {
                    if (BridgeState.receiverPlaying) {
                        BridgeState.receiverPlaying = false;
                        BridgeState.level = 0f;
                        BridgeState.message = "等待手机发送到 " + port + " 端口";
                    }
                    // The TV's audio service can leave an idle track permanently
                    // inactive even after play(); release it and use a fresh
                    // AudioTrack when packets resume.
                    if (local != null) {
                        try {
                            local.stop();
                        } catch (Exception ignored) {
                        }
                        try {
                            local.release();
                        } catch (Exception ignored) {
                        }
                        if (track == local) track = null;
                        local = null;
                    }
                    resumeNeeded = true;
                    continue;
                }

                requestFocusIfNeeded();

                boolean newSession = pkt.session != currentSession;
                if (newSession) {
                    currentSession = pkt.session;
                    expectedSeq = pkt.seq;
                    resumeNeeded = true;
                    Log.i("CastBridge", "receiver session " + currentSession
                            + " start seq=" + pkt.seq);
                }

                if (local == null || newSession || pkt.sampleRate != currentRate
                        || pkt.channels != currentChannels) {
                    if (local != null) {
                        try {
                            local.stop();
                        } catch (Exception ignored) {
                        }
                        try {
                            local.release();
                        } catch (Exception ignored) {
                        }
                        local = null;
                    }
                    local = createTrack(pkt.sampleRate, pkt.channels);
                    if (local == null) {
                        fatal("无法创建 AudioTrack", null);
                        return;
                    }
                    track = local;
                    currentRate = pkt.sampleRate;
                    currentChannels = pkt.channels;
                    expectedSeq = pkt.seq;
                    BridgeState.sampleRate = currentRate;
                    BridgeState.channels = currentChannels;
                    local.play();
                    if (local.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                        fatal("AudioTrack 无法播放", null);
                        return;
                    }
                    try {
                        int targetFrames = pkt.frames * 3; // 30 ms effective buffer
                        int actualFrames = local.setBufferSizeInFrames(targetFrames);
                        Log.i("CastBridge", "setBufferSizeInFrames target=" + targetFrames
                                + " actual=" + actualFrames + " capacity="
                                + local.getBufferCapacityInFrames());
                    } catch (Exception e) {
                        Log.w("CastBridge", "setBufferSizeInFrames failed", e);
                    }
                    Log.i("CastBridge", "receiver track started, underrunCount="
                            + local.getUnderrunCount());
                    resumeNeeded = false;
                }

                if (resumeNeeded) {
                    resumeNeeded = false;
                    try {
                        local.play();
                        Log.i("CastBridge", "receiver track resumed for session "
                                + currentSession);
                    } catch (Exception e) {
                        Log.w("CastBridge", "receiver track resume failed", e);
                    }
                }

                if (pkt.seq < expectedSeq) continue; // late or duplicate
                if (pkt.seq > expectedSeq) {
                    // A gap means the sender's capture missed/dropped audio.
                    // Do not insert silence: on a small buffer that delays the
                    // live stream further and amplifies packet loss.
                    BridgeState.lostPackets += pkt.seq - expectedSeq;
                }

                if (!writeAll(local, pkt.pcm)) break;
                expectedSeq = pkt.seq + 1;

                float peak = peakLevel(pkt.pcm);
                BridgeState.level = peak;
                BridgeState.receiverPlaying = true;
                if (!announced) {
                    announced = true;
                    BridgeState.message = "正在播放手机声音";
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            if (running.get()) fatal("播放失败", e);
        } finally {
            if (local != null) {
                try {
                    local.stop();
                } catch (Exception ignored) {
                }
                try {
                    local.release();
                } catch (Exception ignored) {
                }
            }
            if (track == local) track = null;
            BridgeState.receiverPlaying = false;
            BridgeState.level = 0f;
        }
    }

    private boolean writeAll(AudioTrack t, byte[] pcm) throws InterruptedException {
        int offset = 0;
        while (offset < pcm.length) {
            if (!running.get()) return false;
            int written = t.write(pcm, offset, pcm.length - offset,
                    AudioTrack.WRITE_BLOCKING);
            if (written < 0) throw new IllegalStateException("AudioTrack.write=" + written);
            if (written == 0) {
                requestFocusIfNeeded();
                try {
                    if (t.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) t.play();
                } catch (Exception e) {
                    Log.w("CastBridge", "resume after blocked write failed", e);
                }
                Thread.sleep(1);
                continue;
            }
            offset += written;
        }
        return true;
    }

    private AudioTrack createTrack(int rate, int channels) {
        int channelMask = channels == 2
                ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        int min = AudioTrack.getMinBufferSize(rate, channelMask,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return null;
        // Keep only ~20 ms of extra cushion beyond the HAL minimum. The old
        // 2*min buffer cost ~40 ms on this TV's single normal output thread.
        int buffer = Math.max(min, (rate / 100) * channels * 2 * 2);
        AudioTrack t = buildTrack(rate, channels, channelMask, buffer, true);
        boolean lowLatency = true;
        if (t == null) {
            lowLatency = false;
            t = buildTrack(rate, channels, channelMask, buffer, false);
        }
        if (t != null) {
            Log.i("CastBridge", "receiver track rate=" + rate + " ch=" + channels
                    + " min=" + min + " buffer=" + buffer
                    + " lowLatency=" + lowLatency
                    + " perfMode=" + t.getPerformanceMode());
        }
        return t;
    }

    private AudioTrack buildTrack(int rate, int channels, int channelMask,
                                  int buffer, boolean lowLatency) {
        try {
            AudioTrack.Builder builder = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(channelMask)
                            .build())
                    .setBufferSizeInBytes(buffer)
                    .setTransferMode(AudioTrack.MODE_STREAM);
            if (lowLatency) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
            }
            AudioTrack t = builder.build();
            if (t.getState() != AudioTrack.STATE_INITIALIZED) {
                t.release();
                return null;
            }
            t.setVolume(1.0f);
            return t;
        } catch (Exception e) {
            return null;
        }
    }

    private static float peakLevel(byte[] pcm) {
        int peak = 0;
        for (int i = 0; i + 1 < pcm.length; i += 2) {
            int v = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            int a = Math.abs(v);
            if (a > peak) peak = a;
        }
        return Math.min(1f, peak / 32768f);
    }

    private static final class PcmPacket {
        final int session;
        final int seq;
        final int sampleRate;
        final int channels;
        final int frames;
        final byte[] pcm;

        PcmPacket(int session, int seq, int sampleRate, int channels, int frames, byte[] pcm) {
            this.session = session;
            this.seq = seq;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.frames = frames;
            this.pcm = pcm;
        }
    }
}
