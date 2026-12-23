package com.samgim.user;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import com.samgim.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 잠금 순서(CallLock → 사용자 → 대화·요청 → 지갑)의 사용자 단계. ID 오름차순으로 잠근다. */
@Component
public class UserLocks {
    private final JdbcClient jdbc;

    UserLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 인증을 통과한 뒤 잠금을 기다리는 사이에 정지됐거나 탈퇴했으면 401. 새 작업을 만드는 곳이 잠근 다음에 부른다.
     */
    public void requireNotSuspended(long userId) {
        boolean active = jdbc.sql("SELECT EXISTS (SELECT 1 FROM users u WHERE u.id = :id AND NOT "
                        + User.suspendedSql("u") + ")")
                .param("id", userId)
                .param("now", Instant.now().atOffset(ZoneOffset.UTC))
                .query(Boolean.class)
                .single();
        if (!active) {
            throw unauthorized();
        }
    }

    /**
     * 파일이나 분석을 저장하는 트랜잭션이 부른다. 탈퇴와 겹치지 않게 사용자 행을 공유 잠금하고,
     * 그 사이에 탈퇴했으면 401이다.
     */
    public void requireExisting(long userId) {
        if (jdbc.sql("SELECT id FROM users WHERE id = :id FOR SHARE")
                .param("id", userId)
                .query(Long.class)
                .optional()
                .isEmpty()) {
            throw unauthorized();
        }
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
    }

    /** null은 건너뛰고, 잠근 사용자 ID를 돌려준다. */
    public List<Long> lock(Long... userIds) {
        var ids = Arrays.stream(userIds).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        // 다른 트랜잭션의 외래 키 확인은 막지 않는다.
        return jdbc.sql("SELECT id FROM users WHERE id IN (:ids) ORDER BY id FOR NO KEY UPDATE")
                .param("ids", ids)
                .query(Long.class)
                .list();
    }
}
