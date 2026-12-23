package com.samgim.analysis;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.analysis.openai")
record OpenAiProperties(String apiKey, String model, String baseUrl) {
    OpenAiProperties {
        if (model == null || model.isBlank()) {
            model = "gpt-6.3-astra";
        }
        // analyses.feedback_model의 길이
        if (model.length() > 50) {
            throw new IllegalArgumentException("모델 이름은 50자 이하여야 합니다.");
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://api.openai.com";
        }
    }

    boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String toString() {
        return "OpenAiProperties[model=" + model + ", baseUrl=" + baseUrl + "]";
    }
}
