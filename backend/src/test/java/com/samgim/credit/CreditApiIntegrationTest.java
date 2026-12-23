package com.samgim.credit;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CreditApiIntegrationTest extends CreditTestSupport {
    private static final String CHARGES = CREDITS + "/charges";
    private static final String ENTRIES = CREDITS + "/entries";

    @Test
    void migrationAddsColumnsAndChecks() {
        assertThat(jdbc.queryForList("""
                SELECT table_name || '.' || column_name FROM information_schema.columns
                WHERE table_name IN ('call_requests', 'call_assignments')
                  AND column_name IN ('client_request_id', 'requested_credits', 'credits')
                """, String.class)).containsExactlyInAnyOrder("call_requests.client_request_id",
                "call_requests.requested_credits", "call_assignments.credits");
        assertThat(jdbc.queryForList("""
                SELECT indexdef FROM pg_indexes WHERE tablename = 'credit_entries'
                """, String.class)).anyMatch(index -> index.contains("(member_id, created_at DESC, id DESC)"))
                .anyMatch(index -> index.contains("(trainer_id, status)"))
                .anyMatch(index -> index.contains("UNIQUE") && index.contains("(member_id, client_charge_id)"))
                .anyMatch(index -> index.contains("UNIQUE") && index.contains("(thread_id)"))
                .anyMatch(index -> index.contains("UNIQUE") && index.contains("(call_request_id)"));

        for (int price : List.of(0, 1000, 1_000_000)) {
            price(FIRST, price);
        }
        price(FIRST, null);
        for (int price : List.of(-1, 1, 999, 1_000_001)) {
            assertThatThrownBy(() -> price(FIRST, price)).isInstanceOf(DataIntegrityViolationException.class);
        }
        long member = userId(MEMBER);
        for (String values : List.of(
                "'CHARGE', 'HELD', 1, null, now(), null",
                "'CHARGE', 'DONE', 1, null, now(), now()",
                "'CALL', 'DONE', 1, null, now(), null",
                "'CALL', 'REFUNDED', 1, null, now(), null",
                "'CALL', 'HELD', 0, null, now(), null")) {
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO credit_entries (kind, status, credits, client_charge_id, created_at, settled_at,
                                                member_id)
                    VALUES (%s, ?)
                    """.formatted(values), member)).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update("INSERT INTO credit_wallets VALUES (?, -1)", member))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void chargesOnlyTheListedAmounts() throws Exception {
        long expected = 0;
        for (int amount : List.of(5_000, 10_000, 30_000, 50_000)) {
            var response = body(as(MEMBER, json(post(CHARGES), charge(UUID.randomUUID(), amount).toString()))
                    .andExpect(status().isCreated()));
            expected += amount;
            assertThat(response.get("balance").asLong()).isEqualTo(expected);
            var entry = response.get("entry");
            assertThat(entry.propertyNames()).containsExactly("id", "kind", "status", "credits", "trainer",
                    "threadId", "callRequestId", "createdAt");
            assertThat(entry.get("kind").asString()).isEqualTo("CHARGE");
            assertThat(entry.get("status").asString()).isEqualTo("DONE");
            assertThat(entry.get("credits").asInt()).isEqualTo(amount);
            assertThat(entry.get("trainer").isNull()).isTrue();
        }
        assertThat(balance(MEMBER)).isEqualTo(95_000);

        for (String body : List.of("{}", "{\"clientChargeId\":\"%s\"}", "{\"credits\":5000}",
                "{\"clientChargeId\":\"1-2-3-4-5\",\"credits\":5000}", "{\"clientChargeId\":\"%s\",\"credits\":0}",
                "{\"clientChargeId\":\"%s\",\"credits\":5001}", "{\"clientChargeId\":\"%s\",\"credits\":-5000}",
                "{\"clientChargeId\":\"%s\",\"credits\":\"5000\"}",
                "{\"clientChargeId\":\"%s\",\"credits\":5000.0}")) {
            assertError(as(MEMBER, json(post(CHARGES), body.replace("%s", UUID.randomUUID().toString()))), 400,
                    "INVALID_INPUT");
        }
        assertThat(balance(MEMBER)).isEqualTo(95_000);
    }

    @Test
    void repeatedChargeIdChargesOnce() throws Exception {
        var body = charge(UUID.randomUUID(), 10_000).toString();
        var first = body(as(MEMBER, json(post(CHARGES), body)).andExpect(status().isCreated()));
        var again = body(as(MEMBER, json(post(CHARGES), body)).andExpect(status().isOk()));
        assertThat(again).isEqualTo(first);
        assertError(as(MEMBER, json(post(CHARGES), body.replace("10000", "30000"))), 400, "INVALID_INPUT");
        assertThat(balance(MEMBER)).isEqualTo(10_000);

        as(OTHER, json(post(CHARGES), body)).andExpect(status().isCreated());
        assertThat(balance(OTHER)).isEqualTo(10_000);
        assertThat(balance(MEMBER)).isEqualTo(10_000);
    }

    @Test
    void concurrentChargesNeitherDuplicateNorLose() throws Exception {
        for (int round = 0; round < 5; round++) {
            jdbc.update("DELETE FROM credit_entries");
            jdbc.update("DELETE FROM credit_wallets");
            var same = charge(UUID.randomUUID(), 10_000).toString();
            assertThat(together(() -> as(MEMBER, json(post(CHARGES), same)),
                    () -> as(MEMBER, json(post(CHARGES), same)))).containsExactlyInAnyOrder(200, 201);
            assertThat(balance(MEMBER)).isEqualTo(10_000);

            assertThat(together(() -> as(OTHER, json(post(CHARGES), charge(UUID.randomUUID(), 5_000).toString())),
                    () -> as(OTHER, json(post(CHARGES), charge(UUID.randomUUID(), 30_000).toString()))))
                    .containsExactly(201, 201);
            assertThat(balance(OTHER)).isEqualTo(35_000);
        }
    }

    @Test
    void listsOwnEntriesNewestFirstWithTiedTimes() throws Exception {
        assertThat(balance(MEMBER)).isZero();
        assertThat(read(MEMBER, ENTRIES).toString()).isEqualTo("{\"items\":[],\"nextCursor\":null}");

        grant(MEMBER, 50_000);
        grant(MEMBER, 10_000);
        grant(OTHER, 30_000);
        connect(FIRST);
        long thread = thread(MEMBER, FIRST, 18_000);
        long requestId = call(MEMBER, auto(18_000));
        jdbc.update("UPDATE credit_entries SET created_at = '2026-01-01T00:00:00Z'");

        var ids = new ArrayList<Long>();
        String cursor = null;
        do {
            var request = get(ENTRIES).param("size", "1");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(as(MEMBER, request).andExpect(status().isOk()));
            page.get("items").forEach(item -> ids.add(item.get("id").asLong()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        assertThat(ids).containsExactlyElementsOf(jdbc.queryForList(
                "SELECT id FROM credit_entries WHERE member_id = ? ORDER BY id DESC", Long.class, userId(MEMBER)));

        var items = read(MEMBER, ENTRIES).get("items");
        assertThat(items.size()).isEqualTo(4);
        var callEntry = items.get(0);
        assertThat(callEntry.get("kind").asString()).isEqualTo("CALL");
        assertThat(callEntry.get("status").asString()).isEqualTo("HELD");
        assertThat(callEntry.get("callRequestId").asLong()).isEqualTo(requestId);
        assertThat(callEntry.get("threadId").isNull()).isTrue();
        // 매칭할 트레이너가 정해지기 전이다.
        assertThat(callEntry.get("trainer").isNull()).isTrue();
        assertThat(callEntry.get("createdAt").asString()).isEqualTo("2026-01-01T00:00:00Z");
        var chatEntry = items.get(1);
        assertThat(chatEntry.get("kind").asString()).isEqualTo("CHAT");
        assertThat(chatEntry.get("threadId").asLong()).isEqualTo(thread);
        assertThat(chatEntry.get("trainer").toString())
                .isEqualTo("{\"id\":%d,\"name\":\"박코치\"}".formatted(userId(FIRST)));
        assertThat(items.get(2).get("trainer").isNull()).isTrue();

        assertError(as(MEMBER, get(ENTRIES).param("size", "51")), 400, "INVALID_INPUT");
        assertError(as(MEMBER, get(ENTRIES).param("cursor", "x")), 400, "INVALID_INPUT");
    }

    @Test
    void separatesMemberAndTrainerApis() throws Exception {
        for (String url : List.of(CREDITS, ENTRIES)) {
            assertError(as(FIRST, get(url)), 403, "FORBIDDEN");
            assertError(perform(get(url)), 401, "UNAUTHORIZED");
        }
        assertError(as(FIRST, json(post(CHARGES), charge(UUID.randomUUID(), 5_000).toString())), 403, "FORBIDDEN");
        assertError(perform(json(post(CHARGES), "{}")), 401, "UNAUTHORIZED");
        for (String url : List.of(EARNINGS, EARNINGS + "/entries")) {
            assertError(as(MEMBER, get(url)), 403, "FORBIDDEN");
            assertError(perform(get(url)), 401, "UNAUTHORIZED");
        }
    }

    private ObjectNode charge(UUID id, int credits) {
        return mapper.createObjectNode().put("clientChargeId", id.toString()).put("credits", credits);
    }
}
