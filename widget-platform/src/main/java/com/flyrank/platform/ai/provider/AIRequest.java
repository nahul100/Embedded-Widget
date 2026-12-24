package com.flyrank.platform.ai.provider;

public record AIRequest(String model, String enquiryText, int maxOutputTokens) {
}
