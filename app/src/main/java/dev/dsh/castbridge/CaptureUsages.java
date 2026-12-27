package dev.dsh.castbridge;

import android.media.AudioAttributes;

/**
 * Audio usage sets for AudioPlaybackCapture.
 *
 * MEDIA is the same set the app has always used: video/music, games and
 * unclassified app audio. ALL adds the other app-capturable categories;
 * voice calls, emergency and other privacy-restricted usages are deliberately
 * not included (and are rejected by the platform).
 */
public final class CaptureUsages {
    public static final int[] MEDIA = {
            AudioAttributes.USAGE_UNKNOWN,
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
    };

    public static final int[] ALL = {
            AudioAttributes.USAGE_UNKNOWN,
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_ALARM,
            AudioAttributes.USAGE_NOTIFICATION,
            AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
            AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_REQUEST,
            AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT,
            AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_DELAYED,
            AudioAttributes.USAGE_NOTIFICATION_EVENT,
            AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY,
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
            AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_ASSISTANT,
    };

    public static int[] forScope(boolean allSounds) {
        return allSounds ? ALL : MEDIA;
    }

    private CaptureUsages() {}
}
