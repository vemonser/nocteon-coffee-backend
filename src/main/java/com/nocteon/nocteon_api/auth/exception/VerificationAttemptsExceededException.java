package com.nocteon.nocteon_api.auth.exception;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/**
 * A verification code was guessed wrong too many times.
 *
 * <p>429 rather than 400: the code is still well formed, the caller has simply
 * exhausted this code's attempts and must request a new one.
 */
public class VerificationAttemptsExceededException extends BaseApiException {
    public VerificationAttemptsExceededException() {
        super("error.verification.tooManyAttempts", HttpStatus.TOO_MANY_REQUESTS);
    }
}
