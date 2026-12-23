package com.samgim.credit;

import java.sql.ResultSet;
import java.sql.SQLException;

/** 대화·통화 요청 응답의 payment. 크레딧을 묶은 적이 없으면 null이다. */
public record Payment(int credits, CreditStatus status) {
    /** payment_credits, payment_status 컬럼을 읽는다. */
    public static Payment from(ResultSet row) throws SQLException {
        String status = row.getString("payment_status");
        return status == null ? null : new Payment(row.getInt("payment_credits"), CreditStatus.valueOf(status));
    }
}
