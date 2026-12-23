package com.samgim.credit;

import java.util.UUID;

import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class CreditChargeDisabledIntegrationTest extends ApiTestSupport {
    @Test
    void testChargeIsOffByDefault() throws Exception {
        String body = "{\"clientChargeId\":\"%s\",\"credits\":5000}".formatted(UUID.randomUUID());

        assertError(as("member1@example.com", json(post(PREFIX + "/credits/charges"), body)), 403,
                "CHARGE_DISABLED");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_entries WHERE kind = 'CHARGE'", Long.class))
                .isZero();
    }
}
