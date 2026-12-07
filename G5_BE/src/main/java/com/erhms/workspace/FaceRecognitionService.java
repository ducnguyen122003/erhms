package com.erhms.workspace;

import com.erhms.user.StudentCode;
import com.erhms.user.entity.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.*;

/**
 * Face registration and face check-in for class sessions.
 * The browser only computes descriptors; scoping, matching and attendance writes happen here.
 */
@Service
public class FaceRecognitionService {
    static final ZoneId ZONE = AttendanceDay.ZONE;
    static final int PAGE_SIZE = 25;
    static final int DEFAULT_LATE_AFTER_MINUTES = 15;
    /** The five angles of a camera registration, in capture order. */
    static final List<String> POSES = List.of("FRONT", "LEFT", "RIGHT", "UP", "DOWN");
    /** Every angle of one registration must be this close to its frontal photo (same person). */
    static final double SAME_PERSON = 0.6;

    final WorkflowData d;
    final double matchThreshold;
    final double ambiguityMargin;

    public FaceRecognitionService(WorkflowData d,
                                  @Value("${app.face.match-threshold:0.5}") double matchThreshold,
                                  @Value("${app.face.ambiguity-margin:0.04}") double ambiguityMargin) {
        if (!(matchThreshold >= 0.3 && matchThreshold <= 0.7)) throw new IllegalArgumentException("app.face.match-threshold must be between 0.3 and 0.7");
        if (!(ambiguityMargin >= 0 && ambiguityMargin <= 0.2)) throw new IllegalArgumentException("app.face.ambiguity-margin must be between 0 and 0.2");
        this.d = d;
        this.matchThreshold = matchThreshold;
        this.ambiguityMargin = ambiguityMargin;
    }

    static String sampleCount(String studentId) {
        return "(SELECT COUNT(*) FROM face_samples fs WHERE fs.user_id=" + studentId + ")";
    }

    /** The learner's picture: the frontal photo when there is one, otherwise the newest sample. */
    static String latestSample(String studentId) {
        return "(SELECT fs.id FROM face_samples fs WHERE fs.user_id=" + studentId
                + " ORDER BY CASE WHEN fs.pose='FRONT' THEN 0 ELSE 1 END,fs.created_at DESC,fs.id FETCH FIRST 1 ROW ONLY)";
    }

    private static String like(String q) {
        return "%" + q.strip().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    // ----------------------------------------------------------------- registration

    @Transactional(readOnly = true)
    public Map<String, Object> students(User u, String q, String status, String classId, int page) {
        role(u, "HR");
        if (q.length() > 200 || page < 0 || page > 100_000 || !Set.of("", "REGISTERED", "MISSING").contains(status)) {
            throw invalid("filter", "Bộ lọc không hợp lệ.");
        }
        var classes = d.rows("SELECT cl.id,cl.code,cl.name FROM training_classes cl WHERE cl.status<>'CANCELLED'"
                + " ORDER BY cl.starts_on DESC NULLS LAST,cl.code,cl.id");
        StringBuilder where = new StringBuilder(" FROM m_user u WHERE u.role_id=3");
        List<Object> args = new ArrayList<>();
        if (!classId.isBlank()) {
            UUID selected = uuid(classId);
            if (classes.stream().noneMatch(entry -> selected.toString().equals(entry.get("id")))) throw missing();
            where.append(" AND EXISTS(SELECT 1 FROM training_enrollments fe WHERE fe.student_id=u.user_id AND fe.class_id=?"
                    + " AND fe.status IN ('PENDING','ACTIVE','COMPLETED'))");
            args.add(selected);
        }
        if (!q.isBlank()) {
            where.append(" AND LOWER(").append(StudentCode.sql("u.user_id"))
                    .append("||' '||u.full_name||' '||u.email) LIKE ? ESCAPE '!'");
            args.add(like(q));
        }
        String registered = " AND EXISTS(SELECT 1 FROM face_samples rf WHERE rf.user_id=u.user_id)";
        String missing = " AND NOT EXISTS(SELECT 1 FROM face_samples rf WHERE rf.user_id=u.user_id)";
        long all = d.count("SELECT COUNT(*)" + where, args.toArray());
        long withFace = d.count("SELECT COUNT(*)" + where + registered, args.toArray());
        long samples = d.count("SELECT COUNT(*) FROM face_samples s WHERE s.user_id IN (SELECT u.user_id" + where + ")", args.toArray());
        String filtered = where + (status.equals("REGISTERED") ? registered : status.equals("MISSING") ? missing : "");
        long total = status.equals("REGISTERED") ? withFace : status.equals("MISSING") ? all - withFace : all;
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(PAGE_SIZE);
        pageArgs.add(page * PAGE_SIZE);
        var items = d.rows("SELECT u.user_id AS id," + StudentCode.sql("u.user_id") + " AS student_code,u.full_name,u.email,"
                + "u.account_enabled,u.account_locked," + sampleCount("u.user_id") + " AS sample_count,"
                + "(SELECT MAX(fs.created_at) FROM face_samples fs WHERE fs.user_id=u.user_id) AS last_sample_at,"
                + latestSample("u.user_id") + " AS photo_id"
                + filtered + " ORDER BY u.full_name,u.user_id LIMIT ? OFFSET ?", pageArgs.toArray());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("classes", classes);
        result.put("stats", List.of(
                Map.of("label", "Học viên trong phạm vi", "value", all),
                Map.of("label", "Đã đăng ký khuôn mặt", "value", withFace),
                Map.of("label", "Chưa đăng ký", "value", all - withFace),
                Map.of("label", "Tổng số mẫu đã lưu", "value", samples)));
        result.put("total", total);
        result.put("page", page);
        result.put("size", PAGE_SIZE);
        result.put("totalPages", (total + PAGE_SIZE - 1) / PAGE_SIZE);
        result.put("canWrite", true);
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> student(String id, User u) {
        role(u, "HR");
        long student = numericId(id);
        var record = d.one("SELECT u.user_id AS id," + StudentCode.sql("u.user_id") + " AS student_code,u.full_name,u.email,u.phone,"
                + "u.account_enabled,u.account_locked FROM m_user u WHERE u.user_id=? AND u.role_id=3", student);
        var samples = d.rows("SELECT f.id,f.source,f.pose,f.detection_score,f.created_at,c.full_name AS created_by_name "
                + "FROM face_samples f LEFT JOIN m_user c ON c.user_id=f.created_by WHERE f.user_id=? "
                + "ORDER BY CASE f.pose WHEN 'FRONT' THEN 0 WHEN 'LEFT' THEN 1 WHEN 'RIGHT' THEN 2 WHEN 'UP' THEN 3 WHEN 'DOWN' THEN 4 ELSE 5 END,"
                + "f.created_at DESC,f.id", student);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("record", record);
        result.put("samples", samples);
        result.put("classes", d.rows("SELECT cl.id,cl.code,cl.name,e.status FROM training_enrollments e "
                + "JOIN training_classes cl ON cl.id=e.class_id WHERE e.student_id=? ORDER BY e.created_at DESC,cl.code", student));
        // Shown before the face is saved: the class the learner joins automatically afterwards.
        result.put("plannedClass", samples.isEmpty() ? PreferredClassEnrollment.planned(d, student) : null);
        result.put("poses", POSES);
        result.put("maxSamples", POSES.size());
        result.put("canWrite", samples.isEmpty());
        return result;
    }

    void requireAdmissionStudent(UUID admissionId, String id, User actor) {
        long student = numericId(id);
        if (d.count("""
                SELECT COUNT(*) FROM consultation_followups f
                JOIN consultation_registrations r ON r.id=f.consultation_id
                WHERE r.id=? AND r.intake_source='ADMISSION' AND (f.assigned_to=? OR f.assigned_to IS NULL)
                    AND f.status='PROFILE_CREATED' AND f.profile_student_id=?
                """, admissionId, actor.id, student) == 0) throw missing();
    }

    /**
     * Saves the one registration of a learner: either the five camera angles of the guided capture or a single
     * uploaded portrait. All angles must show the same person, and none may match another learner's face.
     */
    @Transactional
    public Map<String, Object> addSamples(String id, Map<String, Object> p, User u) {
        role(u, "HR");
        long student = numericId(id);
        var items = items(p, "samples", POSES.size());
        if (items.isEmpty()) throw invalid("samples", "Chưa có ảnh khuôn mặt nào để lưu.");
        // Serialize duplicate checks even when concurrent registrations target different student accounts.
        d.one("SELECT version FROM permission_revision WHERE id=1 FOR UPDATE");
        d.one("SELECT user_id FROM m_user WHERE user_id=? AND role_id=3 FOR UPDATE", student);
        if (d.count("SELECT COUNT(*) FROM face_samples WHERE user_id=?", student) > 0) {
            throw conflict("Tài khoản học viên đã đăng ký khuôn mặt. Mỗi tài khoản chỉ được đăng ký một lần.");
        }
        String source = choice(items.get(0), "source", "UPLOAD", "CAMERA");
        List<String> poses = new ArrayList<>();
        List<float[]> descriptors = new ArrayList<>();
        List<byte[]> photos = new ArrayList<>();
        List<BigDecimal> scores = new ArrayList<>();
        for (var item : items) {
            if (!source.equals(choice(item, "source", "UPLOAD", "CAMERA"))) throw invalid("samples", "Một lần đăng ký chỉ dùng một nguồn ảnh.");
            String pose = item.get("pose") == null && source.equals("UPLOAD") ? "FRONT" : choice(item, "pose", POSES.toArray(String[]::new));
            if (poses.contains(pose)) throw invalid("samples", "Mỗi góc khuôn mặt chỉ được chụp một lần.");
            poses.add(pose);
            descriptors.add(FaceDescriptors.parse(item.get("descriptor"), "samples"));
            photos.add(FaceDescriptors.photo(item.get("photo"), "samples"));
            scores.add(score(item.get("score")));
        }
        if (source.equals("UPLOAD") && !poses.equals(List.of("FRONT"))) {
            throw invalid("samples", "Tải lên đúng một ảnh chân dung nhìn thẳng.");
        }
        if (source.equals("CAMERA") && !poses.containsAll(POSES)) {
            throw invalid("samples", "Cần chụp đủ 5 góc: nhìn thẳng, quay trái, quay phải, ngẩng lên và cúi xuống.");
        }
        float[] front = descriptors.get(poses.indexOf("FRONT"));
        for (float[] descriptor : descriptors) {
            if (FaceDescriptors.distance(front, descriptor) > SAME_PERSON) {
                throw invalid("samples", "Các góc chụp không cùng một khuôn mặt. Hãy chụp lại, chỉ để học viên cần đăng ký trước camera.");
            }
        }
        for (var other : samplesByStudent("SELECT user_id,descriptor FROM face_samples").values()) {
            for (float[] descriptor : descriptors) {
                if (FaceDescriptors.nearest(descriptor, other) <= matchThreshold) {
                    throw conflict("Khuôn mặt đã được đăng ký cho một tài khoản học viên khác.");
                }
            }
        }
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        for (int index = 0; index < poses.size(); index++) {
            d.jdbc.update("INSERT INTO face_samples(id,user_id,descriptor,photo,source,pose,detection_score,created_by,created_at) VALUES (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(), student, FaceDescriptors.encode(descriptors.get(index)), photos.get(index), source, poses.get(index),
                    scores.get(index), u.id, now);
        }
        // Account and face are both ready now: place the learner in the class chosen at the document appointment.
        String placement = PreferredClassEnrollment.enroll(d, student, u);
        var result = student(id, u);
        result.put("notice", (source.equals("CAMERA") ? "Đã đăng ký khuôn mặt 5 góc cho học viên." : "Đã đăng ký khuôn mặt cho học viên.") + placement);
        return result;
    }

    private static BigDecimal score(Object raw) {
        if (raw == null) return null;
        if (!(raw instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0 || number.doubleValue() > 1) {
            throw invalid("samples", "Ảnh khuôn mặt có điểm nhận diện không hợp lệ.");
        }
        return BigDecimal.valueOf(number.doubleValue()).setScale(4, RoundingMode.HALF_UP);
    }

    @Transactional(readOnly = true)
    public byte[] photo(String sampleId, User u) {
        role(u, "HR", "LECTURER");
        String sql = "SELECT f.photo FROM face_samples f JOIN m_user s ON s.user_id=f.user_id WHERE f.id=? AND s.role_id=3";
        if (u.hasRole("LECTURER")) {
            sql += " AND EXISTS (SELECT 1 FROM training_enrollments e JOIN training_classes cl ON cl.id=e.class_id"
                    + " WHERE e.student_id=f.user_id AND " + classScope(u, "cl") + ")";
        }
        var found = d.jdbc.query(sql, (rs, row) -> rs.getBytes(1), uuid(sampleId));
        if (found.isEmpty()) throw missing();
        return found.get(0);
    }

    // ----------------------------------------------------------------- check-in

    @Transactional(readOnly = true)
    public Map<String, Object> sessions(User u, String day) {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate selected = day.isBlank() ? today : date(Map.of("date", day), "date", true);
        if (selected.getYear() < 1000 || selected.getYear() > 9998) throw invalid("date", "Ngày học không hợp lệ.");
        var items = d.rows("SELECT s.id,s.title,s.starts_at,s.ends_at,s.attendance_finalized,COALESCE(room.name,s.room) AS room,"
                        + "cl.id AS class_id,cl.code AS class_code,cl.name AS class_name,"
                        + "(SELECT COUNT(*) FROM training_enrollments e WHERE e.class_id=cl.id AND e.status='ACTIVE') AS student_count,"
                        + "(SELECT COUNT(*) FROM training_attendance a WHERE a.session_id=s.id AND a.status IN ('PRESENT','LATE')) AS attended_count "
                        + "FROM training_sessions s JOIN training_classes cl ON cl.id=s.class_id "
                        + "LEFT JOIN m_classroom room ON room.id=s.classroom_id "
                        + "WHERE cl.status<>'CANCELLED' AND " + classScope(u, "cl") + " AND s.starts_at>=? AND s.starts_at<? "
                        + "ORDER BY s.starts_at,cl.code,s.id",
                selected.atStartOfDay(ZONE).toOffsetDateTime(), selected.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime());
        return Map.of("date", selected.toString(), "today", today.toString(), "items", items);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> session(String id, User u) {
        var session = d.record("sessions", id, u);
        UUID key = uuid(id), classId = uuid(session.get("classId").toString());
        String classStatus = Objects.toString(d.one("SELECT status FROM training_classes WHERE id=?", classId).get("status"), "");
        String restriction = "CANCELLED".equals(classStatus) ? "Lớp học đã hủy, không thể điểm danh."
                : AttendanceDay.restriction(session);
        var roster = roster(key, classId, u);
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String field : List.of("id", "title", "classId", "classCode", "className", "startsAt", "endsAt", "room", "lecturerName", "attendanceFinalized")) {
            summary.put(field, session.get(field));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("session", summary);
        result.put("students", roster);
        result.put("counts", counts(roster));
        result.put("canWrite", u.hasRole("LECTURER") && restriction == null);
        result.put("attendanceRestriction", restriction);
        result.put("lateAfterMinutes", DEFAULT_LATE_AFTER_MINUTES);
        result.put("serverTime", Instant.now().toString());
        return result;
    }

    private List<Map<String, Object>> roster(UUID sessionId, UUID classId, User u) {
        return d.rows("SELECT e.student_id," + StudentCode.sql("e.student_id") + " AS student_code,u.full_name AS student_name,"
                + "a.status,a.checked_in_at,a.check_in_method," + sampleCount("e.student_id") + " AS face_samples,"
                + latestSample("e.student_id") + " AS photo_id "
                + "FROM training_enrollments e JOIN m_user u ON u.user_id=e.student_id JOIN training_classes cl ON cl.id=e.class_id "
                + "LEFT JOIN training_attendance a ON a.student_id=e.student_id AND a.session_id=? "
                + "WHERE e.class_id=? AND e.status='ACTIVE' AND " + learnerClassScope(u, "cl", "e.student_id", "e.contract_id")
                + " ORDER BY u.full_name,e.student_id", sessionId, classId);
    }

    static Map<String, Object> counts(List<Map<String, Object>> roster) {
        long present = 0, late = 0, excused = 0, absent = 0, registered = 0;
        for (var row : roster) {
            switch (Objects.toString(row.get("status"), "")) {
                case "PRESENT" -> present++;
                case "LATE" -> late++;
                case "EXCUSED" -> excused++;
                case "ABSENT" -> absent++;
                default -> { }
            }
            if (((Number) row.get("faceSamples")).longValue() > 0) registered++;
        }
        long total = roster.size();
        return Map.of("total", total, "present", present, "late", late, "excused", excused, "absent", absent,
                "pending", total - present - late - excused - absent, "registered", registered);
    }

    @Transactional
    public Map<String, Object> checkIn(String id, Map<String, Object> p, User u) {
        role(u, "LECTURER");
        d.record("sessions", id, u);
        UUID key = uuid(id);
        d.one("SELECT id FROM training_sessions WHERE id=? FOR UPDATE", key);
        var current = d.one("SELECT s.attendance_finalized,s.starts_at,s.class_id,cl.status AS class_status "
                + "FROM training_sessions s JOIN training_classes cl ON cl.id=s.class_id WHERE s.id=?", key);
        if ("CANCELLED".equals(current.get("classStatus"))) throw conflict("Lớp học đã hủy, không thể điểm danh.");
        String restriction = AttendanceDay.restriction(current);
        if (restriction != null) throw conflict(restriction);
        float[] probe = FaceDescriptors.parse(p.get("descriptor"), "descriptor");
        Integer lateAfter = lateAfterMinutes(p);
        UUID classId = uuid(current.get("classId").toString());

        var candidates = samplesByStudent("SELECT f.user_id,f.descriptor FROM face_samples f "
                + "JOIN training_enrollments e ON e.student_id=f.user_id JOIN training_classes cl ON cl.id=e.class_id "
                + "WHERE e.class_id=? AND e.status='ACTIVE' AND " + learnerClassScope(u, "cl", "e.student_id", "e.contract_id"), classId);
        var match = match(probe, candidates);
        String outcome = match.kind().name();
        if (match.kind() == FaceDescriptors.Match.Kind.MATCH) {
            OffsetDateTime startsAt = Instant.parse(current.get("startsAt").toString()).atZone(ZONE).toOffsetDateTime();
            outcome = record(key, match.studentId(), startsAt, lateAfter, match.distance(), "FACE");
        }

        var roster = roster(key, classId, u);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("outcome", outcome);
        result.put("distance", Double.isFinite(match.distance()) ? BigDecimal.valueOf(match.distance()).setScale(3, RoundingMode.HALF_UP) : null);
        result.put("similarity", FaceDescriptors.similarity(match.distance()));
        if (match.studentId() != null) {
            roster.stream().filter(row -> match.studentId().equals(((Number) row.get("studentId")).longValue()))
                    .findFirst().ifPresent(row -> result.put("student", row));
        }
        result.put("students", roster);
        result.put("counts", counts(roster));
        return result;
    }

    /**
     * Matches with the configured threshold and margin. Other beans must call this method rather than read the
     * fields: they receive a transactional proxy whose own fields are never initialised.
     */
    FaceDescriptors.Match match(float[] probe, Map<Long, List<float[]>> candidates) {
        return FaceDescriptors.match(probe, candidates, matchThreshold, ambiguityMargin);
    }

    /**
     * Records a face-verified check-in once. Returns ALREADY when the learner is already present or late; an earlier
     * absent/excused mark is replaced because the learner did arrive. Caller holds the session row lock.
     */
    String record(UUID session, long student, OffsetDateTime startsAt, Integer lateAfter, double distance, String method) {
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        String restriction = AttendanceDay.restriction(startsAt.toInstant(), now.toLocalDate());
        if (restriction != null) throw conflict(restriction);
        var existing = d.rows("SELECT status FROM training_attendance WHERE session_id=? AND student_id=?", session, student);
        String previous = existing.isEmpty() ? "" : Objects.toString(existing.get(0).get("status"), "");
        if (previous.equals("PRESENT") || previous.equals("LATE")) return "ALREADY";
        String status = lateAfter != null && now.isAfter(startsAt.plusMinutes(lateAfter)) ? "LATE" : "PRESENT";
        BigDecimal rounded = BigDecimal.valueOf(distance).setScale(4, RoundingMode.HALF_UP);
        int updated = d.jdbc.update("UPDATE training_attendance SET status=?,checked_in_at=?,check_in_method=?,face_distance=?,"
                + "version=version+1 WHERE session_id=? AND student_id=?", status, now, method, rounded, session, student);
        if (updated == 0) {
            d.jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status,checked_in_at,check_in_method,face_distance) "
                    + "VALUES (?,?,?,?,?,?,?)", UUID.randomUUID(), session, student, status, now, method, rounded);
        }
        // A manual attendance form opened before this check-in must reload instead of overwriting it.
        d.jdbc.update("UPDATE training_sessions SET version=version+1 WHERE id=?", session);
        return "CHECKED_IN";
    }

    /** Missing: the default grace period. Explicit null: never record lateness. */
    static Integer lateAfterMinutes(Map<String, Object> p) {
        if (!p.containsKey("lateAfterMinutes")) return DEFAULT_LATE_AFTER_MINUTES;
        if (p.get("lateAfterMinutes") == null) return null;
        return (int) number(p, "lateAfterMinutes", 0, 240);
    }

    Map<Long, List<float[]>> samplesByStudent(String sql, Object... args) {
        Map<Long, List<float[]>> samples = new LinkedHashMap<>();
        d.jdbc.query(sql, (RowCallbackHandler) rs -> samples.computeIfAbsent(rs.getLong(1), key -> new ArrayList<>())
                .add(FaceDescriptors.decode(rs.getBytes(2))), args);
        return samples;
    }
}
