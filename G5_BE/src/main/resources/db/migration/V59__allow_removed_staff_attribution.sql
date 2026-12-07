-- Shared records remain usable when the staff account that handled them is deleted.
ALTER TABLE admission_profile_documents ALTER COLUMN submitted_by DROP NOT NULL;
ALTER TABLE asset_maintenance ALTER COLUMN reported_by DROP NOT NULL;
ALTER TABLE asset_maintenance ALTER COLUMN owner_id DROP NOT NULL;
ALTER TABLE consultation_notes ALTER COLUMN actor_id DROP NOT NULL;
ALTER TABLE contract_signing_history ALTER COLUMN actor_id DROP NOT NULL;
ALTER TABLE deposit_refund_requests ALTER COLUMN requested_by DROP NOT NULL;
ALTER TABLE deposit_settlements ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE equipment_incidents ALTER COLUMN reported_by DROP NOT NULL;
ALTER TABLE equipment_requests ALTER COLUMN requested_by DROP NOT NULL;
ALTER TABLE face_samples ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE payment_instructions ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE workflow_files ALTER COLUMN uploaded_by DROP NOT NULL;

ALTER TABLE training_courses DROP CONSTRAINT ck_course_manager;
ALTER TABLE training_classes DROP CONSTRAINT ck_fixed_class_plan;
ALTER TABLE training_classes ADD CONSTRAINT ck_fixed_class_plan CHECK(plan_fixed=FALSE OR
 (plan_year IS NOT NULL AND starts_on IS NOT NULL AND ends_on IS NOT NULL AND EXTRACT(YEAR FROM starts_on)=plan_year
 AND weekdays IS NOT NULL AND start_time IS NOT NULL AND end_time IS NOT NULL AND classroom_id IS NOT NULL
 AND course_id IS NOT NULL));

ALTER TABLE student_payment_submissions DROP CONSTRAINT ck_student_payment_confirmation;
ALTER TABLE student_payment_submissions ADD CONSTRAINT ck_student_payment_confirmation CHECK(
 (status='CONFIRMED' AND transaction_id IS NOT NULL AND reviewed_at IS NOT NULL)
 OR (status<>'CONFIRMED' AND transaction_id IS NULL));
