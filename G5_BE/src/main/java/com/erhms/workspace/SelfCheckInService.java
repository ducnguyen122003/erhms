package com.erhms.workspace;

import com.erhms.user.entity.User;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.*;

/**
 * Learner self check-in. Each class session gets a random 6-character code that is valid only on the session's day;
 * the lecturer shows it in class. A learner enters it on their own account and must then pass a face check against
 * their own registered samples, so neither a leaked code nor someone else's face is enough on its own.
 */
@Service
public class SelfCheckInService {
    static final ZoneId ZONE = AttendanceDay.ZONE;
    /** No 0/O, 1/I/L: easy to read aloud and to type on a phone. */
    static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int CODE_LENGTH = 6;
    static final int OPENS_BEFORE_MINUTES = 30;
    static final int WRONG_CODE_LIMIT = 5;
    static final int FACE_MISMATCH_LIMIT = 8;
    static final int LIMIT_WINDOW_MINUTES = 10;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    final WorkflowData d;
    final FaceRecognitionService faces;

    public SelfCheckInService(WorkflowData d, FaceRecognitionService faces) {
        this.d = d;
        this.faces = faces;
    }

    static String randomCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return code.toString();
    }

    private static OffsetDateTime instant(Object value) {
        return Instant.parse(value.toString()).atZone(ZONE).toOffsetDateTime();
    }

    /** The scheduled start day bounds the 30-minute early window and the session end. */
    static String window(OffsetDateTime startsAt, OffsetDateTime endsAt, OffsetDateTime now) {
        if (now.isBefore(opensAt(startsAt))) return "NOT_YET";
        var nextDay = startsAt.atZoneSameInstant(ZONE).toLocalDate().plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
        return !now.isBefore(nextDay) || now.isAfter(endsAt) ? "ENDED" : "OPEN";
    }

    private static OffsetDateTime opensAt(OffsetDateTime startsAt) {
        var midnight = startsAt.atZoneSameInstant(ZONE).toLocalDate().atStartOfDay(ZONE).toOffsetDateTime();
        var opens = startsAt.minusMinutes(OPENS_BEFORE_MINUTES);
        return opens.isBefore(midnight) ? midnight : opens;
    }

    private static OffsetDateTime closesAt(OffsetDateTime startsAt, OffsetDateTime endsAt) {
        var midnight = startsAt.atZoneSameInstant(ZONE).toLocalDate().plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
        return endsAt.isAfter(midnight) ? midnight : endsAt;
    }

    private static String windowMessage(String state, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        return switch (state) {
            case "NOT_YET" -> "Chưa đến giờ điểm danh. Buổi học mở điểm danh từ " + opensAt(startsAt).format(TIME) + ".";
            case "ENDED" -> "Đã hết giờ tự điểm danh. Hãy liên hệ giảng viên.";
            default -> "Đang mở điểm danh đến " + closesAt(startsAt, endsAt).format(TIME) + ".";
        };
    }

    // ----------------------------------------------------------------- lecturer

    /** The current code with live counts; never creates one (polled by the lecturer's screen). */
    @Transactional(readOnly = true)
    public Map<String, Object> code(String sessionId, User u) {
        role(u, "LECTURER");
        return codeView(d.record("sessions", sessionId, u));
    }

    /** Shows today's code, creating it on first use; {@code regenerate} replaces a code that has been shared too widely. */
    @Transactional
    public Map<String, Object> ensureCode(String sessionId, User u, boolean regenerate) {
        role(u, "LECTURER");
        d.record("sessions", sessionId, u);
        UUID key = uuid(sessionId);
        d.one("SELECT id FROM training_sessions WHERE id=? FOR UPDATE", key);
        var session = d.record("sessions", sessionId, u);
        LocalDate today = LocalDate.now(ZONE);
        if (unavailable(session, today) == null) {
            var existing = d.rows("SELECT valid_on FROM session_check_in_codes WHERE session_id=?", key);
            boolean current = !existing.isEmpty() && today.toString().equals(String.valueOf(existing.get(0).get("validOn")));
            if (!current || regenerate) {
                String code = uniqueCode(today);
                OffsetDateTime now = OffsetDateTime.now(ZONE);
                if (existing.isEmpty()) {
                    d.jdbc.update("INSERT INTO session_check_in_codes(session_id,code,valid_on,created_by,created_at) VALUES (?,?,?,?,?)",
                            key, code, today, u.id, now);
                } else {
                    d.jdbc.update("UPDATE session_check_in_codes SET code=?,valid_on=?,created_by=?,created_at=? WHERE session_id=?",
                            code, today, u.id, now, key);
                }
            }
        }
        var result = codeView(session);
        if (regenerate && Boolean.TRUE.equals(result.get("available"))) result.put("notice", "Đã đổi mã điểm danh. Mã cũ không còn dùng được.");
        return result;
    }

    private String uniqueCode(LocalDate day) {
        for (int attempt = 0; attempt < 20; attempt++) {
            String code = randomCode();
            if (d.count("SELECT COUNT(*) FROM session_check_in_codes WHERE code=? AND valid_on=?", code, day) == 0) return code;
        }
        throw conflict("Không tạo được mã điểm danh mới. Hãy thử lại.");
    }

    /** Why a session cannot have a code today, or null when it can. */
    private String unavailable(Map<String, Object> session, LocalDate today) {
        LocalDate day = instant(session.get("startsAt")).toLocalDate();
        if (Boolean.TRUE.equals(session.get("attendanceFinalized"))) return "Buổi học đã chốt điểm danh nên không còn mã điểm danh.";
        if ("CANCELLED".equals(d.one("SELECT status FROM training_classes WHERE id=?", uuid(session.get("classId").toString())).get("status"))) {
            return "Lớp học đã hủy.";
        }
        if (!day.equals(today)) {
            return "Mã điểm danh chỉ có trong ngày diễn ra buổi học (" + day.format(DAY) + ").";
        }
        return null;
    }

    private Map<String, Object> codeView(Map<String, Object> session) {
        UUID key = uuid(session.get("id").toString());
        OffsetDateTime startsAt = instant(session.get("startsAt")), endsAt = instant(session.get("endsAt"));
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        String reason = unavailable(session, now.toLocalDate());
        var stored = d.rows("SELECT code,valid_on,created_at FROM session_check_in_codes WHERE session_id=?", key);
        boolean usable = reason == null && !stored.isEmpty() && now.toLocalDate().toString().equals(String.valueOf(stored.get(0).get("validOn")));
        var counts = d.one("""
                SELECT COUNT(*) AS total,
                       COUNT(CASE WHEN a.status IN ('PRESENT','LATE') THEN 1 END) AS attended,
                       COUNT(CASE WHEN a.status IN ('PRESENT','LATE') AND a.check_in_method='SELF' THEN 1 END) AS self_checked
                FROM training_enrollments e LEFT JOIN training_attendance a ON a.student_id=e.student_id AND a.session_id=?
                WHERE e.class_id=? AND e.status='ACTIVE'
                """, key, uuid(session.get("classId").toString()));
        String state = window(startsAt, endsAt, now);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("sessionId", key.toString());
        view.put("available", usable);
        view.put("code", usable ? stored.get(0).get("code") : null);
        view.put("generatedAt", usable ? stored.get(0).get("createdAt") : null);
        view.put("state", usable ? state : "UNAVAILABLE");
        view.put("message", reason != null ? reason : usable ? windowMessage(state, startsAt, endsAt) : "Chưa tạo mã điểm danh cho hôm nay.");
        view.put("opensAt", opensAt(startsAt).toInstant().toString());
        view.put("closesAt", closesAt(startsAt, endsAt).toInstant().toString());
        view.put("lateAfter", startsAt.plusMinutes(FaceRecognitionService.DEFAULT_LATE_AFTER_MINUTES).toInstant().toString());
        view.put("counts", counts);
        view.put("sessionVersion", d.one("SELECT version FROM training_sessions WHERE id=?", key).get("version"));
        return view;
    }

    // ----------------------------------------------------------------- learner

    @Transactional(readOnly = true)
    public Map<String, Object> overview(User u) {
        role(u, "STUDENT");
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        LocalDate today = now.toLocalDate();
        var sessions = d.rows("SELECT s.id,s.title,s.starts_at,s.ends_at,s.attendance_finalized,COALESCE(room.name,s.room) AS room,"
                        + "cl.code AS class_code,cl.name AS class_name,lect.full_name AS lecturer_name,a.status,a.checked_in_at,a.check_in_method "
                        + "FROM training_sessions s JOIN training_classes cl ON cl.id=s.class_id "
                        + "JOIN training_enrollments e ON e.class_id=cl.id AND e.student_id=? AND e.status='ACTIVE' "
                        + "LEFT JOIN m_classroom room ON room.id=s.classroom_id LEFT JOIN m_user lect ON lect.user_id=cl.lecturer_id "
                        + "LEFT JOIN training_attendance a ON a.session_id=s.id AND a.student_id=? "
                        + "WHERE cl.status<>'CANCELLED' AND s.starts_at>=? AND s.starts_at<? ORDER BY s.starts_at,s.id",
                u.id, u.id, today.atStartOfDay(ZONE).toOffsetDateTime(), today.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime());
        for (var session : sessions) session.put("window", window(instant(session.get("startsAt")), instant(session.get("endsAt")), now));
        long samples = d.count("SELECT COUNT(*) FROM face_samples WHERE user_id=?", u.id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("today", today.toString());
        result.put("sessions", sessions);
        result.put("hasFace", samples > 0);
        result.put("faceSamples", samples);
        result.put("codeLength", CODE_LENGTH);
        return result;
    }

    /** Step 1: the code identifies today's session of one of the learner's classes. */
    @Transactional
    public Map<String, Object> verify(Map<String, Object> p, User u) {
        role(u, "STUDENT");
        d.one("SELECT user_id FROM m_user WHERE user_id=? FOR UPDATE", u.id);
        String code = normalize(p);
        guard(u.id);
        var session = findSession(code, u.id);
        if (session == null) return wrongCode(u.id);
        Map<String, Object> result = learnerView(session, u.id);
        String state = (String) result.get("state");
        result.put("outcome", state.equals("OPEN") ? "OK" : state);
        return result;
    }

    /** Step 2: the face must belong to the signed-in learner (the best match in the whole class, within the threshold). */
    @Transactional
    public Map<String, Object> checkIn(Map<String, Object> p, User u) {
        role(u, "STUDENT");
        d.one("SELECT user_id FROM m_user WHERE user_id=? FOR UPDATE", u.id);
        String code = normalize(p);
        float[] probe = FaceDescriptors.parse(p.get("descriptor"), "descriptor");
        guard(u.id);
        var session = findSession(code, u.id);
        if (session == null) return wrongCode(u.id);
        UUID key = uuid(session.get("id").toString());
        d.one("SELECT id FROM training_sessions WHERE id=? FOR UPDATE", key);
        var current = findSession(code, u.id);
        if (current == null || !Objects.equals(session.get("id"), current.get("id"))) return wrongCode(u.id);
        session = current;
        Map<String, Object> view = learnerView(session, u.id);
        if (!"OPEN".equals(view.get("state"))) {
            view.put("outcome", view.get("state"));
            return view;
        }
        var candidates = faces.samplesByStudent("SELECT f.user_id,f.descriptor FROM face_samples f "
                + "JOIN training_enrollments e ON e.student_id=f.user_id WHERE e.class_id=? AND e.status='ACTIVE'",
                uuid(session.get("classId").toString()));
        var own = candidates.get(u.id);
        if (own == null) {
            view.put("outcome", "NO_FACE");
            view.put("message", "Bạn chưa đăng ký khuôn mặt. Hãy nhờ giảng viên hoặc quản lý học viên đăng ký trước khi điểm danh.");
            return view;
        }
        var match = faces.match(probe, candidates);
        if (match.kind() != FaceDescriptors.Match.Kind.MATCH || !u.id.equals(match.studentId())) {
            log(u.id, key, "FACE_MISMATCH", FaceDescriptors.nearest(probe, own));
            long left = Math.max(0, FACE_MISMATCH_LIMIT - failures(u.id, "FACE_MISMATCH"));
            view.put("outcome", "FACE_MISMATCH");
            view.put("remainingAttempts", left);
            view.put("message", "Khuôn mặt không khớp với tài khoản của bạn. Hãy nhìn thẳng vào camera ở nơi đủ sáng rồi thử lại"
                    + (left > 0 ? " (còn " + left + " lần)." : "."));
            return view;
        }
        String outcome = faces.record(key, u.id, instant(session.get("startsAt")),
                FaceRecognitionService.DEFAULT_LATE_AFTER_MINUTES, match.distance(), "SELF");
        log(u.id, key, outcome, match.distance());
        Map<String, Object> result = learnerView(session, u.id);
        result.put("outcome", outcome);
        result.put("similarity", FaceDescriptors.similarity(match.distance()));
        return result;
    }

    static String normalize(Map<String, Object> p) {
        String raw = text(p, "code", 40, true).toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (raw.length() != CODE_LENGTH) throw invalid("code", "Mã điểm danh gồm " + CODE_LENGTH + " ký tự chữ và số.");
        return raw;
    }

    private Map<String, Object> findSession(String code, long student) {
        LocalDate today = LocalDate.now(ZONE);
        var found = d.rows("SELECT s.id,s.title,s.starts_at,s.ends_at,s.class_id,cl.code AS class_code,cl.name AS class_name,"
                + "COALESCE(room.name,s.room) AS room,lect.full_name AS lecturer_name "
                + "FROM session_check_in_codes c JOIN training_sessions s ON s.id=c.session_id JOIN training_classes cl ON cl.id=s.class_id "
                + "JOIN training_enrollments e ON e.class_id=cl.id AND e.student_id=? AND e.status='ACTIVE' "
                + "LEFT JOIN m_classroom room ON room.id=s.classroom_id LEFT JOIN m_user lect ON lect.user_id=cl.lecturer_id "
                + "WHERE c.code=? AND c.valid_on=? AND s.starts_at>=? AND s.starts_at<? "
                + "AND s.attendance_finalized=FALSE AND cl.status<>'CANCELLED'",
                student, code, today, today.atStartOfDay(ZONE).toOffsetDateTime(), today.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime());
        return found.isEmpty() ? null : found.get(0);
    }

    private Map<String, Object> learnerView(Map<String, Object> session, long student) {
        OffsetDateTime startsAt = instant(session.get("startsAt")), endsAt = instant(session.get("endsAt"));
        String state = window(startsAt, endsAt, OffsetDateTime.now(ZONE));
        var attendance = d.rows("SELECT status,checked_in_at,check_in_method FROM training_attendance WHERE session_id=? AND student_id=?",
                uuid(session.get("id").toString()), student);
        Map<String, Object> view = new LinkedHashMap<>();
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String field : List.of("id", "title", "classCode", "className", "startsAt", "endsAt", "room", "lecturerName")) summary.put(field, session.get(field));
        view.put("session", summary);
        view.put("attendance", attendance.isEmpty() ? null : attendance.get(0));
        view.put("state", state);
        view.put("message", windowMessage(state, startsAt, endsAt));
        view.put("hasFace", d.count("SELECT COUNT(*) FROM face_samples WHERE user_id=?", student) > 0);
        view.put("lateAfter", startsAt.plusMinutes(FaceRecognitionService.DEFAULT_LATE_AFTER_MINUTES).toInstant().toString());
        return view;
    }

    private Map<String, Object> wrongCode(long student) {
        log(student, null, "WRONG_CODE", null);
        long left = Math.max(0, WRONG_CODE_LIMIT - failures(student, "WRONG_CODE"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("outcome", "WRONG_CODE");
        result.put("remainingAttempts", left);
        result.put("message", "Mã điểm danh không đúng, đã hết hạn hoặc không thuộc lớp của bạn"
                + (left > 0 ? " (còn " + left + " lần thử)." : "."));
        return result;
    }

    private void log(long student, UUID session, String outcome, Double distance) {
        BigDecimal rounded = distance == null || !Double.isFinite(distance) ? null : BigDecimal.valueOf(distance).setScale(4, RoundingMode.HALF_UP);
        d.jdbc.update("INSERT INTO self_check_in_attempts(id,student_id,session_id,outcome,face_distance,created_at) VALUES (?,?,?,?,?,?)",
                UUID.randomUUID(), student, session, outcome, rounded, OffsetDateTime.now(ZONE));
    }

    private long failures(long student, String outcome) {
        return d.count("SELECT COUNT(*) FROM self_check_in_attempts WHERE student_id=? AND outcome=? AND created_at>=?",
                student, outcome, OffsetDateTime.now(ZONE).minusMinutes(LIMIT_WINDOW_MINUTES));
    }

    /** Wrong codes and face mismatches are limited per learner in a sliding window, which makes guessing codes useless. */
    private void guard(long student) {
        OffsetDateTime now = OffsetDateTime.now(ZONE), since = now.minusMinutes(LIMIT_WINDOW_MINUTES);
        var groups = d.rows("SELECT outcome,COUNT(*) AS attempts,MIN(created_at) AS first_at FROM self_check_in_attempts "
                + "WHERE student_id=? AND created_at>=? AND outcome IN ('WRONG_CODE','FACE_MISMATCH') GROUP BY outcome", student, since);
        for (var group : groups) {
            long attempts = ((Number) group.get("attempts")).longValue();
            int limit = "WRONG_CODE".equals(group.get("outcome")) ? WRONG_CODE_LIMIT : FACE_MISMATCH_LIMIT;
            if (attempts < limit) continue;
            long seconds = Math.max(60, Duration.between(now, instant(group.get("firstAt")).plusMinutes(LIMIT_WINDOW_MINUTES)).toSeconds());
            String what = "WRONG_CODE".equals(group.get("outcome")) ? "nhập sai mã" : "quét khuôn mặt không khớp";
            throw new WorkflowException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
                    "Bạn đã " + what + " quá nhiều lần. Hãy thử lại sau " + ((seconds + 59) / 60) + " phút hoặc liên hệ giảng viên.", Map.of());
        }
    }
}
