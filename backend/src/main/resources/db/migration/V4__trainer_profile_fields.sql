ALTER TABLE trainer_profiles
    ADD COLUMN photo_key varchar(255) UNIQUE,
    ADD COLUMN certification varchar(60),
    ADD COLUMN call_price int CHECK (call_price BETWEEN 1000 AND 1000000),
    ADD COLUMN feedback_price int CHECK (feedback_price BETWEEN 1000 AND 1000000),
    ADD COLUMN feedback_answer_limit int NOT NULL DEFAULT 3 CHECK (feedback_answer_limit BETWEEN 1 AND 20);
