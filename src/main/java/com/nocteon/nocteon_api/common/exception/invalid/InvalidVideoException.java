package com.nocteon.nocteon_api.common.exception.invalid;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/** The uploaded file is empty or is not a video. */
public class InvalidVideoException extends BaseApiException {
    public InvalidVideoException() {
        super("error.video.invalid", HttpStatus.BAD_REQUEST);
    }
}
