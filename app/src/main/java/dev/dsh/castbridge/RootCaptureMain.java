package dev.dsh.castbridge;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.IBinder;
import android.os.Looper;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Root-only capture process. Started through su + app_process; writes a small
 * binary handshake followed by raw 10 ms PCM16 chunks to stdout.
 *
 * media scope: source 8 (hidden AUDIO_SOURCE_REMOTE_SUBMIX) captures the
 * system remote-submix media output without creating a MediaProjection.
 *
 * all scope: get a MediaProjection token programmatically via the hidden
 * IMediaProjectionManager (no consent Activity), drop to system UID 1000, then
 * use AudioPlaybackCapture with all app-capturable usages (including
 * notification/alarm/etc.). This is still a root-only, promptless path.
 */
public final class RootCaptureMain {
    private static final int SOURCE_REMOTE_SUBMIX = 8;
    private static final int HEADER_MAGIC = 0x43425231; // "CBR1"
    private static final int CHANNELS = 2;

    private static MediaProjection sMediaProjection;
    private static Object sRawProjection;
    private static Object sSystemContext;
    private static AudioPlaybackCaptureConfiguration sAllCaptureConfig;

    private RootCaptureMain() {}

    public static void main(String[] args) {
        final boolean allSounds = args.length > 0 && "all".equals(args[0]);
        AudioRecord record = null;
        try {
            if (allSounds) {
                Looper.prepare();
            }
            int rate = Protocol.SAMPLE_RATE;
            if (allSounds) {
                AudioPlaybackCaptureConfiguration config = ensureAllCaptureConfig();
                record = createPlaybackCapture(rate, config);
                if (record == null) {
                    rate = 44100;
                    record = createPlaybackCapture(rate, config);
                }
            } else {
                record = createRemoteSubmix(rate);
                if (record == null) {
                    rate = 44100;
                    record = createRemoteSubmix(rate);
                }
            }
            if (record == null) {
                throw new IllegalStateException(allSounds
                        ? "全部声音模式 AudioPlaybackCapture 初始化失败"
                        : "REMOTE_SUBMIX AudioRecord 初始化失败");
            }
            final int framesPerChunk = rate / 100;
            final int shortsPerChunk = framesPerChunk * CHANNELS;
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("AudioRecord 启动失败");
            }
            System.err.println("RootCaptureMain scope=" + (allSounds ? "all" : "media")
                    + " rate=" + rate + " uid=" + android.os.Process.myUid());

            FileOutputStream out = new FileOutputStream(FileDescriptor.out);
            ByteBuffer header = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN);
            header.putInt(HEADER_MAGIC);
            header.putInt(rate);
            header.putInt(CHANNELS);
            header.putInt(framesPerChunk);
            out.write(header.array());
            out.flush();

            short[] pcm = new short[shortsPerChunk];
            byte[] bytes = new byte[shortsPerChunk * 2];
            while (true) {
                int filled = 0;
                while (filled < shortsPerChunk) {
                    int got = record.read(pcm, filled, shortsPerChunk - filled,
                            AudioRecord.READ_BLOCKING);
                    if (got > 0) {
                        filled += got;
                    } else if (got == AudioRecord.ERROR_DEAD_OBJECT
                            || got == AudioRecord.ERROR_INVALID_OPERATION) {
                        throw new IllegalStateException("AudioRecord.read=" + got);
                    }
                }
                for (int i = 0; i < shortsPerChunk; i++) {
                    short s = pcm[i];
                    bytes[i * 2] = (byte) (s & 0xff);
                    bytes[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
                }
                out.write(bytes);
                out.flush();
            }
        } catch (Throwable t) {
            System.err.println("RootCaptureMain failed: " + t);
            t.printStackTrace(System.err);
            System.exit(1);
        } finally {
            if (record != null) {
                try {
                    record.stop();
                } catch (Exception ignored) {
                }
                try {
                    record.release();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * Root-only setup for the "all sounds" scope. The projection token is
     * created for the system identity, the caller UID then matches that token,
     * and AudioPlaybackCapture is allowed without any consent Activity.
     */
    private static AudioPlaybackCaptureConfiguration ensureAllCaptureConfig() throws Exception {
        if (sAllCaptureConfig != null) return sAllCaptureConfig;

        Class<?> sm = Class.forName("android.os.ServiceManager");
        IBinder binder = (IBinder) sm.getMethod("getService", String.class)
                .invoke(null, "media_projection");
        if (binder == null) throw new IllegalStateException("media_projection service 不可用");
        Class<?> stub = Class.forName("android.media.projection.IMediaProjectionManager$Stub");
        Object manager = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        Method create = manager.getClass().getMethod("createProjection",
                int.class, String.class, int.class, boolean.class, int.class);
        Object rawProjection = create.invoke(manager, 1000, "android", 0, false, 0);
        if (rawProjection == null) throw new IllegalStateException("createProjection 返回空");

        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Object thread = activityThread.getMethod("systemMain").invoke(null);
        Context context = (Context) activityThread.getMethod("getSystemContext").invoke(thread);
        if (context == null) throw new IllegalStateException("system context 不可用");

        Method setUid = android.os.Process.class.getDeclaredMethod("setUid", int.class);
        setUid.setAccessible(true);
        setUid.invoke(null, 1000);
        Method setGid = android.os.Process.class.getDeclaredMethod("setGid", int.class);
        setGid.setAccessible(true);
        setGid.invoke(null, 1000);
        if (android.os.Process.myUid() != 1000) {
            throw new IllegalStateException("降权失败 uid=" + android.os.Process.myUid());
        }

        Class<?> ipClass = Class.forName("android.media.projection.IMediaProjection");
        Class<?> mpClass = Class.forName("android.media.projection.MediaProjection");
        Constructor<?> ctor = mpClass.getDeclaredConstructor(Context.class, ipClass);
        ctor.setAccessible(true);
        MediaProjection projection = (MediaProjection) ctor.newInstance(context, rawProjection);
        AudioPlaybackCaptureConfiguration.Builder builder =
                new AudioPlaybackCaptureConfiguration.Builder(projection);
        for (int usage : CaptureUsages.ALL) {
            try {
                builder.addMatchingUsage(usage);
            } catch (IllegalArgumentException e) {
                System.err.println("RootCaptureMain: usage " + usage + " rejected");
            }
        }
        sRawProjection = rawProjection;
        sSystemContext = context;
        sMediaProjection = projection;
        sAllCaptureConfig = builder.build();
        return sAllCaptureConfig;
    }

    private static AudioRecord createPlaybackCapture(
            int rate, AudioPlaybackCaptureConfiguration config) {
        try {
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) return null;
            int buffer = Math.max(min, (rate / 100) * CHANNELS * 2 * 2);
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build();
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
            System.err.println("RootCaptureMain playback capture create failed: " + e);
            return null;
        }
    }

    private static AudioRecord createRemoteSubmix(int rate) {
        try {
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) return null;
            int buffer = Math.max(min, (rate / 100) * CHANNELS * 2 * 2);
            AudioRecord r = new AudioRecord(SOURCE_REMOTE_SUBMIX, rate,
                    AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, buffer);
            if (r.getState() != AudioRecord.STATE_INITIALIZED) {
                r.release();
                return null;
            }
            return r;
        } catch (Exception e) {
            System.err.println("RootCaptureMain create failed: " + e);
            return null;
        }
    }
}
