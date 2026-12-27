package link.e4all;

import java.util.Locale;

/** 房主可选的联机方式。默认 RELAY，兼容不装 mod 的原版客户端与对称 NAT。 */
public enum HostMode {
    RELAY,
    P2P,
    AUTO;

    public static HostMode parse(String raw) {
        if (raw == null) return RELAY;
        switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "P2P":
            case "DIRECT":
                return P2P;
            case "AUTO":
                return AUTO;
            case "RELAY":
            default:
                return RELAY;
        }
    }

    public static HostMode current() {
        try {
            return parse(Config.INSTANCE.hostMode.value());
        } catch (Throwable ignored) {
            return RELAY;
        }
    }

    public boolean usesRelay() {
        return this != P2P;
    }

    public boolean usesP2p() {
        return this != RELAY;
    }
}
