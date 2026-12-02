-- Course completion certificates.
-- One certificate per enrollment, issued when the Manager confirms that the learner completed the course
-- (attended at least 80% of sessions, final test above 4 and weighted total above 5). Learners who fail
-- or withdraw never receive one. Printed details are a snapshot taken at issue time, so later edits to a
-- name or course do not silently change a certificate that was already handed out.
CREATE SEQUENCE training_certificate_seq START WITH 1 INCREMENT BY 1;

CREATE TABLE training_certificates (
    id UUID PRIMARY KEY,
    enrollment_id UUID NOT NULL UNIQUE REFERENCES training_enrollments(id),
    student_id BIGINT NOT NULL REFERENCES m_user(user_id),
    certificate_number VARCHAR(30) NOT NULL UNIQUE,
    verification_code VARCHAR(12) NOT NULL UNIQUE,
    student_name VARCHAR(120) NOT NULL,
    student_code VARCHAR(40),
    date_of_birth DATE,
    course_name VARCHAR(160) NOT NULL,
    duration_months INTEGER,
    class_code VARCHAR(80),
    class_name VARCHAR(160),
    lecturer_name VARCHAR(120),
    signer_name VARCHAR(120),
    signer_title VARCHAR(120) NOT NULL,
    center_name VARCHAR(160) NOT NULL,
    attended_sessions INTEGER,
    total_sessions INTEGER,
    attendance_percent NUMERIC(5,2),
    final_score NUMERIC(5,2),
    total_score NUMERIC(7,4),
    classification VARCHAR(40),
    completed_on DATE NOT NULL,
    issued_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_training_certificates_student ON training_certificates(student_id);

INSERT INTO m_function(function_code,screen_code,name,path,sort_order)
VALUES ('StudentCertificates','StudentCertificates','Chứng chỉ','/screens/StudentCertificates',165);
INSERT INTO role_function(role_id,function_code) VALUES (3,'StudentCertificates');

UPDATE permission_revision SET version=version+1 WHERE id=1;
