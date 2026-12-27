package dev.dsh.castbridge;

/**
 * Non-UI entry point used by adb/app_process to exercise the receiver engine
 * on a TV whose package installer refuses sideloaded APKs.
 */
public final class ReceiverMain {
    private ReceiverMain() {}

    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : Protocol.DEFAULT_PORT;
        ReceiverEngine engine = new ReceiverEngine(port, () -> {
            System.err.println("CastBridge receiver fatal: " + BridgeState.error);
            System.exit(2);
        });
        if (!engine.start()) {
            System.err.println("CastBridge receiver start failed: " + BridgeState.error);
            System.exit(1);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(engine::stop, "CastBridge-Shutdown"));
        System.out.println("CastBridge receiver running on port " + port);
        System.out.flush();
        try {
            Thread.sleep(Long.MAX_VALUE);
        } catch (InterruptedException ignored) {
        }
    }
}
