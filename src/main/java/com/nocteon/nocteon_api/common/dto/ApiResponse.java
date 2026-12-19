package com.nocteon.nocteon_api.common.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nocteon.nocteon_api.common.dto.Summary;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class ApiResponse<T> {
    private boolean success;
    private String message;
    private String code;
    private T data;
    private List<ApiFieldError> errors;
    /** Structured error details, e.g. {@code {"availableQuantity": 2}}. Absent when null. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Map<String, Object> details;
    private Instant timestamp;
    private Summary summary;

    public static <T> ApiResponse<T> success(T data, String message) {
        return ApiResponse.<T>builder()
                .success(true)
                .message(message)
                .data(data)
                .timestamp(Instant.now())
                .build();
    }

    public static <T> ApiResponse<T> success(T data, String message, Summary summary) {
        return ApiResponse.<T>builder()
                .success(true)
                .message(message)
                .data(data)
                .summary(summary)
                .timestamp(Instant.now())
                .build();
    }

    public static <T> ApiResponse<T> error(String message) {
        return error(message, null, null, null);
    }

    public static <T> ApiResponse<T> error(String message, List<ApiFieldError> errors) {
        return error(message, errors, null, null);
    }

    public static <T> ApiResponse<T> error(String message, List<ApiFieldError> errors,
            String code, Map<String, Object> details) {
        return ApiResponse.<T>builder()
                .success(false)
                .code(code)
                .message(message)
                .errors(errors)
                .details(details)
                .timestamp(Instant.now())
                .build();
    }
}