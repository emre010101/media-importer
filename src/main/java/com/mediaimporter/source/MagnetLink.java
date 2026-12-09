package com.mediaimporter.source;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MagnetLink {

    private static final Pattern BTIH = Pattern.compile("(?i)urn:btih:([a-z0-9]{32,40})");
    private static final Pattern HEX_40 = Pattern.compile("[0-9a-fA-F]{40}");
    private static final Pattern BASE32_32 = Pattern.compile("[A-Za-z2-7]{32}");

    private final String raw;
    private final String hash;
    private final String displayName;

    private MagnetLink(String raw, String hash, String displayName) {
        this.raw = raw;
        this.hash = hash;
        this.displayName = displayName;
    }

    public static MagnetLink parse(String value) {
        String trimmed = value == null ? "" : value.strip();
        if (!trimmed.regionMatches(true, 0, "magnet:?", 0, 8)) {
            throw new SourceValidationException("Magnet links must start with magnet:?");
        }
        if (trimmed.length() > 16_384) {
            throw new SourceValidationException("Magnet link is too long");
        }

        String query = trimmed.substring(8);
        Matcher matcher = BTIH.matcher(URLDecoder.decode(query, StandardCharsets.UTF_8));
        if (!matcher.find()) {
            throw new SourceValidationException("Magnet link does not contain an xt=urn:btih info hash");
        }
        String candidate = matcher.group(1);
        String hash;
        if (HEX_40.matcher(candidate).matches()) {
            hash = candidate.toLowerCase(Locale.ROOT);
        } else if (BASE32_32.matcher(candidate).matches()) {
            hash = base32ToHex(candidate);
        } else {
            throw new SourceValidationException("Magnet link contains an invalid info hash");
        }

        String displayName = null;
        for (String part : query.split("&")) {
            int equals = part.indexOf('=');
            if (equals > 0) {
                String key = part.substring(0, equals);
                if (key.equalsIgnoreCase("dn")) {
                    String decoded = URLDecoder.decode(part.substring(equals + 1), StandardCharsets.UTF_8);
                    displayName = decoded.strip();
                    if (displayName.isEmpty()) {
                        displayName = null;
                    }
                }
            }
        }
        return new MagnetLink(trimmed, hash, displayName);
    }

    static String base32ToHex(String value) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        StringBuilder bits = new StringBuilder(value.length() * 5);
        for (char c : value.toUpperCase(Locale.ROOT).toCharArray()) {
            int index = alphabet.indexOf(c);
            if (index < 0) {
                throw new SourceValidationException("Magnet link contains an invalid base32 info hash");
            }
            bits.append(String.format("%5s", Integer.toBinaryString(index)).replace(' ', '0'));
        }
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i + 4 <= bits.length(); i += 4) {
            hex.append(Integer.toHexString(Integer.parseInt(bits.substring(i, i + 4), 2)));
        }
        if (hex.length() != 40) {
            throw new SourceValidationException("Magnet link contains an invalid base32 info hash");
        }
        return hex.toString();
    }

    public String raw() {
        return raw;
    }

    public String hash() {
        return hash;
    }

    public String displayName() {
        return displayName;
    }

    public static boolean looksLikeMagnet(String value) {
        return value != null && value.strip().regionMatches(true, 0, "magnet:", 0, 7);
    }

    public static boolean looksLikeHttp(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.strip();
        return trimmed.regionMatches(true, 0, "http://", 0, 7)
                || trimmed.regionMatches(true, 0, "https://", 0, 8);
    }

    public static URI parseHttpUri(String value) {
        try {
            URI uri = new URI(value.strip());
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new SourceValidationException("Torrent URL must include a scheme and host");
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new SourceValidationException("Only http and https torrent URLs are supported");
            }
            if (uri.getUserInfo() != null) {
                throw new SourceValidationException("Torrent URLs must not contain credentials");
            }
            return uri;
        } catch (URISyntaxException e) {
            throw new SourceValidationException("Torrent URL is not valid");
        }
    }
}
