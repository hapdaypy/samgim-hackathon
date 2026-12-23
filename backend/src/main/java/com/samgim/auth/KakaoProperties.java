package com.samgim.auth;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.kakao")
record KakaoProperties(String restApiKey, String clientSecret, String adminKey, List<String> redirectUris,
                       String authUrl, String apiUrl) {
    KakaoProperties {
        redirectUris = redirectUris == null ? List.of()
                : redirectUris.stream().map(String::trim).filter(uri -> !uri.isEmpty()).toList();
    }

    @Override
    public String toString() {
        return "KakaoProperties[redirectUris=" + redirectUris + "]";
    }
}
