package dev.dsh.castbridge;

/** Process-local state shared by the activity and the foreground service. */
public final class BridgeState {
    public static volatile boolean senderRunning;
    public static volatile boolean receiverRunning;
    public static volatile boolean receiverPlaying;
    public static volatile boolean monitorRunning;
    public static volatile boolean rootSenderRunning;
    public static volatile float level;
    public static volatile String message = "";
    public static volatile String error = "";
    public static volatile String senderTarget = "";
    public static volatile long sentPackets;
    public static volatile long sentBytes;
    public static volatile long receivedPackets;
    public static volatile long lostPackets;
    public static volatile int sampleRate;
    public static volatile int channels;

    private BridgeState() {}

    public static void resetSender() {
        senderRunning = false;
        sentPackets = 0;
        sentBytes = 0;
        level = 0f;
        sampleRate = 0;
        channels = 0;
    }

    public static void resetReceiver() {
        receiverRunning = false;
        receiverPlaying = false;
        receivedPackets = 0;
        lostPackets = 0;
        level = 0f;
        sampleRate = 0;
        channels = 0;
    }
}
