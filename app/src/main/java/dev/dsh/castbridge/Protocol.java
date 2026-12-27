package dev.dsh.castbridge;

/**
 * UDP audio protocol shared by the phone sender and the TV receiver.
 * Header fields are big-endian; PCM samples are signed 16-bit little-endian,
 * interleaved, exactly as produced by AudioRecord / consumed by AudioTrack.
 */
public final class Protocol {
    public static final int MAGIC = 0x43414231; // "CAB1"
    public static final int VERSION = 2;
    public static final int DEFAULT_PORT = 45678;
    public static final int HEADER_BYTES = 20;
    public static final int SAMPLE_RATE = 48000;
    public static final int CHANNELS = 2;
    public static final int BITS = 16;
    public static final int FRAMES_PER_PACKET = SAMPLE_RATE / 100; // 10 ms
    public static final int MAX_DATAGRAM = 64 * 1024;
    public static final int QUEUE_PACKETS = 24;

    private Protocol() {}
}
