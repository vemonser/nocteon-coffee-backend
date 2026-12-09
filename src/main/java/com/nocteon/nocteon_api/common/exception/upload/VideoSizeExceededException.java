package com.nocteon.nocteon_api.common.exception.upload;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

/** The uploaded video is larger than the configured limit. */
public class VideoSizeExceededException extends BaseApiException {

    public VideoSizeExceededException() {
        super("error.video.size.exceeded", HttpStatus.BAD_REQUEST);
    }
}
