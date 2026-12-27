package dev.dsh.castbridge;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/** Plays a short locally generated tone through the same media path as the receiver. */
public final class ToneTest {
    private ToneTest() {}

    public static void play(Context context) {
        Context appContext = context.getApplicationContext();
        new Thread(() -> playInternal(appContext), "CastBridge-ToneTest").start();
    }

    private static void playInternal(Context context) {
        AudioTrack track = null;
        try {
            final int rate = 48000;
            final int channels = 2;
            final int frames = rate; // one second
            final int min = AudioTrack.getMinBufferSize(rate,
                    AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) throw new IllegalStateException("AudioTrack 不可用");
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(Math.max(min * 2, rate * channels * 2 / 5))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                throw new IllegalStateException("AudioTrack 初始化失败");
            }
            track.setVolume(1.0f);
            track.play();

            final double twoPi = Math.PI * 2.0;
            final short[] chunk = new short[960 * channels];
            int writtenFrames = 0;
            while (writtenFrames < frames) {
                int chunkFrames = Math.min(960, frames - writtenFrames);
                for (int i = 0; i < chunkFrames; i++) {
                    double t = (writtenFrames + i) / (double) rate;
                    // gentle 440 → 660 Hz sweep
                    double freq = 440.0 + 110.0 * ((double) (writtenFrames + i) / frames);
                    short s = (short) Math.round(Math.sin(twoPi * freq * t) * 0.26 * 32767);
                    chunk[i * 2] = s;
                    chunk[i * 2 + 1] = s;
                }
                int result = track.write(chunk, 0, chunkFrames * channels,
                        AudioTrack.WRITE_BLOCKING);
                if (result < 0) throw new IllegalStateException("AudioTrack.write=" + result);
                writtenFrames += chunkFrames;
            }
            Thread.sleep(250);
        } catch (Exception e) {
            String msg = "测试音失败: " + e.getClass().getSimpleName();
            new Handler(Looper.getMainLooper()).post(
                    () -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show());
        } finally {
            if (track != null) {
                try {
                    track.stop();
                } catch (Exception ignored) {
                }
                try {
                    track.release();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
