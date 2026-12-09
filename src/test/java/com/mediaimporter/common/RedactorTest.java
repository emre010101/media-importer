package com.mediaimporter.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedactorTest {

    @Test
    void redactsMagnetLinksToTheirHash() {
        assertEquals("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                Redactor.source("magnet:?xt=urn:btih:0123456789ABCDEF0123456789ABCDEF01234567&dn=secret"));
    }

    @Test
    void redactsUrlsAndCredentials() {
        assertEquals("https://indexer.example/<redacted>",
                Redactor.source("https://indexer.example/download/abc?passkey=secret"));
        String message = Redactor.message(
                "failed https://indexer.example/x?passkey=secret magnet:?xt=urn:btih:abc");
        assertTrue(message.contains("<redacted-url>"));
        assertTrue(message.contains("<redacted-source>"));
        assertTrue(!message.contains("secret"));
        assertEquals("auth failed passkey=<redacted>",
                Redactor.message("auth failed passkey=secret"));
    }
}
