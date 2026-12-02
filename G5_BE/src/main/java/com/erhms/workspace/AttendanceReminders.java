package com.erhms.workspace;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reminds learners who miss many classes. Attendance does not decide course completion any more; instead, when a
 * learner's absences (status ABSENT in finalized sessions) reach a reminder level, they get one e-mail and one in-app
 * notification for that level. E-mails go through an outbox table so an SMTP failure never blocks the lecturer.
 */
@Service
public class AttendanceReminders {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");
    private static final String DUE = """
            email_status IN ('PENDING','FAILED') AND (email_attempted_at IS NULL OR email_attempted_at<?)
            """;
    private static final String ABSENCES = """
            SELECT COUNT(*) FROM training_attendance a JOIN training_sessions s ON s.id=a.session_id
            WHERE s.class_id=? AND a.student_id=? AND a.status='ABSENT' AND s.attendance_finalized=TRUE
            """;

    private final WorkflowData data;
    private final TransactionTemplate transactions;
    private final JavaMailSender sender;
    private final String from;
    private final int[] levels;

    public AttendanceReminders(WorkflowData data, PlatformTransactionManager manager, JavaMailSender sender,
                               @Value("${app.mail.from:}") String from,
                               @Value("${app.attendance.reminder-absences:3,4,5}") int[] levels) {
        this.data = data;
        this.transactions = new TransactionTemplate(manager);
        this.sender = sender;
        this.from = from.strip();
        this.levels = Arrays.stream(levels).filter(level -> level > 0).sorted().distinct().toArray();
    }

    /** The reminder level reached with this many absences: the highest configured level not above it, or 0. */
    static int level(int[] levels, long absences) {
        int reached = 0;
        for (int level : levels) if (level <= absences) reached = level;
        return reached;
    }

    String levelsText() {
        return Arrays.stream(levels).mapToObj(Integer::toString).collect(Collectors.joining(", "));
    }

    int firstLevel() {
        return levels.length == 0 ? 0 : levels[0];
    }

    /**
     * Called in the lecturer's transaction right after a session's attendance is finalized. Queues a reminder for
     * every learner in the class whose absences just reached a level that has not been reminded yet.
     */
    void queue(UUID classId, UUID sessionId) {
        if (levels.length == 0) return;
        var learners = data.jdbc.queryForList("""
                SELECT e.student_id FROM training_enrollments e WHERE e.class_id=? AND e.status='ACTIVE'
                """, Long.class, classId);
        var session = data.rows("""
                SELECT cl.code,cl.name FROM training_classes cl WHERE cl.id=?
                """, classId);
        String className = session.isEmpty() ? "" : session.get(0).get("code") + " – " + session.get(0).get("name");
        for (long student : learners) {
            long absences = data.count(ABSENCES, classId, student);
            int level = level(levels, absences);
            if (level == 0) continue;
            int inserted = data.jdbc.update("""
                    INSERT INTO attendance_reminders(id,class_id,student_id,absences,session_id)
                    SELECT ?,?,?,?,? WHERE NOT EXISTS(SELECT 1 FROM attendance_reminders r WHERE r.class_id=? AND r.student_id=? AND r.absences=?)
                    """, UUID.randomUUID(), classId, student, level, sessionId, classId, student, level);
            if (inserted == 0) continue;
            data.jdbc.update("INSERT INTO user_notifications(id,recipient_id,title,content,target_screen) VALUES (?,?,?,?,?)",
                    UUID.randomUUID(), student, "Nhắc nhở đi học đầy đủ",
                    "Bạn đã vắng " + absences + " buổi của lớp " + className + ". Hãy sắp xếp đi học đầy đủ các buổi tiếp theo;"
                            + " nếu có lý do, vui lòng báo giảng viên. Trung tâm đã gửi email nhắc nhở cho bạn.",
                    "TimeTable_Student");
        }
    }

    // ------------------------------------------------------------------ e-mail outbox

    public void deliverPending() {
        OffsetDateTime retryBefore = OffsetDateTime.now().minusMinutes(5);
        for (UUID id : data.jdbc.queryForList("SELECT id FROM attendance_reminders WHERE " + DUE + " ORDER BY created_at,id LIMIT 20",
                UUID.class, retryBefore))
            transactions.executeWithoutResult(transaction -> deliver(id, retryBefore));
    }

    private void deliver(UUID id, OffsetDateTime retryBefore) {
        if (data.rows("SELECT id FROM attendance_reminders WHERE id=? AND " + DUE + " FOR UPDATE", id, retryBefore).isEmpty()) return;
        var item = data.one("""
                SELECT r.class_id,r.student_id,r.absences,u.email,u.full_name,cl.code AS class_code,cl.name AS class_name,
                       co.name AS course_name,lecturer.full_name AS lecturer_name,
                       (SELECT center_name FROM system_settings WHERE id=1) AS center_name
                FROM attendance_reminders r JOIN m_user u ON u.user_id=r.student_id
                JOIN training_classes cl ON cl.id=r.class_id LEFT JOIN training_courses co ON co.id=cl.course_id
                LEFT JOIN m_user lecturer ON lecturer.user_id=cl.lecturer_id
                WHERE r.id=?
                """, id);
        UUID classId = UUID.fromString(item.get("classId").toString());
        long student = ((Number) item.get("studentId")).longValue();
        var missed = data.rows("""
                SELECT s.title,s.starts_at FROM training_attendance a JOIN training_sessions s ON s.id=a.session_id
                WHERE s.class_id=? AND a.student_id=? AND a.status='ABSENT' AND s.attendance_finalized=TRUE ORDER BY s.starts_at
                """, classId, student);
        var next = data.rows("""
                SELECT s.title,s.starts_at,COALESCE(room.name,s.room) AS room FROM training_sessions s
                LEFT JOIN m_classroom room ON room.id=s.classroom_id
                WHERE s.class_id=? AND s.starts_at>CURRENT_TIMESTAMP ORDER BY s.starts_at FETCH FIRST 1 ROW ONLY
                """, classId);
        boolean sent = false;
        String email = Objects.toString(item.get("email"), "").strip();
        if (!from.isBlank() && !email.isBlank()) {
            var message = new ReminderMessage();
            message.setFrom(from);
            message.setTo(email);
            message.setSubject("BK-VTCMS - Nhắc nhở đi học đầy đủ - lớp " + item.get("classCode"));
            message.setText(text(item, missed, next));
            try {
                sender.send(message);
                sent = true;
            } catch (MailException ignored) { /* Do not log messages containing learner data. */ }
        }
        data.jdbc.update("UPDATE attendance_reminders SET email_status=?,email_attempted_at=CURRENT_TIMESTAMP,sent_at=? WHERE id=?",
                sent ? "SENT" : "FAILED", sent ? OffsetDateTime.now() : null, id);
    }

    static String text(java.util.Map<String, Object> item, List<java.util.Map<String, Object>> missed, List<java.util.Map<String, Object>> next) {
        String center = Objects.toString(item.get("centerName"), "").isBlank() ? "Trung tâm đào tạo BK-VTCMS" : item.get("centerName").toString();
        StringBuilder text = new StringBuilder();
        text.append("Xin chào ").append(item.get("fullName")).append(",\n\n");
        text.append("Theo dữ liệu điểm danh, bạn đã vắng ").append(missed.size()).append(" buổi của lớp ")
                .append(item.get("classCode")).append(" – ").append(item.get("className"));
        if (item.get("courseName") != null) text.append(" (khóa ").append(item.get("courseName")).append(")");
        text.append(".\n\nCác buổi đã vắng:\n");
        for (var session : missed) text.append(" - ").append(when(session.get("startsAt"))).append(" – ").append(session.get("title")).append('\n');
        if (!next.isEmpty()) {
            var session = next.get(0);
            text.append("\nBuổi học tiếp theo: ").append(when(session.get("startsAt"))).append(" – ").append(session.get("title"));
            if (session.get("room") != null) text.append(" (phòng ").append(session.get("room")).append(")");
            text.append(".\n");
        }
        text.append("\nNghỉ học nhiều buổi sẽ làm bạn hụt kiến thức và kỹ năng thực hành cho các bài kiểm tra. ")
                .append("Trung tâm mong bạn sắp xếp đi học đầy đủ các buổi tiếp theo. Nếu có lý do chính đáng, vui lòng báo ")
                .append(item.get("lecturerName") == null ? "giảng viên" : "giảng viên " + item.get("lecturerName"))
                .append(" hoặc trung tâm.\n\nTrân trọng,\n").append(center);
        return text.toString();
    }

    private static String when(Object instant) {
        return instant == null ? "" : Instant.parse(instant.toString()).atZone(ZONE).format(WHEN);
    }

    private static final class ReminderMessage extends SimpleMailMessage {
        @Override public String toString() { return "AttendanceReminderEmail[REDACTED]"; }
    }

    @Configuration
    @EnableScheduling
    @Profile("!test & !import")
    static class Schedule {
        private final AttendanceReminders reminders;
        Schedule(AttendanceReminders reminders) { this.reminders = reminders; }

        @Scheduled(initialDelay = 15_000, fixedDelay = 30_000)
        void sendQueuedEmails() { reminders.deliverPending(); }
    }
}
