package com.samgim.call;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(TurnProperties.class)
class IceServers {
    private static final Duration LIFETIME = Duration.ofHours(1);
    private static final String ALGORITHM = "HmacSHA1";

    private final List<String> stunUrls;
    private final List<String> turnUrls;
    private final String secret;

    IceServers(TurnProperties properties) {
        var urls = properties.urls() == null ? List.<String>of()
                : properties.urls().stream().map(String::strip).filter(url -> !url.isEmpty()).toList();
        if (urls.isEmpty()) {
            urls = List.of(properties.stunUrl().strip());
            if (!isStun(urls.getFirst())) {
                throw new IllegalArgumentException("STUN_URL은 stun:으로 시작해야 합니다.");
            }
        }
        if (!urls.stream().allMatch(url -> isStun(url) || isTurn(url))) {
            throw new IllegalArgumentException("TURN_URLS는 stun:, turn:, turns: 주소만 쓸 수 있습니다.");
        }
        this.stunUrls = urls.stream().filter(IceServers::isStun).toList();
        this.turnUrls = urls.stream().filter(IceServers::isTurn).toList();
        this.secret = properties.secret();
        if (!turnUrls.isEmpty() && (secret == null || secret.isBlank())) {
            throw new IllegalArgumentException("TURN 주소를 쓰려면 TURN_SECRET이 필요합니다.");
        }
    }

    IceServersResponse create(long callId, Instant now) {
        Instant expiresAt = now.plus(LIFETIME).truncatedTo(ChronoUnit.SECONDS);
        var servers = new ArrayList<IceServersResponse.IceServer>();
        if (!stunUrls.isEmpty()) {
            servers.add(new IceServersResponse.IceServer(stunUrls, null, null));
        }
        if (!turnUrls.isEmpty()) {
            String username = expiresAt.getEpochSecond() + ":" + callId;
            servers.add(new IceServersResponse.IceServer(turnUrls, username, sign(username)));
        }
        return new IceServersResponse(List.copyOf(servers), expiresAt);
    }

    private String sign(String username) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("TURN 비밀번호를 만들 수 없습니다.", exception);
        }
    }

    private static boolean isStun(String url) {
        return url.startsWith("stun:");
    }

    private static boolean isTurn(String url) {
        return url.startsWith("turn:") || url.startsWith("turns:");
    }
}
