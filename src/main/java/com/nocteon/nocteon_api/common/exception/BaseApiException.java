package com.nocteon.nocteon_api.common.exception;

import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;

import lombok.Getter;

@Getter
public abstract class BaseApiException extends RuntimeException {

    private final String messageKey;
    private final HttpStatus status;
    /**
     * The one argument the message carries — the detail from the provider
     * that refused, for instance. Null when the message needs no argument.
     */
    private final String messageArg;
    /** Stable machine-readable code for clients; derived from the message key when not set explicitly. */
    private final String errorCode;

    protected BaseApiException(String messageKey, HttpStatus status) {
        this(messageKey, status, null, null);
    }

    protected BaseApiException(String messageKey, HttpStatus status, String messageArg) {
        this(messageKey, status, messageArg, null);
    }

    protected BaseApiException(String messageKey, HttpStatus status, String messageArg, String errorCode) {
        super(messageKey);
        this.messageKey = messageKey;
        this.status = status;
        this.messageArg = messageArg;
        this.errorCode = errorCode != null && !errorCode.isBlank() ? errorCode : deriveCode(messageKey);
    }

    public Object[] getMessageArgs() {
        return messageArg == null ? null : new Object[] { messageArg };
    }

    /** Extra structured fields for the error response; null means none. */
    public Map<String, Object> getDetails() {
        return null;
    }

    private static String deriveCode(String messageKey) {
        if (messageKey == null || messageKey.isBlank()) {
            return "ERROR";
        }
        String key = messageKey.startsWith("error.") ? messageKey.substring("error.".length()) : messageKey;
        return key.replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .replace('.', '_')
                .replace('-', '_')
                .toUpperCase(Locale.ROOT);
    }
}
