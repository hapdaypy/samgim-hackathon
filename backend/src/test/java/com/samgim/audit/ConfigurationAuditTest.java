package com.samgim.audit;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.io.FileSystemResource;

import static org.assertj.core.api.Assertions.assertThat;

/** 다른 테스트는 시간을 줄여서 돌리므로, 운영 설정의 값이 명세와 같은지는 파일에서 읽어 확인한다. */
class ConfigurationAuditTest {
    @Test
    void shippedDurationsAndThresholdsMatchTheSpec() {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource("src/main/resources/application.yml"));
        var properties = yaml.getObject();

        Map.ofEntries(
                Map.entry("app.call.assignment-timeout", Duration.ofSeconds(30)),
                Map.entry("app.call.auto-timeout", Duration.ofMinutes(3)),
                Map.entry("app.call.ready-timeout", Duration.ofMinutes(5)),
                Map.entry("app.call.direct-lifetime", Duration.ofDays(7)),
                Map.entry("app.call.sweep-interval", Duration.ofSeconds(1)),
                Map.entry("app.call.connect-timeout", Duration.ofSeconds(30)),
                Map.entry("app.call.peer-left-timeout", Duration.ofSeconds(30)),
                Map.entry("app.realtime.auth-timeout", Duration.ofSeconds(5)),
                Map.entry("app.realtime.ping-interval", Duration.ofSeconds(30)),
                Map.entry("app.realtime.pong-timeout", Duration.ofSeconds(60)),
                Map.entry("app.analysis.feedback-timeout", Duration.ofSeconds(15)),
                Map.entry("app.media.unused-retention", Duration.ofHours(24)))
                .forEach((key, expected) -> assertThat(DurationStyle.detectAndParse(properties.get(key).toString()))
                        .as(key).isEqualTo(expected));
        assertThat(properties.get("spring.servlet.multipart.max-file-size")).hasToString("200MB");
        assertThat(properties.get("app.analysis.degree.slight")).hasToString("5");
        assertThat(properties.get("app.analysis.degree.notable")).hasToString("10");
        assertThat(properties.get("app.analysis.percent.slight")).hasToString("10");
        assertThat(properties.get("app.analysis.percent.notable")).hasToString("20");
        assertThat(properties.get("spring.jpa.hibernate.ddl-auto")).hasToString("validate");
    }
}
