-- Attendance no longer blocks course completion (the 80% rule is gone). Instead, when a learner's absences in a
-- class reach a reminder level (3, 4 and 5 by default, see app.attendance.reminder-absences), they get one
-- reminder e-mail and an in-app notification for that level. Rows are an outbox: a background job sends them
-- and retries failures, so a broken SMTP server never blocks the lecturer from finalizing attendance.
CREATE TABLE attendance_reminders (
    id UUID PRIMARY KEY,
    class_id UUID NOT NULL REFERENCES training_classes(id),
    student_id BIGINT NOT NULL REFERENCES m_user(user_id),
    absences INTEGER NOT NULL CHECK (absences > 0),
    session_id UUID REFERENCES training_sessions(id),
    email_status VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (email_status IN ('PENDING', 'SENT', 'FAILED')),
    email_attempted_at TIMESTAMP WITH TIME ZONE,
    sent_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_attendance_reminder_level UNIQUE (class_id, student_id, absences)
);
CREATE INDEX idx_attendance_reminders_outbox ON attendance_reminders(email_status, created_at);
CREATE INDEX idx_attendance_reminders_student ON attendance_reminders(student_id, class_id);
