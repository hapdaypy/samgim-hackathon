package com.samgim.review;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;

/** 대화와 통화 응답에 들어가는 리뷰. */
public record Review(int rating, String text, Instant createdAt, Instant updatedAt) {
    /** reviews를 review라는 별칭으로 LEFT JOIN한 조회에 넣는 컬럼. */
    public static final String COLUMNS = """
            review.rating AS review_rating, review.text AS review_text,
            review.created_at AS review_created_at, review.updated_at AS review_updated_at
            """;

    /** COLUMNS로 읽은 행에 리뷰가 없으면 null이다. */
    public static Review from(ResultSet row) throws SQLException {
        var rating = row.getObject("review_rating", Integer.class);
        return rating == null ? null : new Review(rating, row.getString("review_text"),
                row.getObject("review_created_at", OffsetDateTime.class).toInstant(),
                row.getObject("review_updated_at", OffsetDateTime.class).toInstant());
    }
}
