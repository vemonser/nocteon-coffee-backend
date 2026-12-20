package com.nocteon.nocteon_api.common.exception.invalid;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class StorePolicyHtmlException extends BaseApiException {

    public StorePolicyHtmlException() {
        super("error.storePolicy.htmlNotAllowed", HttpStatus.BAD_REQUEST);
    }
}
