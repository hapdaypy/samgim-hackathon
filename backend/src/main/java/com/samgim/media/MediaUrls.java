package com.samgim.media;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MediaUrls {
    private static final Duration VIDEO_URL_LIFETIME = Duration.ofHours(1);
    private static final Pattern POSITIVE_NUMBER = Pattern.compile("[1-9][0-9]{0,18}");
    private static final String ALGORITHM = "HmacSHA256";

    private final String baseUrl;
    private final SecretKeySpec key;

    MediaUrls(@Value("${app.public-base-url}") String publicBaseUrl, MediaProperties properties) {
        this.baseUrl = publicBaseUrl.replaceAll("/+$", "");
        this.key = new SecretKeySpec(properties.urlSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    public String photo(String photoKey) {
        return photoKey == null ? null : baseUrl + "/api/v1/media/photos/" + photoKey;
    }

    public SignedUrl video(long videoId) {
        long expires = Instant.now().plus(VIDEO_URL_LIFETIME).getEpochSecond();
        String url = baseUrl + "/api/v1/media/videos/" + videoId + "?expires=" + expires
                + "&sig=" + sign(Long.toString(videoId), Long.toString(expires));
        return new SignedUrl(url, Instant.ofEpochSecond(expires));
    }

    public boolean isValidVideoSignature(String videoId, String expires, String signature) {
        if (!isPositiveLong(videoId) || !isPositiveLong(expires) || signature == null) {
            return false;
        }
        boolean signed = MessageDigest.isEqual(sign(videoId, expires).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
        return signed && Instant.now().getEpochSecond() < Long.parseLong(expires);
    }

    private static boolean isPositiveLong(String value) {
        if (value == null || !POSITIVE_NUMBER.matcher(value).matches()) {
            return false;
        }
        // 19자리는 long의 범위를 넘을 수 있다.
        return value.length() < 19 || value.compareTo(Long.toString(Long.MAX_VALUE)) <= 0;
    }

    private String sign(String videoId, String expires) {
        try {
            var mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal((videoId + ":" + expires).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("영상 주소에 서명하지 못했습니다.", exception);
        }
    }

    public record SignedUrl(String url, Instant expiresAt) {}
}
