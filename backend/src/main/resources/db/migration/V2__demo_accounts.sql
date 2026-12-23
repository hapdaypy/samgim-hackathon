INSERT INTO users (email, password_hash, name, role, created_at)
SELECT demo.email, '$2b$10$FXUsvNGNKJep/i1vfnFonuXE1oybdxinmeKHhBOqya8QNQ0ym81IC',
       demo.name, demo.role, CURRENT_TIMESTAMP
FROM (VALUES
    ('member1@example.com', '김회원', 'MEMBER'),
    ('member2@example.com', '이회원', 'MEMBER'),
    ('trainer1@example.com', '박코치', 'TRAINER'),
    ('trainer2@example.com', '최코치', 'TRAINER'),
    ('trainer3@example.com', '정코치', 'TRAINER')
) AS demo(email, name, role);

INSERT INTO trainer_profiles (user_id, bio, is_available)
SELECT users.id, demo.bio, demo.is_available
FROM (VALUES
    ('trainer1@example.com', '파워리프팅 지도 8년', true),
    ('trainer2@example.com', '벤치프레스 자세 교정', false),
    ('trainer3@example.com', NULL, true)
) AS demo(email, bio, is_available)
JOIN users ON users.email = demo.email;

INSERT INTO trainer_specialties (user_id, exercise)
SELECT users.id, demo.exercise
FROM (VALUES
    ('trainer1@example.com', 'SQUAT'),
    ('trainer1@example.com', 'DEADLIFT'),
    ('trainer2@example.com', 'BENCH_PRESS'),
    ('trainer3@example.com', 'SQUAT'),
    ('trainer3@example.com', 'BENCH_PRESS')
) AS demo(email, exercise)
JOIN users ON users.email = demo.email;
