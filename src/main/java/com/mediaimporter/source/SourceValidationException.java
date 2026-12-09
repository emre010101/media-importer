package com.mediaimporter.source;

import com.mediaimporter.common.ApiException;
import org.springframework.http.HttpStatus;

public class SourceValidationException extends ApiException {

    public SourceValidationException(String message) {
        super(HttpStatus.BAD_REQUEST, "INVALID_SOURCE", message);
    }
}
