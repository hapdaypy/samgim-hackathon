package com.samgim.analysis;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.analysis.claude")
record ClaudeProperties(String apiKey, String model, String baseUrl) {
    ClaudeProperties {
        if (model == null || model.isBlank()) {
            model = "claude-opus-5-6";
        }
        // analyses.feedback_model의 길이
        if (model.length() > 50) {
            throw new IllegalArgumentException("모델 이름은 50자 이하여야 합니다.");
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "https://api.anthropic.com";
        }
    }

    boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String toString() {
        return "ClaudeProperties[model=" + model + ", baseUrl=" + baseUrl + "]";
    }
}
