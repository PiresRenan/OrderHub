package io.github.piresrenan.orderhub.development;

import java.security.SecureRandom;
import java.util.UUID;

/** Random identifiers of a chosen version, as a client picks them for the resources it creates. */
final class ClientIds {
    private static final SecureRandom RANDOM = new SecureRandom();

    private ClientIds() { }

    /** A random UUID with the given version and the RFC 9562 variant. */
    static UUID uuid(int version) {
        var bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        bytes[6] = (byte) ((bytes[6] & 0x0f) | (version << 4));
        bytes[8] = (byte) ((bytes[8] & 0x3f) | 0x80);
        var high = 0L;
        var low = 0L;
        for (var index = 0; index < 8; index++) {
            high = (high << 8) | (bytes[index] & 0xff);
            low = (low << 8) | (bytes[index + 8] & 0xff);
        }
        return new UUID(high, low);
    }
}
