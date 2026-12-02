-- Face recognition attendance.
-- A face sample is a 128-value descriptor computed in the browser (face-api.js), stored as 512 bytes
-- (float32, big-endian), plus a small JPEG crop so staff can review what was registered.
-- No face data or attendance records are seeded.
CREATE TABLE face_samples (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES m_user(user_id),
    descriptor BYTEA NOT NULL,
    photo BYTEA NOT NULL,
    source VARCHAR(20) NOT NULL CHECK (source IN ('UPLOAD', 'CAMERA')),
    detection_score NUMERIC(5,4) CHECK (detection_score IS NULL OR (detection_score >= 0 AND detection_score <= 1)),
    created_by BIGINT NOT NULL REFERENCES m_user(user_id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_face_samples_user ON face_samples(user_id, created_at);

-- How and when a learner was recorded. Existing rows keep NULL (recorded before this feature).
ALTER TABLE training_attendance ADD COLUMN checked_in_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE training_attendance ADD COLUMN check_in_method VARCHAR(20);
ALTER TABLE training_attendance ADD COLUMN face_distance NUMERIC(6,4);
ALTER TABLE training_attendance ADD CONSTRAINT ck_attendance_check_in_method
    CHECK (check_in_method IS NULL OR check_in_method IN ('FACE', 'MANUAL'));

INSERT INTO m_function(function_code,screen_code,name,path,sort_order)
VALUES ('FaceEnrollment','FaceEnrollment','Đăng ký khuôn mặt','/screens/FaceEnrollment',312);
INSERT INTO role_function(role_id,function_code) VALUES (1,'FaceEnrollment');
INSERT INTO role_function(role_id,function_code) VALUES (2,'FaceEnrollment');
INSERT INTO role_function(role_id,function_code) VALUES (6,'FaceEnrollment');

INSERT INTO m_function(function_code,screen_code,name,path,sort_order)
VALUES ('FaceAttendance','FaceAttendance','Điểm danh khuôn mặt','/screens/FaceAttendance',313);
INSERT INTO role_function(role_id,function_code) VALUES (2,'FaceAttendance');

INSERT INTO m_function(function_code,screen_code,name,path,sort_order)
VALUES ('AttendanceReport','AttendanceReport','Thống kê chuyên cần','/screens/AttendanceReport',314);
INSERT INTO role_function(role_id,function_code) VALUES (2,'AttendanceReport');
INSERT INTO role_function(role_id,function_code) VALUES (6,'AttendanceReport');

UPDATE permission_revision SET version=version+1 WHERE id=1;
