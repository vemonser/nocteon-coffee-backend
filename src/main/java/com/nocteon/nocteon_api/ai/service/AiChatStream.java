package com.nocteon.nocteon_api.ai.service;

import com.nocteon.nocteon_api.ai.dto.event.AiChatStreamEvent;

import reactor.core.publisher.Flux;

public record AiChatStream(String sessionId, Flux<AiChatStreamEvent> events) {
}
