package com.aistudio.production.research;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

/**
 * Only globally routable unicast addresses may be contacted. IPv6 forms that embed an IPv4 address (mapped,
 * compatible, NAT64, 6to4, Teredo) are judged by the embedded address, so a private IPv4 cannot hide behind them.
 */
final class AddressPolicy {
    private AddressPolicy() {}

    static boolean isPublic(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] raw = address.getAddress();
        if (address instanceof Inet4Address) {
            return publicIpv4(raw, 0);
        }
        if (!(address instanceof Inet6Address) || raw.length != 16) {
            return false;
        }
        int first = raw[0] & 0xff;
        int second = raw[1] & 0xff;
        if (allZero(raw, 0, 10) && (raw[10] & 0xff) == 0xff && (raw[11] & 0xff) == 0xff) {
            return publicIpv4(raw, 12); // ::ffff:a.b.c.d
        }
        if (allZero(raw, 0, 12)) {
            return false; // ::, ::1 and the deprecated IPv4-compatible form
        }
        if (first == 0x00 && second == 0x64 && (raw[2] & 0xff) == 0xff && (raw[3] & 0xff) == 0x9b) {
            return false; // 64:ff9b::/96 and 64:ff9b:1::/48 NAT64: never needed for the approved hosts
        }
        if (first == 0x20 && second == 0x02) {
            return publicIpv4(raw, 2); // 6to4 2002:a.b.c.d::/16
        }
        if (first == 0x20 && second == 0x01 && raw[2] == 0 && raw[3] == 0) {
            return false; // Teredo 2001::/32
        }
        if (first == 0x20 && second == 0x01 && (raw[2] & 0xff) == 0x0d && (raw[3] & 0xff) == 0xb8) {
            return false; // documentation 2001:db8::/32
        }
        if ((first & 0xfe) == 0xfc || (first == 0xfe && (second & 0xc0) == 0x80)
                || (first == 0xfe && (second & 0xc0) == 0xc0) || first == 0xff) {
            return false; // unique local, link local, site local, multicast
        }
        return (first & 0xe0) == 0x20; // global unicast 2000::/3 only
    }

    private static boolean publicIpv4(byte[] raw, int offset) {
        int a = raw[offset] & 0xff;
        int b = raw[offset + 1] & 0xff;
        int c = raw[offset + 2] & 0xff;
        return !(a == 0 || a == 10 || a == 127 || a >= 224
                || (a == 100 && b >= 64 && b <= 127)
                || (a == 169 && b == 254)
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 0 && (c == 0 || c == 2))
                || (a == 192 && b == 88 && c == 99)
                || (a == 192 && b == 168)
                || (a == 198 && (b == 18 || b == 19))
                || (a == 198 && b == 51 && c == 100)
                || (a == 203 && b == 0 && c == 113));
    }

    private static boolean allZero(byte[] raw, int from, int to) {
        for (int i = from; i < to; i++) {
            if (raw[i] != 0) {
                return false;
            }
        }
        return true;
    }
}
