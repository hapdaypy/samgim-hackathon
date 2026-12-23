package com.samgim.credit;

import java.util.Set;
import java.util.regex.Pattern;

import com.samgim.common.InvalidInput;
import com.samgim.common.StrictInteger;
import com.samgim.common.StrictString;
import tools.jackson.databind.annotation.JsonDeserialize;

record ChargeRequest(
        @JsonDeserialize(using = StrictString.class) String clientChargeId,
        @JsonDeserialize(using = StrictInteger.class) Integer credits) {
    private static final Set<Integer> AMOUNTS = Set.of(5_000, 10_000, 30_000, 50_000);
    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    void validate() {
        if (clientChargeId == null || !UUID_FORMAT.matcher(clientChargeId).matches()) {
            throw InvalidInput.field("clientChargeId", "충전 ID는 UUID여야 합니다.");
        }
        if (credits == null || !AMOUNTS.contains(credits)) {
            throw InvalidInput.field("credits", "5000, 10000, 30000, 50000 중에서 선택해 주세요.");
        }
    }
}
