ALTER TABLE equipment_requests ADD COLUMN previous_loan_id UUID REFERENCES equipment_loans(id);
CREATE INDEX idx_equipment_requests_previous_loan ON equipment_requests(previous_loan_id);
ALTER TABLE equipment_loans ADD COLUMN return_outcome VARCHAR(24)
    CHECK (return_outcome IN ('LOST_EQUIPMENT','DAMAGED_EQUIPMENT'));
ALTER TABLE equipment_incidents ADD COLUMN replacement_request_id UUID UNIQUE REFERENCES equipment_requests(id);
ALTER TABLE equipment_incidents ADD COLUMN student_email_status VARCHAR(16)
    CHECK (student_email_status IN ('PENDING','FAILED','SENT'));
ALTER TABLE equipment_incidents ADD COLUMN student_email_attempted_at TIMESTAMP WITH TIME ZONE;
CREATE INDEX idx_equipment_incident_email_queue ON equipment_incidents(student_email_status,student_email_attempted_at);
