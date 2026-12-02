-- =============================================================================
-- DỮ LIỆU DEMO: điểm danh bằng khuôn mặt (tùy chọn, KHÔNG phải migration)
--
-- Chạy trên database PostgreSQL mà backend đang dùng (ví dụ: erhms) SAU KHI backend
-- bản mới đã khởi động ít nhất một lần (Flyway đã áp dụng V40).
--
-- Script tạo / cập nhật:
--   * Tài khoản giảng viên  gv.demo@erhms.local
--   * 5 tài khoản học viên  sv1.demo@erhms.local … sv5.demo@erhms.local
--     (đổi tên 5 thành viên ở mảng "members" bên dưới trước khi chạy)
--   * Lớp DEMO-FACE đang học, do giảng viên demo phụ trách, 5 học viên đã ghi danh
--   * 5 buổi học: buổi 1–4 đã qua (đã chốt), buổi 5 là BUỔI CUỐI, bắt đầu đúng lúc chạy script
--   * (Tùy chọn) điểm danh mẫu cho 4 buổi đã qua để màn "Thống kê chuyên cần" có số liệu.
--     Sau khi quét khuôn mặt và chốt buổi 5, thống kê chính là kết quả chuyên cần cuối môn.
--
-- Mật khẩu của mọi tài khoản demo: Demo@123456
-- Chạy lại an toàn: không tạo trùng lớp/buổi/ghi danh, chỉ cập nhật tên học viên demo.
-- Ảnh khuôn mặt KHÔNG nằm trong script: đăng ký qua màn "Đăng ký khuôn mặt" trên web.
-- =============================================================================
DO $demo$
DECLARE
    members CONSTANT TEXT[] := ARRAY['Thành viên 1', 'Thành viên 2', 'Thành viên 3', 'Thành viên 4', 'Thành viên 5'];
    with_history CONSTANT BOOLEAN := TRUE; -- FALSE: không tạo điểm danh mẫu cho 4 buổi đã qua
    history CONSTANT TEXT[] := ARRAY[       -- trạng thái 4 buổi đã qua của từng thành viên
        'PRESENT,PRESENT,PRESENT,PRESENT',
        'PRESENT,LATE,PRESENT,ABSENT',
        'ABSENT,PRESENT,EXCUSED,PRESENT',
        'PRESENT,PRESENT,LATE,PRESENT',
        'PRESENT,ABSENT,ABSENT,ABSENT'];
    titles CONSTANT TEXT[] := ARRAY['Buổi 1: Nhập môn', 'Buổi 2: Lý thuyết', 'Buổi 3: Thực hành',
        'Buổi 4: Ôn tập', 'Buổi 5: Kiểm tra cuối môn'];
    demo_hash CONSTANT TEXT := '$2a$10$6aYqwiwi52/f6G7yzarsjOrPkcRdMNrbeYkWjqp87CgSGBlqx2Odq'; -- Demo@123456
    demo_class CONSTANT UUID := 'de3f0000-0000-4000-8000-000000000001';
    lecturer BIGINT;
    student BIGINT;
    starts TIMESTAMP WITH TIME ZONE;
    statuses TEXT[];
    i INT;
    j INT;
BEGIN
    INSERT INTO m_user(email, password_hash, full_name, role_id)
    VALUES ('gv.demo@erhms.local', demo_hash, 'Giảng viên Demo', 2)
    ON CONFLICT (email) DO NOTHING;
    SELECT user_id INTO lecturer FROM m_user WHERE email = 'gv.demo@erhms.local' AND role_id = 2;
    IF lecturer IS NULL THEN
        RAISE EXCEPTION 'gv.demo@erhms.local đã tồn tại nhưng không phải tài khoản giảng viên';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM training_classes WHERE id = demo_class) THEN
        INSERT INTO training_classes(id, code, name, lecturer_id, manager_id, status, capacity, starts_on, ends_on, total_sessions)
        VALUES (demo_class, 'DEMO-FACE', 'Lớp demo điểm danh khuôn mặt', lecturer,
                (SELECT user_id FROM m_user WHERE role_id = 6 AND account_enabled ORDER BY user_id LIMIT 1),
                'ACTIVE', 20, CURRENT_DATE - 9, CURRENT_DATE, 5);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM training_sessions WHERE class_id = demo_class) THEN
        FOR i IN 1..5 LOOP
            -- Buổi 1–4: 8, 6, 4, 2 ngày trước; buổi 5 (buổi cuối): bắt đầu 5 phút trước.
            starts := date_trunc('minute', now()) + (i - 5) * INTERVAL '2 days'
                      - CASE WHEN i = 5 THEN INTERVAL '5 minutes' ELSE INTERVAL '0' END;
            INSERT INTO training_sessions(id, class_id, title, starts_at, ends_at, attendance_finalized)
            VALUES (('de3f0000-0000-4000-8000-1000000000' || lpad(i::TEXT, 2, '0'))::UUID, demo_class,
                    titles[i], starts, starts + INTERVAL '2 hours', i < 5);
        END LOOP;
    END IF;

    FOR i IN 1..5 LOOP
        INSERT INTO m_user(email, password_hash, full_name, role_id)
        VALUES ('sv' || i || '.demo@erhms.local', demo_hash, members[i], 3)
        ON CONFLICT (email) DO UPDATE SET full_name = EXCLUDED.full_name WHERE m_user.role_id = 3;
        SELECT user_id INTO student FROM m_user WHERE email = 'sv' || i || '.demo@erhms.local' AND role_id = 3;
        IF student IS NULL THEN
            RAISE EXCEPTION 'sv%.demo@erhms.local đã tồn tại nhưng không phải tài khoản học viên', i;
        END IF;
        INSERT INTO training_enrollments(id, class_id, student_id, status)
        VALUES (md5(random()::TEXT || clock_timestamp()::TEXT)::UUID, demo_class, student, 'ACTIVE')
        ON CONFLICT (class_id, student_id) DO NOTHING;
        IF with_history THEN
            statuses := string_to_array(history[i], ',');
            FOR j IN 1..4 LOOP
                INSERT INTO training_attendance(id, session_id, student_id, status, check_in_method)
                VALUES (md5(random()::TEXT || clock_timestamp()::TEXT)::UUID,
                        ('de3f0000-0000-4000-8000-1000000000' || lpad(j::TEXT, 2, '0'))::UUID, student, statuses[j], 'MANUAL')
                ON CONFLICT (session_id, student_id) DO NOTHING;
            END LOOP;
        END IF;
    END LOOP;
    RAISE NOTICE 'Đã chuẩn bị lớp DEMO-FACE. Đăng nhập gv.demo@erhms.local / Demo@123456 để đăng ký khuôn mặt và điểm danh.';
END
$demo$;

-- Trước giờ demo, nếu "Buổi 5" đã quá giờ (bị tính đi muộn): bỏ dấu -- ở các dòng dưới và chạy
-- để dời buổi 5 về thời điểm hiện tại. Không xóa dữ liệu điểm danh đã có.
-- UPDATE training_sessions
-- SET starts_at = now() - INTERVAL '5 minutes', ends_at = now() + INTERVAL '2 hours', attendance_finalized = FALSE
-- WHERE id = 'de3f0000-0000-4000-8000-100000000005';
-- UPDATE training_classes SET ends_on = GREATEST(ends_on, CURRENT_DATE)
-- WHERE id = 'de3f0000-0000-4000-8000-000000000001';
