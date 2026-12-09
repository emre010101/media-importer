package com.mediaimporter.source;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * Rejects URLs that resolve to loopback, link-local, site-local, multicast,
 * CGNAT or other non-public addresses. This is a deliberate SSRF barrier.
 *
 * <p>Note: the HTTP client resolves the name again when connecting. The guard
 * therefore reduces, but cannot fully eliminate, DNS-rebinding races. Keep the
 * fetch timeout and size limits strict and do not enable private addresses
 * unless you trust every submitted source.</p>
 */
public final class NetworkGuard {

    private NetworkGuard() {
    }

    public static List<InetAddress> resolvePublic(String host, boolean allowPrivate) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new SourceValidationException("Could not resolve torrent host: " + host);
        }
        if (addresses.length == 0) {
            throw new SourceValidationException("Could not resolve torrent host: " + host);
        }
        if (!allowPrivate) {
            for (InetAddress address : addresses) {
                if (isBlocked(address)) {
                    throw new SourceValidationException(
                            "Torrent host resolves to a private or reserved address");
                }
            }
        }
        return new ArrayList<>(List.of(addresses));
    }

    static boolean isBlocked(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 192.0.0.0/24, 198.18.0.0/15, 240.0.0.0/4
            if (first == 0) {
                return true;
            }
            if (first == 100 && second >= 64 && second <= 127) {
                return true;
            }
            if (first == 192 && second == 0 && (bytes[2] & 0xff) == 0) {
                return true;
            }
            if (first == 198 && (second == 18 || second == 19)) {
                return true;
            }
            return (first & 0xf0) == 0xf0;
        }
        if (address instanceof Inet6Address) {
            int first = bytes[0] & 0xff;
            // fc00::/7 unique local addresses
            return (first & 0xfe) == 0xfc;
        }
        return true;
    }
}
