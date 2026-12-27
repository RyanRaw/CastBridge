package dev.dsh.castbridge;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class NetUtils {
    private NetUtils() {}

    public static List<String> localIpv4() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        out.add(ni.getName() + ": " + addr.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {
            // fall through with whatever was collected
        }
        return out;
    }

    public static String localIpv4Summary() {
        List<String> ips = localIpv4();
        if (ips.isEmpty()) return "未获取到局域网地址";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ips.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(ips.get(i));
        }
        return sb.toString();
    }
}
