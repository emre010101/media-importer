package com.mediaimporter.source;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MagnetLinkTest {

    @Test
    void parsesHexInfoHashAndDisplayName() {
        MagnetLink link = MagnetLink.parse(
                "magnet:?xt=urn:btih:0123456789ABCDEF0123456789ABCDEF01234567&dn=The%20Matrix&tr=udp%3A%2F%2Ftracker");
        assertEquals("0123456789abcdef0123456789abcdef01234567", link.hash());
        assertEquals("The Matrix", link.displayName());
    }

    @Test
    void rejectsMissingOrInvalidHashes() {
        assertThrows(SourceValidationException.class,
                () -> MagnetLink.parse("magnet:?dn=NoHash"));
        assertThrows(SourceValidationException.class,
                () -> MagnetLink.parse("magnet:?xt=urn:btih:short"));
        assertThrows(SourceValidationException.class,
                () -> MagnetLink.parse("http://example.com/movie.torrent"));
    }

    @Test
    void convertsBase32InfoHash() {
        String hex = "0123456789abcdef0123456789abcdef01234567";
        String base32 = toBase32(hex);
        MagnetLink link = MagnetLink.parse("magnet:?xt=urn:btih:" + base32);
        assertEquals(hex, link.hash());
    }

    private static String toBase32(String hex) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        StringBuilder bits = new StringBuilder();
        for (char c : hex.toCharArray()) {
            bits.append(String.format("%4s", Integer.toBinaryString(Integer.parseInt(String.valueOf(c), 16)))
                    .replace(' ', '0'));
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < bits.length(); i += 5) {
            out.append(alphabet.charAt(Integer.parseInt(bits.substring(i, i + 5), 2)));
        }
        return out.toString();
    }
}
