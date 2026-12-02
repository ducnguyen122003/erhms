-- Keep the existing course IDs and update the names used for current training operations.
UPDATE training_courses
SET name = 'Sửa chữa Điện tử',
    profession = CASE WHEN profession = name THEN 'Sửa chữa Điện tử' ELSE profession END,
    objectives = REPLACE(objectives, name, 'Sửa chữa Điện tử')
WHERE name = 'Sửa chữa Điện tử - Điện gia dụng';

UPDATE training_courses
SET name = 'Sửa chữa Điện lạnh & Inverter',
    profession = CASE WHEN profession = name THEN 'Sửa chữa Điện lạnh & Inverter' ELSE profession END,
    objectives = REPLACE(objectives, name, 'Sửa chữa Điện lạnh & Inverter')
WHERE name = 'Sửa chữa Điện lạnh, Điện gia dụng & Inverter';

ALTER TABLE consultation_registrations DROP CONSTRAINT ck_admission_enrollment_course;

UPDATE consultation_registrations SET enrollment_course = 'Sửa chữa Điện tử'
WHERE enrollment_course = 'Sửa chữa Điện tử - Điện gia dụng';
UPDATE consultation_registrations SET enrollment_course = 'Sửa chữa Điện lạnh & Inverter'
WHERE enrollment_course = 'Sửa chữa Điện lạnh, Điện gia dụng & Inverter';

ALTER TABLE consultation_registrations ADD CONSTRAINT ck_admission_enrollment_course CHECK (
    enrollment_course IS NULL OR enrollment_course IN (
        'Sửa chữa máy tính Laptop chuyên nghiệp', 'Sửa chữa máy tính PC & máy in',
        'Sửa chữa Điện tử', 'Sửa chữa Điện lạnh & Inverter'
    )
);

UPDATE consultation_registrations SET program_name = 'Sửa chữa Điện tử'
WHERE LOWER(TRIM(program_name)) = LOWER('Sửa chữa Điện tử - Điện gia dụng');
UPDATE consultation_registrations SET program_name = 'Sửa chữa Điện lạnh & Inverter'
WHERE LOWER(TRIM(program_name)) = LOWER('Sửa chữa Điện lạnh, Điện gia dụng & Inverter');

UPDATE training_classes SET name = 'Sửa chữa Điện tử' WHERE name = 'Sửa chữa Điện tử - Điện gia dụng';
UPDATE training_classes SET name = 'Sửa chữa Điện lạnh & Inverter' WHERE name = 'Sửa chữa Điện lạnh, Điện gia dụng & Inverter';

UPDATE training_sessions SET title = REPLACE(title, 'Sửa chữa Điện tử - Điện gia dụng', 'Sửa chữa Điện tử')
WHERE title LIKE 'Buổi % - Sửa chữa Điện tử - Điện gia dụng';
UPDATE training_sessions SET title = REPLACE(title, 'Sửa chữa Điện lạnh, Điện gia dụng & Inverter', 'Sửa chữa Điện lạnh & Inverter')
WHERE title LIKE 'Buổi % - Sửa chữa Điện lạnh, Điện gia dụng & Inverter';

-- Issued contract documents and certificate snapshots retain the names recorded at issue time.
UPDATE training_contracts SET registered_course_name = CASE registered_course_name
    WHEN 'Sửa chữa Điện tử - Điện gia dụng' THEN 'Sửa chữa Điện tử'
    WHEN 'Sửa chữa Điện lạnh, Điện gia dụng & Inverter' THEN 'Sửa chữa Điện lạnh & Inverter'
END
WHERE status = 'DRAFT' AND signature_sent_at IS NULL AND signature_submitted_at IS NULL
  AND signature_approved_at IS NULL AND print_file_id IS NULL AND signed_scan_file_id IS NULL
  AND signed_on IS NULL AND handed_over_at IS NULL AND COALESCE(TRIM(signature_evidence),'') = ''
  AND registered_course_name IN ('Sửa chữa Điện tử - Điện gia dụng','Sửa chữa Điện lạnh, Điện gia dụng & Inverter');
