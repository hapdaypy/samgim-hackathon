package com.samgim.credit;

/** 커밋 뒤에 보낼 알림. 값은 보낼 때 DB에서 읽는다. */
sealed interface CreditNotice {
    record Balance(long memberId) implements CreditNotice {}

    record Earnings(long trainerId) implements CreditNotice {}
}
