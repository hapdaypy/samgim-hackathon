package com.samgim.credit;

import java.time.Instant;

record EarningEntryResponse(long id, CreditKind kind, CreditStatus status, int credits,
                            CreditEntryResponse.Person member, Instant occurredAt) {}
