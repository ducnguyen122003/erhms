package com.erhms.workspace;

import com.erhms.user.entity.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.*;

/**
 * Course completion. A learner completes a course only when everything is finished:
 * <ol>
 *  <li>the published grades meet both thresholds: final test above 4 and weighted total of at least 5;</li>
 *  <li>every device borrowed for the course has been returned;</li>
 * </ol>
 * Completion is recognised automatically as soon as the last condition is met. The periodic check also picks up
 * eligible records from earlier workflows. The certificate is issued then and the learner is told in
 * the app and by e-mail.
 */
@Service
public class CourseCompletion {
    private static final Logger log = LoggerFactory.getLogger(CourseCompletion.class);
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String DONE = "  ✓ ";

    final WorkflowData d;
    final TrainingWorkflows training;
    final StudentMailOutbox mail;
    final TransactionTemplate transactions;
    private final TransactionTemplate afterCommitTransactions;
    final String loginUrl;

    public CourseCompletion(WorkflowData d, TrainingWorkflows training, StudentMailOutbox mail, PlatformTransactionManager manager,
                            @Value("${app.student-accounts.login-url:http://localhost:8082/login}") String loginUrl) {
        this.d = d;
        this.training = training;
        this.mail = mail;
        this.transactions = new TransactionTemplate(manager);
        this.afterCommitTransactions = new TransactionTemplate(manager);
        this.afterCommitTransactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.loginUrl = loginUrl.strip();
    }

    /** A completion that has just been recognised. */
    record Completed(UUID enrollmentId, UUID certificateId, String certificateNumber) {}

    // ------------------------------------------------------------------ conditions

    /** Completion conditions for one enrollment. */
    Map<String, Object> conditions(Map<String, Object> enrollment) {
        return conditions(enrollment, training.academicDetails(enrollment));
    }

    Map<String, Object> conditions(Map<String, Object> enrollment, Map<String, Object> academicDetails) {
        UUID classId = uuid(enrollment.get("classId").toString());
        return conditions(enrollment, academicDetails, classId, allowsCompletion(classId));
    }

    private Map<String, Object> conditions(Map<String, Object> enrollment, Map<String, Object> academicDetails,
                                           UUID classId, boolean classAllowsCompletion) {
        long student = ((Number) enrollment.get("studentId")).longValue();
        UUID contract = enrollment.get("contractId") == null ? null : uuid(enrollment.get("contractId").toString());

        long outstanding = d.count("""
                SELECT COUNT(*) FROM equipment_loans WHERE student_id=? AND returned_at IS NULL
                  AND (contract_id=? OR (contract_id IS NULL AND class_id=?))
                """, student, contract, classId);
        boolean academicFailed = enrollment.get("academicFailedAt") != null;
        boolean academicPassed = !academicFailed && (enrollment.get("academicCompletedAt") != null
                || TrainingWorkflows.passesAcademicRequirements(academicDetails));
        boolean completed = enrollment.get("courseCompletedAt") != null
                || (enrollment.get("closedAt") != null && "COMPLETED".equals(enrollment.get("closureOutcome")));
        boolean open = isOpen(enrollment);

        Map<String, Object> conditions = new LinkedHashMap<>();
        conditions.put("academicPassed", academicPassed);
        conditions.put("academicFailed", academicFailed);
        conditions.put("gradesPublished", academicDetails.get("totalScore") != null);
        conditions.put("equipmentReturned", outstanding == 0);
        conditions.put("outstandingEquipment", outstanding);
        conditions.put("completed", completed);
        conditions.put("completedAt", enrollment.get("courseCompletedAt") != null ? enrollment.get("courseCompletedAt") : completed ? enrollment.get("closedAt") : null);
        conditions.put("ready", open && !completed && classAllowsCompletion && academicPassed && outstanding == 0);
        return conditions;
    }

    private boolean allowsCompletion(UUID classId) {
        return d.count("SELECT COUNT(*) FROM training_classes WHERE id=? AND status<>'CANCELLED'", classId) > 0;
    }

    private boolean classHasEnded(UUID classId) {
        return d.count("""
                SELECT COUNT(*) FROM training_classes cl WHERE cl.id=?
                  AND (cl.ends_on IS NULL OR cl.ends_on<=?)
                  AND (SELECT MAX(s.ends_at) FROM training_sessions s WHERE s.class_id=cl.id)<=CURRENT_TIMESTAMP
                """, classId, LocalDate.now(ZONE)) > 0;
    }

    /** What is still missing, in words, e.g. "trả đủ thiết bị (còn 1 thiết bị)". */
    static List<String> pending(Map<String, Object> conditions) {
        List<String> missing = new ArrayList<>();
        if (!flag(conditions, "academicPassed")) missing.add(flag(conditions, "gradesPublished")
                ? "đạt điểm cuối kỳ trên 4 và tổng điểm từ 5 trở lên" : "giảng viên công bố đủ các đầu điểm");
        if (!flag(conditions, "equipmentReturned")) missing.add("trả đủ thiết bị (còn " + conditions.get("outstandingEquipment") + " thiết bị)");
        return missing;
    }

    // ------------------------------------------------------------------ completing

    /**
     * Recognises the completion of an enrollment when every condition is met: records it, issues the certificate and
     * tells the learner (in the app, and by e-mail unless the caller sends its own). Returns null when not ready.
     */
    Completed completeIfReady(UUID enrollmentId, User actor, boolean email) {
        var found = d.rows("SELECT contract_id FROM training_enrollments WHERE id=?", enrollmentId);
        if (found.isEmpty()) return null;
        // Same lock order as the closure workflow: the contract first, then the enrollment.
        if (found.get(0).get("contractId") != null)
            d.rows("SELECT id FROM training_contracts WHERE id=? FOR UPDATE", uuid(found.get(0).get("contractId").toString()));
        var enrollment = d.one("SELECT * FROM training_enrollments WHERE id=? FOR UPDATE", enrollmentId);
        if (!isOpen(enrollment) || enrollment.get("courseCompletedAt") != null) return null;
        UUID classId = uuid(enrollment.get("classId").toString());
        if (!allowsCompletion(classId)) return null;

        var details = training.academicDetails(enrollment);
        var conditions = conditions(enrollment, details, classId, true);
        // Learners who have passed can start returning devices immediately. The failed-course workflow starts at the end of class.
        if (enrollment.get("academicCompletedAt") == null && flag(conditions, "gradesPublished")
                && (flag(conditions, "academicPassed") || classHasEnded(classId)))
            recordAcademicOutcome(enrollmentId, enrollment, conditions, actor);
        if (!flag(conditions, "ready")) return null;

        d.jdbc.update("UPDATE training_enrollments SET course_completed_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?", enrollmentId);
        UUID certificate = TrainingCertificates.issue(d, enrollmentId, details);
        var info = summary(enrollmentId);
        long student = ((Number) info.get("studentId")).longValue();
        String number = Objects.toString(info.get("certificateNumber"), "");
        training.notify(student, "Chúc mừng bạn đã hoàn thành khóa học",
                "Bạn đã được công nhận hoàn thành khóa " + info.get("courseName") + " (lớp " + classLabel(info)
                        + ") sau khi đạt điểm học phần và trả đủ thiết bị."
                        + (certificate == null ? "" : " Chứng chỉ số " + number + " đã được cấp trong mục Chứng chỉ."),
                certificate == null ? "StudentResults" : TrainingCertificates.SCREEN, certificate == null ? null : certificate.toString(), actor);
        if (email) mail.queue(student, StudentMailOutbox.COURSE_COMPLETED, enrollmentId,
                "BK-VTCMS - Chúc mừng bạn đã hoàn thành khóa " + info.get("courseName"), completionEmail(info));
        return new Completed(enrollmentId, certificate, number);
    }

    private void recordAcademicOutcome(UUID enrollmentId, Map<String, Object> enrollment, Map<String, Object> conditions, User actor) {
        boolean passed = flag(conditions, "academicPassed");
        String outcome = passed ? "academic_completed_at" : "academic_failed_at";
        d.jdbc.update("UPDATE training_enrollments SET records_complete=TRUE," + outcome
                + "=CURRENT_TIMESTAMP,version=version+1 WHERE id=?", enrollmentId);
        long student = ((Number) enrollment.get("studentId")).longValue();
        Object contract = enrollment.get("contractId");
        d.jdbc.update("""
                UPDATE equipment_loans SET return_status='RETURN_DUE',version=version+1
                WHERE student_id=? AND returned_at IS NULL AND return_status<>'RETURN_DUE'
                  AND (contract_id=? OR (contract_id IS NULL AND class_id=?))
                """, student, contract == null ? null : uuid(contract.toString()), uuid(enrollment.get("classId").toString()));
        if (passed && flag(conditions, "ready")) return;

        boolean hasEquipment = !flag(conditions, "equipmentReturned");
        String returnReminder = hasEquipment ? " Vui lòng liên hệ bộ phận thiết bị để trả thiết bị đã mượn." : "";
        var info = summary(enrollmentId);
        if (passed) {
            training.notify(student, "Bạn đã đạt kết quả học tập",
                    "Bạn đã đạt kết quả học tập lớp " + classLabel(info) + ". Để hoàn thành khóa học và nhận chứng chỉ, bạn cần "
                            + String.join(", ", pending(conditions)) + "." + returnReminder,
                    hasEquipment ? "StudentAssets" : TrainingCertificates.SCREEN, null, actor);
        } else {
            training.notify(student, "Kết quả chưa đạt điều kiện hoàn thành khóa học",
                    "Bạn chưa đạt yêu cầu về điểm của lớp " + classLabel(info) + "." + returnReminder,
                    hasEquipment ? "StudentAssets" : "StudentResults", null, actor);
        }
    }

    /** After IT receives a device back. */
    void afterReturn(UUID loanId, User actor) {
        var loan = d.rows("SELECT student_id,contract_id,class_id FROM equipment_loans WHERE id=?", loanId);
        if (loan.isEmpty()) return;
        for (UUID enrollment : openEnrollments(loan.get(0))) completeIfReady(enrollment, actor, true);
    }

    public int sweep() {
        return evaluateEnrollments(null, null, transactions);
    }

    void afterGradePublication(UUID classId, User lecturer) {
        // Closure takes the contract lock before the class lock. Wait for grade publication to commit.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    evaluateEnrollments(classId, lecturer, afterCommitTransactions);
                } catch (RuntimeException cause) {
                    log.warn("Could not update the results for class {} after grade publication. The next sweep will retry.", classId, cause);
                }
            }
        });
    }

    private int evaluateEnrollments(UUID classId, User actor, TransactionTemplate transaction) {
        List<Object> filters = new ArrayList<>(List.of(TrainingWorkflows.FIRST_TEST,
                TrainingWorkflows.SECOND_TEST, TrainingWorkflows.FINAL_TEST));
        if (classId != null) filters.add(classId);
        var candidates = d.jdbc.queryForList("""
                SELECT e.id FROM training_enrollments e JOIN training_classes cl ON cl.id=e.class_id
                WHERE e.status='ACTIVE' AND e.closed_at IS NULL AND e.course_completed_at IS NULL AND e.academic_failed_at IS NULL
                  AND cl.status<>'CANCELLED'
                  AND (e.academic_completed_at IS NOT NULL OR 3=(SELECT COUNT(DISTINCT g.title) FROM training_grades g
                       WHERE g.enrollment_id=e.id AND g.title IN (?,?,?) AND g.published_at<=CURRENT_TIMESTAMP AND g.score IS NOT NULL))
                """ + (classId == null ? "" : " AND cl.id=?") + " ORDER BY e.id", UUID.class, filters.toArray());
        int completed = 0;
        for (UUID id : candidates)
            if (Boolean.TRUE.equals(transaction.execute(status -> completeIfReady(id, actor, true) != null))) completed++;
        return completed;
    }

    @Configuration
    @EnableScheduling
    @Profile("!test & !import")
    static class Schedule {
        private final CourseCompletion completion;
        Schedule(CourseCompletion completion) { this.completion = completion; }

        @Scheduled(initialDelay = 60_000, fixedDelay = 600_000)
        void completeReadyCourses() { completion.sweep(); }
    }

    // ------------------------------------------------------------------ texts and helpers

    private String completionEmail(Map<String, Object> info) {
        StringBuilder body = new StringBuilder("Xin chào ").append(info.get("fullName")).append(",\n\n")
                .append("Chúc mừng bạn đã hoàn thành khóa ").append(info.get("courseName")).append(" (lớp ").append(classLabel(info)).append(").\n\n")
                .append("Bạn đã đủ tất cả điều kiện hoàn thành khóa học:\n")
                .append(DONE).append("Điểm học phần đạt").append(info.get("totalScore") == null ? "" : " (điểm tổng kết " + score(info.get("totalScore")) + ")").append('\n')
                .append(DONE).append("Đã trả đủ thiết bị\n\n");
        if (info.get("certificateNumber") != null) {
            body.append("Chứng chỉ số ").append(info.get("certificateNumber"))
                    .append(info.get("classification") == null ? "" : " (xếp loại " + info.get("classification") + ")")
                    .append(" đã được cấp. Đăng nhập BK-VTCMS").append(loginUrl.isEmpty() ? "" : " tại " + loginUrl)
                    .append(", mở mục Chứng chỉ để xem, in hoặc lưu PDF. Mã xác minh chứng chỉ: ").append(info.get("verificationCode")).append(".\n");
        }
        return body.append("\nTrân trọng,\n").append(TrainingCertificates.centerName(d)).append('\n').toString();
    }

    private Map<String, Object> summary(UUID enrollmentId) {
        return d.one("""
                SELECT e.student_id,u.full_name,COALESCE(co.name,cl.name) AS course_name,cl.code AS class_code,cl.name AS class_name,
                       c.certificate_number,c.verification_code,c.classification,c.total_score
                FROM training_enrollments e JOIN m_user u ON u.user_id=e.student_id JOIN training_classes cl ON cl.id=e.class_id
                LEFT JOIN training_courses co ON co.id=cl.course_id LEFT JOIN training_certificates c ON c.enrollment_id=e.id
                WHERE e.id=?
                """, enrollmentId);
    }

    /** The open enrollments a device loan belongs to. */
    private List<UUID> openEnrollments(Map<String, Object> loan) {
        String open = " AND status='ACTIVE' AND closed_at IS NULL AND course_completed_at IS NULL ORDER BY created_at,id";
        if (loan.get("contractId") != null)
            return d.jdbc.queryForList("SELECT id FROM training_enrollments WHERE student_id=? AND contract_id=?" + open, UUID.class,
                    loan.get("studentId"), uuid(loan.get("contractId").toString()));
        if (loan.get("classId") == null) return List.of();
        return d.jdbc.queryForList("SELECT id FROM training_enrollments WHERE student_id=? AND class_id=?" + open, UUID.class,
                loan.get("studentId"), uuid(loan.get("classId").toString()));
    }

    private static boolean isOpen(Map<String, Object> enrollment) {
        return "ACTIVE".equals(enrollment.get("status")) && enrollment.get("closedAt") == null && enrollment.get("academicFailedAt") == null;
    }

    private static String classLabel(Map<String, Object> info) {
        return info.get("classCode") + " · " + info.get("className");
    }

    private static boolean flag(Map<String, Object> values, String key) {
        return Boolean.TRUE.equals(values.get(key));
    }

    /** Vietnamese money: 2000000 -> "2.000.000 đ". */
    /** Scores with the Vietnamese decimal comma: 8.05 -> "8,05", 8 -> "8". */
    static String score(Object value) {
        return new BigDecimal(value.toString()).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
