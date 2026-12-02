-- A learner now completes a course only when everything is finished, not just the grades: the course time is over,
-- the passing result is confirmed, every borrowed device is back and the learner's money is settled (tuition paid,
-- equipment compensation paid or approved for deduction from the deposit). The moment is recorded here and the
-- certificate is issued then. Refunding the rest of the deposit is the centre's duty and only holds back closing
-- the record.
ALTER TABLE training_enrollments ADD COLUMN course_completed_at TIMESTAMP WITH TIME ZONE;

-- Learners who already received a certificate, or whose record was closed as completed, keep their completion.
UPDATE training_enrollments e
SET course_completed_at = COALESCE(e.academic_completed_at, e.closed_at, CURRENT_TIMESTAMP)
WHERE EXISTS (SELECT 1 FROM training_certificates c WHERE c.enrollment_id = e.id)
   OR (e.closed_at IS NOT NULL AND e.closure_outcome = 'COMPLETED');

CREATE INDEX idx_enrollment_course_completion ON training_enrollments(course_completed_at);

-- E-mails to learners: the accountant's settlement of their equipment compensation and their course completion.
-- The text is written when the event happens; a background job sends the rows and retries failures, so a broken
-- SMTP server never blocks the accountant or the manager. One e-mail per event (kind + reference).
CREATE TABLE student_mail_outbox (
    id UUID PRIMARY KEY,
    recipient_id BIGINT NOT NULL REFERENCES m_user(user_id),
    kind VARCHAR(30) NOT NULL CHECK (kind IN ('EQUIPMENT_SETTLED', 'COURSE_COMPLETED')),
    reference_id UUID NOT NULL,
    subject VARCHAR(200) NOT NULL,
    body VARCHAR(4000) NOT NULL,
    status VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempted_at TIMESTAMP WITH TIME ZONE,
    sent_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_student_mail_event UNIQUE (kind, reference_id)
);
CREATE INDEX idx_student_mail_outbox_queue ON student_mail_outbox(status, created_at);
CREATE INDEX idx_student_mail_outbox_recipient ON student_mail_outbox(recipient_id);
