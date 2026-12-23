package com.samgim.auth;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** 로컬에 띄우는 가짜 카카오. 인가 코드마다 응답을 정한다. */
final class FakeKakao {
    private static final AtomicLong IDS = new AtomicLong(System.nanoTime() % 1_000_000_000L);

    final Map<String, User> codes = new ConcurrentHashMap<>();
    final Map<String, Response> unlinkResponses = new ConcurrentHashMap<>();
    final List<String> unlinked = new CopyOnWriteArrayList<>();
    final List<Map<String, String>> tokenRequests = new CopyOnWriteArrayList<>();
    final List<String> unlinkAuthorizations = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    FakeKakao() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/oauth/token", this::token);
        server.createContext("/v2/user/me", this::me);
        server.createContext("/v1/user/unlink", this::unlink);
        server.start();
    }

    String url() {
        return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
    }

    /** 새 카카오 사용자와 그 인가 코드. email이 null이면 이메일을 주지 않는다. */
    String code(String email, String nickname) {
        return code(new User(IDS.incrementAndGet(), email, true, true, nickname));
    }

    String code(User user) {
        String code = UUID.randomUUID().toString();
        codes.put(code, user);
        return code;
    }

    private void token(HttpExchange exchange) throws IOException {
        var form = form(exchange);
        tokenRequests.add(form);
        var user = codes.get(form.get("code"));
        if (user == null) {
            respond(exchange, new Response(400, "{\"error\":\"invalid_grant\",\"error_code\":\"KOE320\"}"));
            return;
        }
        user.onToken.run();
        pause(user.tokenDelayMillis);
        respond(exchange, new Response(user.tokenStatus, "{\"access_token\":\"" + form.get("code") + "\"}"));
    }

    private void me(HttpExchange exchange) throws IOException {
        var user = codes.get(exchange.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length()));
        pause(user.userDelayMillis);
        var account = new StringBuilder("{");
        if (user.email != null) {
            account.append("\"email\":\"").append(user.email).append("\",");
            if (user.valid != null) {
                account.append("\"is_email_valid\":").append(user.valid).append(',');
            }
            if (user.verified != null) {
                account.append("\"is_email_verified\":").append(user.verified).append(',');
            }
        }
        account.append("\"profile\":{");
        if (user.nickname != null) {
            account.append("\"nickname\":\"").append(user.nickname).append('"');
        }
        account.append("}}");
        respond(exchange, new Response(200, "{\"id\":" + user.id + ",\"kakao_account\":" + account + "}"));
    }

    private void unlink(HttpExchange exchange) throws IOException {
        unlinkAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
        String target = form(exchange).get("target_id");
        unlinked.add(target);
        respond(exchange, unlinkResponses.getOrDefault(target, new Response(200, "{\"id\":1}")));
    }

    private static Map<String, String> form(HttpExchange exchange) throws IOException {
        var form = new HashMap<String, String>();
        for (String pair : new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
            var parts = pair.split("=", 2);
            form.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return form;
    }

    private static void respond(HttpExchange exchange, Response response) throws IOException {
        byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(response.status(), body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    record Response(int status, String body) {}

    static final class User {
        final long id;
        final String email;
        final Boolean valid;
        final Boolean verified;
        final String nickname;
        int tokenStatus = 200;
        long tokenDelayMillis;
        long userDelayMillis;
        Runnable onToken = () -> {};

        User(long id, String email, Boolean valid, Boolean verified, String nickname) {
            this.id = id;
            this.email = email;
            this.valid = valid;
            this.verified = verified;
            this.nickname = nickname;
        }

        static User of(String email, Boolean valid, Boolean verified) {
            return new User(IDS.incrementAndGet(), email, valid, verified, "민수");
        }
    }
}
