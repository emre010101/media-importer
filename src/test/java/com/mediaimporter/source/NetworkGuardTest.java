package com.mediaimporter.source;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetworkGuardTest {

    @Test
    void blocksPrivateAndReservedAddresses() throws Exception {
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("127.0.0.1")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("10.0.0.1")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("192.168.1.5")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("172.16.0.10")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("169.254.1.1")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("100.64.0.1")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("0.0.0.0")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("::1")));
        assertTrue(NetworkGuard.isBlocked(InetAddress.getByName("fc00::1")));
    }

    @Test
    void allowsPublicAddresses() throws Exception {
        assertFalse(NetworkGuard.isBlocked(InetAddress.getByName("8.8.8.8")));
        assertFalse(NetworkGuard.isBlocked(InetAddress.getByName("1.1.1.1")));
    }

    @Test
    void rejectsLocalhostUnlessExplicitlyAllowed() {
        assertThrows(SourceValidationException.class,
                () -> NetworkGuard.resolvePublic("localhost", false));
        assertDoesNotThrow(() -> NetworkGuard.resolvePublic("localhost", true));
    }
}
