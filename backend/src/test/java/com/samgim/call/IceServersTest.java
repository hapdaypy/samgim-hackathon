package com.samgim.call;

import java.time.Instant;
import java.util.List;

import com.samgim.call.IceServersResponse.IceServer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IceServersTest {
    private static final Instant NOW = Instant.parse("2026-12-23T05:00:00.750Z");
    private static final String SECRET = "test-turn-secret";
    private static final String STUN = "stun:stun.l.google.com:19302";

    @Test
    void signsTurnCredentialsForOneHour() {
        var response = servers(List.of("stun:turn.example.com:3478", "turn:turn.example.com:3478",
                "turns:turn.example.com:5349"), SECRET).create(601, NOW);

        assertThat(response.expiresAt()).isEqualTo(Instant.parse("2026-12-23T06:00:00Z"));
        // credential은 openssl 등 다른 구현으로 계산한 HMAC-SHA1 값이다.
        assertThat(response.iceServers()).containsExactly(
                new IceServer(List.of("stun:turn.example.com:3478"), null, null),
                new IceServer(List.of("turn:turn.example.com:3478", "turns:turn.example.com:5349"),
                        "1798005600:601", "TZXFN04Sks8fANfO5/GXFqWS6tY="));
    }

    @Test
    void returnsOnlyTheKindsThatAreConfigured() {
        assertThat(servers(List.of("stun:a.example.com", "stun:b.example.com"), "").create(1, NOW).iceServers())
                .containsExactly(new IceServer(List.of("stun:a.example.com", "stun:b.example.com"), null, null));

        var turnOnly = servers(List.of("turn:turn.example.com:3478"), SECRET).create(1, NOW).iceServers();
        assertThat(turnOnly).hasSize(1);
        assertThat(turnOnly.getFirst().urls()).containsExactly("turn:turn.example.com:3478");
        assertThat(turnOnly.getFirst().credential()).isNotNull();
    }

    @Test
    void fallsBackToTheStunUrlWhenTurnUrlsAreEmpty() {
        for (var urls : List.of(List.<String>of(), List.of(" "))) {
            assertThat(servers(urls, "").create(1, NOW).iceServers())
                    .containsExactly(new IceServer(List.of(STUN), null, null));
        }
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatThrownBy(() -> servers(List.of("turn:turn.example.com"), " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> servers(List.of("turns:turn.example.com"), ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> servers(List.of("stun:ok.example.com", "https://turn.example.com"), SECRET))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IceServers(new TurnProperties(List.of(), "", "")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static IceServers servers(List<String> urls, String secret) {
        return new IceServers(new TurnProperties(urls, secret, STUN));
    }
}
