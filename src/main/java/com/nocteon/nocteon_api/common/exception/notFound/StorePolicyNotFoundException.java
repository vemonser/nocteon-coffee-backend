package com.nocteon.nocteon_api.common.exception.notFound;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class StorePolicyNotFoundException extends BaseApiException {

    public StorePolicyNotFoundException() {
        super("error.storePolicy.notFound", HttpStatus.NOT_FOUND);
    }
}
