package com.flyrank.platform.ai.provider;

import tools.jackson.databind.JsonNode;

public record AIResponse(JsonNode result, int inputTokens, int outputTokens) {
}
