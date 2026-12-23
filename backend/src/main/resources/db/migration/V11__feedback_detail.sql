ALTER TABLE analyses
    ADD COLUMN start_shoulder_tilt numeric(5,2),
    ADD COLUMN start_pelvis_tilt numeric(5,2),
    ADD COLUMN depths jsonb,
    ADD COLUMN feedback_detail jsonb,
    ADD COLUMN feedback_model varchar(50),
    ADD COLUMN feedback_prompt_version varchar(20),
    ADD CONSTRAINT analyses_start_tilt_check CHECK ((start_shoulder_tilt IS NULL) = (start_pelvis_tilt IS NULL));
