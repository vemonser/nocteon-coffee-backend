package com.nocteon.nocteon_api.ai.service;

import com.nocteon.nocteon_api.auth.security.UserPrincipal;

/**
 * Per-turn tool context. Identity comes from the JWT principal (null for guests) and is never
 * taken from the request body.
 */
public record AiTurnContext(String sessionId, String turnId, UserPrincipal principal, String language) {

    public Long userId() {
        return principal == null ? null : principal.getUserId();
    }
}
