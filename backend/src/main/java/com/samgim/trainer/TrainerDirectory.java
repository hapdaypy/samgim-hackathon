package com.samgim.trainer;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class TrainerDirectory {
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final TrainerRepository trainers;
    private final JdbcClient jdbc;
    private final SecureRandom random = new SecureRandom();

    TrainerDirectory(TrainerRepository trainers, JdbcClient jdbc) {
        this.trainers = trainers;
        this.jdbc = jdbc;
    }

    /** 승인 전 프로필을 신청 코드와 함께 만든다. 사용자를 저장한 트랜잭션에서 부른다. */
    public void createProfile(long userId) {
        var code = new StringBuilder();
        random.ints(10, 0, CODE_ALPHABET.length()).forEach(index -> code.append(CODE_ALPHABET.charAt(index)));
        jdbc.sql("INSERT INTO trainer_profiles (user_id, application_code) VALUES (:userId, :code)")
                .param("userId", userId)
                .param("code", code.toString())
                .update();
    }

    /** 승인됐고 정지 중이 아닌 트레이너인지. */
    public boolean exists(long trainerId) {
        return trainers.findVisible(trainerId, Instant.now()).isPresent();
    }

    /**
     * 요청을 받을 때의 가격과 답변 횟수. 저장을 마칠 때까지 바뀌지 않게 프로필을 공유 잠금한다.
     * 트레이너가 아니면 비어 있다.
     */
    public Optional<Terms> lockTerms(long trainerId) {
        var terms = jdbc.sql("""
                SELECT call_price, feedback_price, feedback_answer_limit FROM trainer_profiles
                WHERE user_id = :trainerId FOR SHARE
                """)
                .param("trainerId", trainerId)
                .query((row, number) -> new Terms(row.getObject("call_price", Integer.class),
                        row.getObject("feedback_price", Integer.class), row.getInt("feedback_answer_limit")))
                .optional();
        return terms.filter(found -> exists(trainerId));
    }

    /** 가격이 null이면 아직 정하지 않은 것이다. */
    public record Terms(Integer callPrice, Integer feedbackPrice, int feedbackAnswerLimit) {}
}
