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
import java.net.URI;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.*;

/**
 * Course completion. A learner completes a course only when everything is finished:
 * <ol>
 *  <li>the course time is over: the last lesson has ended and the class end date has passed;</li>
 *  <li>the published grades meet both thresholds: final test above 4 and weighted total of at least 5;</li>
 *  <li>every device borrowed for the course has been returned;</li>
 *  <li>the learner's money is settled: tuition paid in full and every equipment incident settled by the accountant
 *      (paid by transfer, or approved for deduction from the deposit).</li>
 * </ol>
 * Completion is recognised automatically as soon as the last condition is met: right after the action that met it,
 * or by a periodic check when only the date was missing. The certificate is issued then and the learner is told in
 * the app and by e-mail. Refunding the rest of the deposit is the centre's duty: it only holds back closing the record.
 */
@Service
public class CourseCompletion {
    private static final Logger log = LoggerFactory.getLogger(CourseCompletion.class);
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String DONE = "  ✓ ", MISSING = "  – ";

    final WorkflowData d;
    final TrainingWorkflows training;
    final CourseRetakeService retakes;
    final StudentMailOutbox mail;
    final TransactionTemplate transactions;
    private final TransactionTemplate afterCommitTransactions;
    final String loginUrl;

    public CourseCompletion(WorkflowData d, TrainingWorkflows training, CourseRetakeService retakes, StudentMailOutbox mail, PlatformTransactionManager manager,
                            @Value("${app.student-accounts.login-url:http://localhost:8082/login}") String loginUrl) {
        this.d = d;
        this.training = training;
        this.retakes = retakes;
        this.mail = mail;
        this.transactions = new TransactionTemplate(manager);
        this.afterCommitTransactions = new TransactionTemplate(manager);
        this.afterCommitTransactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.loginUrl = loginUrl.strip();
    }

    /** A completion that has just been recognised. */
    record Completed(UUID enrollmentId, UUID certificateId, String certificateNumber) {}

    // ------------------------------------------------------------------ conditions

    /** The four completion conditions of one enrollment (a training_enrollments row, e.g. the "closures" record). */
    Map<String, Object> conditions(Map<String, Object> enrollment) {
        return conditions(enrollment, training.academicDetails(enrollment));
    }

    Map<String, Object> conditions(Map<String, Object> enrollment, Map<String, Object> academicDetails) {
        UUID classId = uuid(enrollment.get("classId").toString());
        long student = ((Number) enrollment.get("studentId")).longValue();
        UUID contract = enrollment.get("contractId") == null ? null : uuid(enrollment.get("contractId").toString());

        var time = d.one("""
                SELECT cl.status,cl.ends_on,(SELECT MAX(se.ends_at) FROM training_sessions se WHERE se.class_id=cl.id) AS last_lesson_ends_at
                FROM training_classes cl WHERE cl.id=?
                """, classId);
        LocalDate endsOn = time.get("endsOn") == null ? null : LocalDate.parse(time.get("endsOn").toString());
        Instant lastLesson = time.get("lastLessonEndsAt") == null ? null : Instant.parse(time.get("lastLessonEndsAt").toString());
        boolean courseEnded = !"CANCELLED".equals(time.get("status")) && lastLesson != null && !lastLesson.isAfter(Instant.now())
                && (endsOn == null || !endsOn.isAfter(LocalDate.now(ZONE)));

        long outstanding = d.count("""
                SELECT COUNT(*) FROM equipment_loans WHERE student_id=? AND returned_at IS NULL
                  AND (contract_id=? OR (contract_id IS NULL AND class_id=?))
                """, student, contract, classId);
        // An incident is open until the accountant records its settlement (approval) or the payment is confirmed.
        long openIncidents = d.count("""
                SELECT COUNT(*) FROM equipment_incidents i JOIN equipment_loans l ON l.id=i.loan_id
                WHERE l.student_id=? AND (l.contract_id=? OR (l.contract_id IS NULL AND l.class_id=?))
                  AND i.settled_at IS NULL AND i.approval_reference IS NULL
                """, student, contract, classId);
        BigDecimal tuitionDue = BigDecimal.ZERO, tuitionPaid = BigDecimal.ZERO;
        if (contract != null) {
            tuitionDue = Objects.requireNonNullElse(d.jdbc.queryForObject("SELECT tuition_due FROM training_contracts WHERE id=?",
                    BigDecimal.class, contract), BigDecimal.ZERO);
            tuitionPaid = Objects.requireNonNullElse(d.jdbc.queryForObject("""
                    SELECT COALESCE(SUM(amount),0) FROM financial_transactions WHERE contract_id=? AND kind='TUITION' AND status='CONFIRMED'
                    """, BigDecimal.class, contract), BigDecimal.ZERO);
        }
        boolean tuitionSettled = tuitionPaid.compareTo(tuitionDue) >= 0;
        boolean academicFailed = enrollment.get("academicFailedAt") != null;
        boolean academicPassed = !academicFailed && (enrollment.get("academicCompletedAt") != null
                || TrainingWorkflows.passesAcademicRequirements(academicDetails));
        boolean completed = enrollment.get("courseCompletedAt") != null
                || (enrollment.get("closedAt") != null && "COMPLETED".equals(enrollment.get("closureOutcome")));
        boolean open = isOpen(enrollment);

        Map<String, Object> conditions = new LinkedHashMap<>();
        conditions.put("courseEnded", courseEnded);
        conditions.put("endsOn", endsOn == null ? null : endsOn.toString());
        conditions.put("lastLessonEndsAt", lastLesson == null ? null : lastLesson.toString());
        conditions.put("academicPassed", academicPassed);
        conditions.put("academicFailed", academicFailed);
        conditions.put("gradesPublished", academicDetails.get("totalScore") != null);
        conditions.put("equipmentReturned", outstanding == 0);
        conditions.put("outstandingEquipment", outstanding);
        conditions.put("tuitionSettled", tuitionSettled);
        conditions.put("tuitionOutstanding", tuitionDue.subtract(tuitionPaid).max(BigDecimal.ZERO));
        conditions.put("compensationSettled", openIncidents == 0);
        conditions.put("openIncidents", openIncidents);
        conditions.put("settled", tuitionSettled && openIncidents == 0);
        conditions.put("completed", completed);
        conditions.put("completedAt", enrollment.get("courseCompletedAt") != null ? enrollment.get("courseCompletedAt") : completed ? enrollment.get("closedAt") : null);
        conditions.put("ready", open && !completed && courseEnded && academicPassed && outstanding == 0 && tuitionSettled && openIncidents == 0);
        return conditions;
    }

    /** What is still missing, in words, e.g. "trả đủ thiết bị (còn 1 thiết bị)". */
    static List<String> pending(Map<String, Object> conditions) {
        List<String> missing = new ArrayList<>();
        if (!flag(conditions, "courseEnded")) missing.add("khóa học kết thúc" + (conditions.get("endsOn") == null ? ""
                : " (ngày " + LocalDate.parse(conditions.get("endsOn").toString()).format(DAY) + ")"));
        if (!flag(conditions, "academicPassed")) missing.add(flag(conditions, "gradesPublished")
                ? "đạt điểm cuối kỳ trên 4 và tổng điểm từ 5 trở lên" : "giảng viên công bố đủ các đầu điểm");
        if (!flag(conditions, "equipmentReturned")) missing.add("trả đủ thiết bị (còn " + conditions.get("outstandingEquipment") + " thiết bị)");
        if (!flag(conditions, "compensationSettled")) missing.add("kế toán quyết toán khoản bồi thường thiết bị");
        if (!flag(conditions, "tuitionSettled")) missing.add("hoàn tất học phí (còn " + money(conditions.get("tuitionOutstanding")) + ")");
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
        // Same lock order as the finance and closure workflows: the contract first, then the enrollment.
        if (found.get(0).get("contractId") != null)
            d.rows("SELECT id FROM training_contracts WHERE id=? FOR UPDATE", uuid(found.get(0).get("contractId").toString()));
        var enrollment = d.one("SELECT * FROM training_enrollments WHERE id=? FOR UPDATE", enrollmentId);
        if (!isOpen(enrollment) || enrollment.get("courseCompletedAt") != null) return null;

        var details = training.academicDetails(enrollment);
        var conditions = conditions(enrollment, details);
        if (enrollment.get("academicCompletedAt") == null && flag(conditions, "courseEnded") && flag(conditions, "gradesPublished"))
            recordAcademicOutcome(enrollmentId, enrollment, conditions, actor);
        if (!flag(conditions, "ready")) return null;

        d.jdbc.update("UPDATE training_enrollments SET course_completed_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?", enrollmentId);
        UUID certificate = TrainingCertificates.issue(d, enrollmentId, details);
        var info = summary(enrollmentId);
        long student = ((Number) info.get("studentId")).longValue();
        String number = Objects.toString(info.get("certificateNumber"), "");
        training.notify(student, "Chúc mừng bạn đã hoàn thành khóa học",
                "Bạn đã được công nhận hoàn thành khóa " + info.get("courseName") + " (lớp " + classLabel(info) + "): khóa học đã kết thúc,"
                        + " điểm học phần đạt, đã trả đủ thiết bị và hoàn tất quyết toán."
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
            retakes.offerIfReadyForEnrollment(enrollmentId, actor);
        }
    }

    /** After IT receives a device back. */
    void afterReturn(UUID loanId, User actor) {
        var loan = d.rows("SELECT student_id,contract_id,class_id FROM equipment_loans WHERE id=?", loanId);
        if (loan.isEmpty()) return;
        for (UUID enrollment : openEnrollments(loan.get(0))) completeIfReady(enrollment, actor, true);
    }

    /** After a payment or the deposit settlement of a contract. */
    void afterContractChange(UUID contractId, User actor) {
        for (UUID enrollment : d.jdbc.queryForList("""
                SELECT id FROM training_enrollments WHERE contract_id=? AND status='ACTIVE' AND closed_at IS NULL AND course_completed_at IS NULL
                ORDER BY created_at,id
                """, UUID.class, contractId))
            completeIfReady(enrollment, actor, true);
    }

    /**
     * After the accountant records the settlement of an equipment incident: the return case is complete, so the
     * learner's course may be complete too. The learner gets one e-mail telling them how the compensation is settled
     * (deducted from the deposit, paid, or nothing to pay) and where their course completion stands.
     * Returns the notice shown to the accountant.
     */
    String afterSettlement(UUID incidentId, User actor) {
        var incident = d.one("""
                SELECT i.description,i.approved_amount,i.settled_at,i.replacement_request_id,a.code AS asset_code,a.name AS asset_name,
                       l.student_id,l.contract_id,l.class_id,l.returned_at,c.code AS contract_code,u.full_name
                FROM equipment_incidents i JOIN equipment_loans l ON l.id=i.loan_id JOIN equipment_assets a ON a.id=i.asset_id
                JOIN m_user u ON u.user_id=l.student_id LEFT JOIN training_contracts c ON c.id=l.contract_id
                WHERE i.id=?
                """, incidentId);
        long student = ((Number) incident.get("studentId")).longValue();
        UUID contract = incident.get("contractId") == null ? null : uuid(incident.get("contractId").toString());
        boolean replacement = incident.get("replacementRequestId") != null;
        BigDecimal amount = incident.get("approvedAmount") == null ? BigDecimal.ZERO : new BigDecimal(incident.get("approvedAmount").toString());
        String method = amount.signum() == 0 ? "NONE" : incident.get("settledAt") != null ? "TRANSFER" : "DEPOSIT";

        // Completion first, so the e-mail can tell the learner where they stand.
        Completed completed = null;
        for (UUID enrollment : openEnrollments(incident)) {
            var done = completeIfReady(enrollment, actor, false);
            if (completed == null) completed = done;
        }
        Map<String, Object> enrollment = latestEnrollment(incident);
        Map<String, Object> current = enrollment == null ? null : conditions(enrollment);
        String returnNotice = "";
        if (!replacement && incident.get("returnedAt") != null) {
            returnNotice = current == null || !flag(current, "equipmentReturned")
                    ? "Đã xử lý xong lượt trả thiết bị " + incident.get("assetCode") + "."
                    : "Quá trình trả thiết bị đã hoàn tất.";
        }

        StringBuilder body = new StringBuilder("Xin chào ").append(incident.get("fullName")).append(",\n\n")
                .append("Kế toán trung tâm đã ghi nhận quyết toán khoản bồi thường thiết bị của bạn.\n\n");
        if (incident.get("contractCode") != null) line(body, "Hợp đồng", incident.get("contractCode"));
        line(body, "Thiết bị", incident.get("assetCode") + " – " + incident.get("assetName"));
        line(body, "Nội dung", incident.get("description"));
        line(body, "Số tiền bồi thường", money(amount));
        boolean hasRemainingDeposit = false;
        switch (method) {
            case "DEPOSIT" -> {
                BigDecimal deposit = depositPaid(contract), deductions = depositDeductions(contract);
                BigDecimal refund = deposit.subtract(deductions).max(BigDecimal.ZERO);
                line(body, "Hình thức", "trừ vào tiền cọc thiết bị");
                line(body, "Tiền cọc đã nộp", money(deposit));
                line(body, "Tổng khoản trừ cọc", money(deductions));
                line(body, "Dự kiến hoàn lại", money(refund));
                hasRemainingDeposit = refund.signum() > 0 && contract != null;
                if (hasRemainingDeposit) {
                    body.append("Mở mục Hoàn tiền cọc trong tài khoản học viên để chọn chuyển khoản hoặc nhận tiền mặt.\n");
                    if (!loginUrl.isEmpty()) body.append(URI.create(loginUrl).resolve("/screens/" + FinanceWorkflows.STUDENT_REFUND_SCREEN + "/" + contract)).append('\n');
                }
            }
            case "TRANSFER" -> line(body, "Hình thức", "chuyển khoản, kế toán đã xác nhận nhận đủ");
            default -> body.append("Không phát sinh khoản tiền phải bồi thường.\n");
        }
        if (!returnNotice.isEmpty()) body.append('\n').append(returnNotice).append('\n');
        String standing = enrollment == null ? null : completionSection(enrollment, current, completed);
        if (standing != null) body.append('\n').append(standing);
        body.append("\nTrân trọng,\n").append(TrainingCertificates.centerName(d)).append('\n');
        mail.queue(student, StudentMailOutbox.EQUIPMENT_SETTLED, incidentId,
                "BK-VTCMS - Quyết toán bồi thường thiết bị " + incident.get("assetCode"), body.toString());

        String settledText = switch (method) {
            case "DEPOSIT" -> money(amount) + " sẽ được trừ vào tiền cọc thiết bị";
            case "TRANSFER" -> "kế toán đã nhận đủ " + money(amount) + " bằng chuyển khoản";
            default -> "không phát sinh tiền bồi thường";
        };
        if (!replacement || hasRemainingDeposit) training.notify(student, "Đã quyết toán bồi thường thiết bị",
                "Kế toán đã quyết toán khoản bồi thường thiết bị " + incident.get("assetCode") + ": " + settledText
                        + "." + (returnNotice.isEmpty() ? "" : " " + returnNotice)
                        + (hasRemainingDeposit ? " Mở mục Hoàn tiền cọc để chọn cách nhận tiền." : ""),
                hasRemainingDeposit ? FinanceWorkflows.STUDENT_REFUND_SCREEN : "StudentAssets",
                hasRemainingDeposit ? contract.toString() : null, actor);

        StringBuilder notice = new StringBuilder("Đã ghi nhận quyết toán: ").append(settledText).append('.');
        if (!returnNotice.isEmpty()) notice.append(' ').append(returnNotice);
        notice.append(" Email thông báo đã được đưa vào hàng gửi cho học viên.");
        if (completed != null) notice.append(" Học viên đã đủ điều kiện và được công nhận hoàn thành khóa học")
                .append(completed.certificateNumber().isEmpty() ? "." : ", chứng chỉ số " + completed.certificateNumber() + ".");
        else if (enrollment != null && isOpen(enrollment) && enrollment.get("courseCompletedAt") == null)
            notice.append(" Học viên chưa hoàn thành khóa học, còn chờ: ").append(String.join("; ", pending(current))).append('.');
        return notice.toString();
    }

    // ------------------------------------------------------------------ periodic check

    /** Completes every enrollment that became ready without an action, e.g. when the class end date passes. */
    public int sweep() {
        return evaluateEndedEnrollments(null, null, transactions);
    }

    void afterGradePublication(UUID classId, User lecturer) {
        // Finance and closure take the contract lock before the class lock. Wait for grade publication to commit.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    evaluateEndedEnrollments(classId, lecturer, afterCommitTransactions);
                } catch (RuntimeException cause) {
                    log.warn("Could not update the results for class {} after grade publication. The next sweep will retry.", classId, cause);
                }
            }
        });
    }

    private int evaluateEndedEnrollments(UUID classId, User actor, TransactionTemplate transaction) {
        List<Object> filters = new ArrayList<>(List.of(LocalDate.now(ZONE), TrainingWorkflows.FIRST_TEST,
                TrainingWorkflows.SECOND_TEST, TrainingWorkflows.FINAL_TEST));
        if (classId != null) filters.add(classId);
        var candidates = d.jdbc.queryForList("""
                SELECT e.id FROM training_enrollments e JOIN training_classes cl ON cl.id=e.class_id
                WHERE e.status='ACTIVE' AND e.closed_at IS NULL AND e.course_completed_at IS NULL AND e.academic_failed_at IS NULL
                  AND cl.status<>'CANCELLED' AND (cl.ends_on IS NULL OR cl.ends_on<=?)
                  AND (SELECT MAX(s.ends_at) FROM training_sessions s WHERE s.class_id=cl.id)<=CURRENT_TIMESTAMP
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
                .append(DONE).append("Thời gian khóa học đã kết thúc\n")
                .append(DONE).append("Điểm học phần đạt").append(info.get("totalScore") == null ? "" : " (điểm tổng kết " + score(info.get("totalScore")) + ")").append('\n')
                .append(DONE).append("Đã trả đủ thiết bị\n")
                .append(DONE).append("Đã tất toán học phí và bồi thường thiết bị\n\n");
        if (info.get("certificateNumber") != null) {
            body.append("Chứng chỉ số ").append(info.get("certificateNumber"))
                    .append(info.get("classification") == null ? "" : " (xếp loại " + info.get("classification") + ")")
                    .append(" đã được cấp. Đăng nhập BK-VTCMS").append(loginUrl.isEmpty() ? "" : " tại " + loginUrl)
                    .append(", mở mục Chứng chỉ để xem, in hoặc lưu PDF. Mã xác minh chứng chỉ: ").append(info.get("verificationCode")).append(".\n");
        }
        return body.append("\nTrân trọng,\n").append(TrainingCertificates.centerName(d)).append('\n').toString();
    }

    /** The course-completion part of the settlement e-mail; null when the course is not running any more. */
    private String completionSection(Map<String, Object> enrollment, Map<String, Object> c, Completed completed) {
        var info = summary(uuid(enrollment.get("id").toString()));
        if (completed != null || enrollment.get("courseCompletedAt") != null) {
            return "Chúc mừng! Bạn đã đủ điều kiện và được công nhận hoàn thành khóa " + info.get("courseName") + " (lớp " + classLabel(info) + ")."
                    + (info.get("certificateNumber") == null ? "" : " Chứng chỉ số " + info.get("certificateNumber")
                    + " đã được cấp; đăng nhập BK-VTCMS" + (loginUrl.isEmpty() ? "" : " tại " + loginUrl) + ", mở mục Chứng chỉ để xem, in hoặc lưu PDF.") + "\n";
        }
        if (!isOpen(enrollment)) return null;
        StringBuilder text = new StringBuilder("Điều kiện để được công nhận hoàn thành khóa ").append(info.get("courseName"))
                .append(" (lớp ").append(classLabel(info)).append("):\n");
        text.append(flag(c, "courseEnded") ? DONE + "Thời gian khóa học đã kết thúc" : MISSING + "Thời gian khóa học: chưa kết thúc"
                + (c.get("endsOn") == null ? "" : " (ngày kết thúc " + LocalDate.parse(c.get("endsOn").toString()).format(DAY) + ")")).append('\n');
        text.append(flag(c, "academicPassed") ? DONE + "Điểm học phần đạt" : MISSING + (flag(c, "gradesPublished")
                ? "Điểm cuối kỳ cần trên 4 và tổng điểm cần từ 5 trở lên" : "Chờ giảng viên công bố đủ các đầu điểm")).append('\n');
        text.append(flag(c, "equipmentReturned") ? DONE + "Đã trả đủ thiết bị" : MISSING + "Thiết bị: còn " + c.get("outstandingEquipment") + " thiết bị chưa trả").append('\n');
        text.append(flag(c, "settled") ? DONE + "Đã tất toán học phí và bồi thường thiết bị" : MISSING + "Tất toán: "
                + (flag(c, "tuitionSettled") ? "" : "còn học phí " + money(c.get("tuitionOutstanding")) + (flag(c, "compensationSettled") ? "" : "; "))
                + (flag(c, "compensationSettled") ? "" : "còn khoản bồi thường thiết bị chờ quyết toán")).append('\n');
        return text.append("Bạn sẽ được công nhận hoàn thành khóa học và nhận chứng chỉ ngay khi đủ các điều kiện trên.\n").toString();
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

    /** The open enrollments a device loan (or an incident row carrying its loan) belongs to. */
    private List<UUID> openEnrollments(Map<String, Object> loan) {
        String open = " AND status='ACTIVE' AND closed_at IS NULL AND course_completed_at IS NULL ORDER BY created_at,id";
        if (loan.get("contractId") != null)
            return d.jdbc.queryForList("SELECT id FROM training_enrollments WHERE student_id=? AND contract_id=?" + open, UUID.class,
                    loan.get("studentId"), uuid(loan.get("contractId").toString()));
        if (loan.get("classId") == null) return List.of();
        return d.jdbc.queryForList("SELECT id FROM training_enrollments WHERE student_id=? AND class_id=?" + open, UUID.class,
                loan.get("studentId"), uuid(loan.get("classId").toString()));
    }

    /** The newest enrollment a loan belongs to, whatever its state. */
    private Map<String, Object> latestEnrollment(Map<String, Object> loan) {
        List<Map<String, Object>> found;
        if (loan.get("contractId") != null) found = d.rows("SELECT * FROM training_enrollments WHERE student_id=? AND contract_id=? ORDER BY created_at DESC,id",
                loan.get("studentId"), uuid(loan.get("contractId").toString()));
        else if (loan.get("classId") != null) found = d.rows("SELECT * FROM training_enrollments WHERE student_id=? AND class_id=? ORDER BY created_at DESC,id",
                loan.get("studentId"), uuid(loan.get("classId").toString()));
        else return null;
        return found.isEmpty() ? null : found.get(0);
    }

    private BigDecimal depositPaid(UUID contract) {
        if (contract == null) return BigDecimal.ZERO;
        return d.jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM financial_transactions WHERE contract_id=? AND kind='DEPOSIT' AND status='CONFIRMED'",
                BigDecimal.class, contract);
    }

    /** Approved deductions waiting for the deposit settlement (the same total the finance workflow holds back). */
    private BigDecimal depositDeductions(UUID contract) {
        if (contract == null) return BigDecimal.ZERO;
        return d.jdbc.queryForObject("""
                SELECT COALESCE(SUM(i.approved_amount),0) FROM equipment_incidents i JOIN equipment_loans l ON l.id=i.loan_id
                WHERE l.contract_id=? AND i.settled_at IS NULL AND i.replacement_payment_required=FALSE
                """, BigDecimal.class, contract);
    }

    private static boolean isOpen(Map<String, Object> enrollment) {
        return "ACTIVE".equals(enrollment.get("status")) && enrollment.get("closedAt") == null && enrollment.get("academicFailedAt") == null;
    }

    private static String classLabel(Map<String, Object> info) {
        return info.get("classCode") + " · " + info.get("className");
    }

    private static void line(StringBuilder body, String label, Object value) {
        body.append("- ").append(label).append(": ").append(value).append('\n');
    }

    private static boolean flag(Map<String, Object> values, String key) {
        return Boolean.TRUE.equals(values.get(key));
    }

    /** Vietnamese money: 2000000 -> "2.000.000 đ". */
    static String money(Object value) {
        BigDecimal amount = value == null ? BigDecimal.ZERO : new BigDecimal(value.toString());
        return NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(amount.setScale(0, RoundingMode.HALF_UP)) + " đ";
    }

    /** Scores with the Vietnamese decimal comma: 8.05 -> "8,05", 8 -> "8". */
    static String score(Object value) {
        return new BigDecimal(value.toString()).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
