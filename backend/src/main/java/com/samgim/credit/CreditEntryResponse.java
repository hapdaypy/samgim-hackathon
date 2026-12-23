package com.samgim.credit;

import java.time.Instant;

record CreditEntryResponse(long id, CreditKind kind, CreditStatus status, int credits, Person trainer, Long threadId,
                           Long callRequestId, Instant createdAt) {

    record Person(long id, String name) {}
}
