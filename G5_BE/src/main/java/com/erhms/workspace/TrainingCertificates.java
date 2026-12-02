package com.erhms.workspace;

import com.erhms.user.StudentCode;
import com.erhms.user.entity.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.*;

/**
 * Course completion certificates. A learner receives one per enrollment when the course is completed (see
 * {@link CourseCompletion}: course time over, passing result confirmed, devices returned, money settled); failed or
 * withdrawn enrollments never get one. The printed details are copied at issue time, and a
 * random verification code lets anyone holding the certificate check it on the public verification page.
 */
@Service
public class TrainingCertificates {
    static final String SCREEN = "StudentCertificates";
    static final String VERIFY_PATH = "/public/CertificateVerify/";
    static final int CODE_LENGTH = 12;
    static final String SIGNER_TITLE = "Quản lý đào tạo";
    static final String DEFAULT_CENTER = "Trung tâm đào tạo BK-VTCMS";
    /** Enrollments closed as COMPLETED before the completion time was recorded also count as completed. */
    static final String COMPLETED_SQL = "(e.course_completed_at IS NOT NULL OR (e.closed_at IS NOT NULL AND e.closure_outcome='COMPLETED'))";
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String DETAIL = """
            SELECT id,certificate_number,verification_code,student_name,student_code,date_of_birth,course_name,duration_months,
                   class_code,class_name,lecturer_name,signer_name,signer_title,center_name,attended_sessions,total_sessions,
                   attendance_percent,final_score,total_score,classification,completed_on,issued_at
            FROM training_certificates""";

    final WorkflowData d;
    final TrainingWorkflows training;
    final CourseCompletion completion;

    public TrainingCertificates(WorkflowData d, TrainingWorkflows training, CourseCompletion completion) {
        this.d = d;
        this.training = training;
        this.completion = completion;
    }

    // ------------------------------------------------------------------ issuing

    /**
     * Issues the certificate of a completed enrollment unless it already has one, and returns its id (null when the
     * enrollment is not completed). The caller must hold the enrollment's row lock so two requests cannot both issue.
     * Static so the closure workflow can call it without a circular bean dependency.
     */
    static UUID issue(WorkflowData d, UUID enrollmentId, Map<String, Object> details) {
        var existing = d.rows("SELECT id FROM training_certificates WHERE enrollment_id=?", enrollmentId);
        if (!existing.isEmpty()) return UUID.fromString(existing.get(0).get("id").toString());
        var found = d.rows("""
                SELECT e.student_id,e.course_completed_at,e.closed_at,u.full_name,p.date_of_birth,%s AS student_code,
                       COALESCE(co.name,cl.name) AS course_name,co.duration_months,cl.code AS class_code,cl.name AS class_name,
                       lecturer.full_name AS lecturer_name,manager.full_name AS manager_name
                FROM training_enrollments e
                JOIN m_user u ON u.user_id=e.student_id
                LEFT JOIN student_profiles p ON p.user_id=e.student_id
                JOIN training_classes cl ON cl.id=e.class_id
                LEFT JOIN training_courses co ON co.id=cl.course_id
                LEFT JOIN m_user lecturer ON lecturer.user_id=cl.lecturer_id
                LEFT JOIN m_user manager ON manager.user_id=COALESCE(cl.manager_id,co.manager_id)
                WHERE e.id=? AND %s
                """.formatted(StudentCode.sql("e.student_id"), COMPLETED_SQL), enrollmentId);
        if (found.isEmpty()) return null;
        var e = found.get(0);
        Object completedAt = e.get("courseCompletedAt") != null ? e.get("courseCompletedAt") : e.get("closedAt");
        LocalDate completedOn = completedAt == null ? LocalDate.now(ZONE) : Instant.parse(completedAt.toString()).atZone(ZONE).toLocalDate();
        BigDecimal total = decimal(details.get("totalScore"));
        UUID id = UUID.randomUUID();
        d.jdbc.update("""
                INSERT INTO training_certificates(id,enrollment_id,student_id,certificate_number,verification_code,student_name,student_code,
                    date_of_birth,course_name,duration_months,class_code,class_name,lecturer_name,signer_name,signer_title,center_name,
                    attended_sessions,total_sessions,attendance_percent,final_score,total_score,classification,completed_on)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, enrollmentId, e.get("studentId"), nextNumber(d, completedOn.getYear()), nextCode(d), e.get("fullName"),
                e.get("studentCode"), e.get("dateOfBirth") == null ? null : LocalDate.parse(e.get("dateOfBirth").toString()),
                e.get("courseName"), e.get("durationMonths"), e.get("classCode"), e.get("className"), e.get("lecturerName"),
                e.get("managerName"), SIGNER_TITLE, centerName(d), details.get("attendedSessions"), details.get("totalSessions"),
                details.get("attendancePercent"), details.get("finalScore"), total, classification(total), completedOn);
        return id;
    }

    /** Vocational ranking of the weighted total score for learners who passed. */
    static String classification(BigDecimal total) {
        if (total == null) return null;
        if (total.compareTo(BigDecimal.valueOf(9)) >= 0) return "Xuất sắc";
        if (total.compareTo(BigDecimal.valueOf(8)) >= 0) return "Giỏi";
        if (total.compareTo(BigDecimal.valueOf(7)) >= 0) return "Khá";
        if (total.compareTo(BigDecimal.valueOf(6)) >= 0) return "Trung bình khá";
        return "Trung bình";
    }

    static String randomCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) code.append(SelfCheckInService.ALPHABET.charAt(RANDOM.nextInt(SelfCheckInService.ALPHABET.length())));
        return code.toString();
    }

    private static String nextCode(WorkflowData d) {
        String code;
        do code = randomCode(); while (d.count("SELECT COUNT(*) FROM training_certificates WHERE verification_code=?", code) > 0);
        return code;
    }

    private static String nextNumber(WorkflowData d, int year) {
        String number;
        do number = String.format(Locale.ROOT, "BKV-%d-%05d", year, d.count("SELECT nextval('training_certificate_seq')"));
        while (d.count("SELECT COUNT(*) FROM training_certificates WHERE certificate_number=?", number) > 0);
        return number;
    }

    static String centerName(WorkflowData d) {
        var settings = d.rows("SELECT center_name FROM system_settings WHERE id=1");
        String name = settings.isEmpty() ? "" : Objects.toString(settings.get(0).get("centerName"), "").strip();
        return name.isEmpty() ? DEFAULT_CENTER : name;
    }

    private static BigDecimal decimal(Object value) {
        return value == null ? null : new BigDecimal(value.toString());
    }

    /** Issues certificates for completions confirmed before this feature existed (or by any other path). */
    private void issueCompleted(long studentId) {
        var pending = d.rows("SELECT e.id,e.class_id,e.student_id FROM training_enrollments e WHERE e.student_id=? AND " + COMPLETED_SQL
                + " AND NOT EXISTS(SELECT 1 FROM training_certificates c WHERE c.enrollment_id=e.id)", studentId);
        for (var enrollment : pending) {
            UUID id = UUID.fromString(enrollment.get("id").toString());
            d.one("SELECT id FROM training_enrollments WHERE id=? FOR UPDATE", id);
            issue(d, id, training.academicDetails(enrollment));
        }
    }

    // ------------------------------------------------------------------ learner views

    /** The learner's courses with their certificate, or why there is none yet. Issues any certificate still missing. */
    @Transactional
    public Map<String, Object> overview(User u) {
        role(u, "STUDENT");
        issueCompleted(u.id);
        return courses(u);
    }

    /** Same list without issuing; used by the generic read-only screen endpoint. */
    @Transactional(readOnly = true)
    public Map<String, Object> courses(User u) {
        role(u, "STUDENT");
        var rows = d.rows("""
                SELECT e.id,e.class_id,e.student_id,e.contract_id,e.status,e.academic_completed_at,e.academic_failed_at,e.course_completed_at,
                       e.closed_at,e.closure_outcome,
                       COALESCE(co.name,cl.name) AS course_name,co.duration_months,cl.code AS class_code,cl.name AS class_name,
                       (SELECT MIN(se.starts_at) FROM training_sessions se WHERE se.class_id=cl.id) AS starts_at,
                       (SELECT MAX(se.ends_at) FROM training_sessions se WHERE se.class_id=cl.id) AS ends_at,
                       c.id AS certificate_id,c.certificate_number,c.classification,c.total_score,c.completed_on
                FROM training_enrollments e
                JOIN training_classes cl ON cl.id=e.class_id
                LEFT JOIN training_courses co ON co.id=cl.course_id
                LEFT JOIN training_certificates c ON c.enrollment_id=e.id
                WHERE e.student_id=?
                ORDER BY CASE WHEN c.id IS NULL THEN 1 ELSE 0 END,COALESCE(c.completed_on,CAST(e.created_at AS DATE)) DESC,e.id
                """, u.id);
        List<Map<String, Object>> items = new ArrayList<>();
        int issued = 0;
        for (var row : rows) {
            String state = state(row);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("enrollmentId", row.get("id"));
            item.put("courseName", row.get("courseName"));
            item.put("classCode", row.get("classCode"));
            item.put("className", row.get("className"));
            item.put("durationMonths", row.get("durationMonths"));
            item.put("startsAt", row.get("startsAt"));
            item.put("endsAt", row.get("endsAt"));
            item.put("state", state);
            if ("ISSUED".equals(state)) {
                issued++;
                Map<String, Object> certificate = new LinkedHashMap<>();
                certificate.put("id", row.get("certificateId"));
                certificate.put("number", row.get("certificateNumber"));
                certificate.put("classification", row.get("classification"));
                certificate.put("totalScore", rounded(row.get("totalScore")));
                certificate.put("completedOn", row.get("completedOn"));
                item.put("certificate", certificate);
            } else if (List.of("IN_PROGRESS", "AWAITING", "FAILED").contains(state)) {
                var details = training.academicDetails(row);
                item.put("progress", progress(details));
                if (!"FAILED".equals(state)) {
                    var conditions = completion.conditions(row, details);
                    item.put("completion", conditions);
                    if ("IN_PROGRESS".equals(state) && Boolean.TRUE.equals(conditions.get("academicPassed"))) item.put("state", "AWAITING");
                }
            }
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", items.size());
        result.put("issued", issued);
        result.put("items", items);
        return result;
    }

    private static String state(Map<String, Object> row) {
        if (row.get("certificateId") != null) return "ISSUED";
        if (row.get("academicFailedAt") != null || "FAILED".equals(row.get("closureOutcome"))) return "FAILED";
        if ("WITHDRAWN".equals(row.get("status")) || "WITHDRAWN".equals(row.get("closureOutcome"))) return "WITHDRAWN";
        if (row.get("courseCompletedAt") != null || "COMPLETED".equals(row.get("closureOutcome"))) return "PENDING_ISSUE";
        // Passed, still returning equipment, settling money or waiting for the course end date.
        if (row.get("academicCompletedAt") != null) return "AWAITING";
        return "IN_PROGRESS";
    }

    private static Map<String, Object> progress(Map<String, Object> details) {
        Map<String, Object> progress = new LinkedHashMap<>();
        for (String key : List.of("attendedSessions", "totalSessions", "attendancePercent", "finalScore", "totalScore",
                "absentSessions", "finalPass", "totalPass")) progress.put(key, details.get(key));
        return progress;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> certificate(String id, User u) {
        role(u, "STUDENT");
        var found = d.rows(DETAIL + " WHERE id=? AND student_id=?", uuid(id), u.id);
        if (found.isEmpty()) throw missing();
        var certificate = found.get(0);
        certificate.put("verifyPath", VERIFY_PATH + certificate.get("verificationCode"));
        certificate.put("totalScore", rounded(certificate.get("totalScore")));
        return certificate;
    }

    // ------------------------------------------------------------------ public verification

    /** Public check of a certificate by its verification code; shows only what is printed on the certificate. */
    @Transactional(readOnly = true)
    public Map<String, Object> verify(String code) {
        String normalized = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
        if (normalized.length() != CODE_LENGTH || !normalized.chars().allMatch(ch -> SelfCheckInService.ALPHABET.indexOf(ch) >= 0)) throw missing();
        var found = d.rows("""
                SELECT certificate_number,student_name,course_name,duration_months,classification,completed_on,issued_at,center_name
                FROM training_certificates WHERE verification_code=?
                """, normalized);
        if (found.isEmpty()) throw missing();
        var certificate = found.get(0);
        certificate.put("valid", true);
        return certificate;
    }

    private static BigDecimal rounded(Object value) {
        return value == null ? null : new BigDecimal(value.toString()).setScale(2, RoundingMode.HALF_UP);
    }
}
