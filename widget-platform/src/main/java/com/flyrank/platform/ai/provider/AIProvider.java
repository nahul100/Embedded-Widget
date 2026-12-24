package com.flyrank.platform.ai.provider;

public interface AIProvider {

    String providerName();

    String modelName();

    AIResponse analyze(AIRequest request);
}
