package com.mediaimporter.common;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Redactor {

    private static final Pattern MAGNET_HASH =
            Pattern.compile("(?i)xt=urn:btih:([a-z0-9]+)");
    private static final Pattern MAGNET = Pattern.compile("(?i)magnet:\\?[^\\s]+");
    private static final Pattern URL = Pattern.compile("(?i)https?://[^\\s]+");
    private static final Pattern PASSKEY = Pattern.compile("(?i)(passkey|token|auth)=([^&\\s]+)");

    private Redactor() {
    }

    public static String source(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        if (source.regionMatches(true, 0, "magnet:", 0, 7)) {
            Matcher matcher = MAGNET_HASH.matcher(source);
            if (matcher.find()) {
                return "magnet:?xt=urn:btih:" + matcher.group(1).toLowerCase();
            }
            return "magnet:<redacted>";
        }
        try {
            URI uri = URI.create(source);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme != null && host != null) {
                return scheme.toLowerCase() + "://" + host.toLowerCase() + "/<redacted>";
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through to the generic value.
        }
        return "<redacted-source>";
    }

    public static String message(String message) {
        if (message == null) {
            return null;
        }
        String sanitized = PASSKEY.matcher(message).replaceAll("$1=<redacted>");
        sanitized = MAGNET.matcher(sanitized).replaceAll("<redacted-source>");
        sanitized = URL.matcher(sanitized).replaceAll("<redacted-url>");
        sanitized = sanitized.replaceAll("[\\r\\n\\t]+", " ").trim();
        return sanitized.length() > 500 ? sanitized.substring(0, 500) + "..." : sanitized;
    }
}
