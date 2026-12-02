-- Learner self check-in with a daily session code.
-- The lecturer's attendance screen shows a random 6-character code for each session, valid only on the
-- session's day. Learners enter it on their own account and must pass a face check against their own samples.
CREATE TABLE session_check_in_codes (
    session_id UUID PRIMARY KEY REFERENCES training_sessions(id),
    code VARCHAR(6) NOT NULL,
    valid_on DATE NOT NULL,
    created_by BIGINT NOT NULL REFERENCES m_user(user_id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_check_in_code_day UNIQUE (code, valid_on)
);

-- Failed attempts limit code guessing and repeated face mismatches; successful ones keep a trail.
CREATE TABLE self_check_in_attempts (
    id UUID PRIMARY KEY,
    student_id BIGINT NOT NULL REFERENCES m_user(user_id),
    session_id UUID REFERENCES training_sessions(id),
    outcome VARCHAR(20) NOT NULL CHECK (outcome IN ('WRONG_CODE', 'FACE_MISMATCH', 'CHECKED_IN', 'ALREADY')),
    face_distance NUMERIC(6,4),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_self_check_in_attempts_student ON self_check_in_attempts(student_id, created_at);

ALTER TABLE training_attendance DROP CONSTRAINT ck_attendance_check_in_method;
ALTER TABLE training_attendance ADD CONSTRAINT ck_attendance_check_in_method
    CHECK (check_in_method IS NULL OR check_in_method IN ('FACE', 'SELF', 'MANUAL'));

INSERT INTO m_function(function_code,screen_code,name,path,sort_order)
VALUES ('StudentCheckIn','StudentCheckIn','Điểm danh bằng mã','/screens/StudentCheckIn',315);
INSERT INTO role_function(role_id,function_code) VALUES (3,'StudentCheckIn');

UPDATE permission_revision SET version=version+1 WHERE id=1;
