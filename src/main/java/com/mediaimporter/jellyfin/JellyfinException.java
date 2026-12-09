package com.mediaimporter.jellyfin;

/**
 * Failures talking to Jellyfin. The kind is intentionally coarse: callers need
 * to distinguish "integration is off" from "Jellyfin is unreachable" without
 * ever seeing the API key or a raw upstream response.
 */
public class JellyfinException extends RuntimeException {

    public enum Kind {
        DISABLED,
        NOT_CONFIGURED,
        UNAUTHORIZED,
        TIMEOUT,
        UNAVAILABLE,
        NOT_FOUND,
        INVALID_RESPONSE
    }

    private final Kind kind;

    public JellyfinException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public JellyfinException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
