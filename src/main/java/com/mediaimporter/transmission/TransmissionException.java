package com.mediaimporter.transmission;

public class TransmissionException extends RuntimeException {

    public enum Kind {
        UNAVAILABLE,
        AUTHENTICATION,
        TIMEOUT,
        RPC_ERROR,
        INVALID_RESPONSE
    }

    private final Kind kind;

    public TransmissionException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public TransmissionException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
