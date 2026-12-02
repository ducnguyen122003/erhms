package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.CourseCompletion;
import com.erhms.workspace.StudentMailOutbox;
import com.erhms.workspace.WorkflowData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:course_completion;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "logging.level.root=WARN", "debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CourseCompletionIntegrationTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final List<String> TESTS = List.of("Điểm kiểm tra lần 1", "Điểm kiểm tra lần 2", "Điểm kiểm tra cuối kỳ");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ObjectMapper json;
    @Autowired WorkflowData workflowData;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired CourseCompletion completion;

    @Test
    void completionWaitsForTheEndDateTheDeviceAndTheTuitionThenIssuesTheCertificateOnceAndEmailsTheLearner() throws Exception {
        var manager = actor("MANAGER", "Quản lý đào tạo");
        var learner = actor("STUDENT", "Trần Văn Hoàn");
        UUID classId = classroom(course(manager), actor("LECTURER", "Giảng viên"), manager, LocalDate.now(ZONE).plusDays(3));
        UUID contract = contract(learner, manager, classId);
        UUID enrollment = enroll(classId, learner, contract);
        OffsetDateTime start = OffsetDateTime.now(ZONE).minusDays(6);
        for (int index = 0; index < 3; index++) attend(session(classId, start.plusDays(index)), learner);
        grades(enrollment, 7, 8, 9);
        UUID asset = UUID.randomUUID(), loan = UUID.randomUUID();
        jdbc.update("INSERT INTO equipment_assets(id,code,name,status) VALUES (?,?,?,'ASSIGNED')", asset, "TS-" + asset, "Bộ thực hành");
        jdbc.update("INSERT INTO equipment_loans(id,asset_id,student_id,class_id,contract_id) VALUES (?,?,?,?,?)",
                loan, asset, learner.id, classId, contract);

        // Passed, but the class end date is ahead, the device is out and the tuition unpaid.
        var awaiting = item(body(read(learner, "/api/workspace/certificates")), enrollment);
        assertEquals("AWAITING", awaiting.path("state").asText());
        var conditions = awaiting.path("completion");
        assertFalse(conditions.path("courseEnded").asBoolean());
        assertEquals(LocalDate.now(ZONE).plusDays(3).toString(), conditions.path("endsOn").asText());
        assertTrue(conditions.path("academicPassed").asBoolean());
        assertFalse(conditions.path("equipmentReturned").asBoolean());
        assertEquals(1, conditions.path("outstandingEquipment").asInt());
        assertFalse(conditions.path("tuitionSettled").asBoolean());
        assertEquals(1000, conditions.path("tuitionOutstanding").asInt());
        assertTrue(conditions.path("compensationSettled").asBoolean());
        assertEquals(0, completion.sweep());
        assertNull(jdbc.queryForObject("SELECT academic_completed_at FROM training_enrollments WHERE id=?", Object.class, enrollment));

        jdbc.update("UPDATE training_classes SET ends_on=? WHERE id=?", LocalDate.now(ZONE).minusDays(1), classId);
        assertEquals(0, completion.sweep(), "the result is recorded, but the loan and tuition remain outstanding");
        assertNotNull(jdbc.queryForObject("SELECT academic_completed_at FROM training_enrollments WHERE id=?", Object.class, enrollment));
        assertEquals("RETURN_DUE", jdbc.queryForObject("SELECT return_status FROM equipment_loans WHERE id=?", String.class, loan));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE enrollment_id=?", Integer.class, enrollment));

        jdbc.update("INSERT INTO financial_transactions(id,contract_id,kind,amount,status,bank_reference) VALUES (?,?,'TUITION',1000,'CONFIRMED',?)",
                UUID.randomUUID(), contract, "REF-" + UUID.randomUUID());
        jdbc.update("UPDATE equipment_loans SET returned_at=CURRENT_TIMESTAMP,return_status='RETURNED' WHERE id=?", loan);
        assertEquals(1, completion.sweep());
        assertEquals(0, completion.sweep(), "a completion is recognised once");

        var issued = item(body(read(learner, "/api/workspace/certificates")), enrollment);
        assertEquals("ISSUED", issued.path("state").asText());
        String number = issued.path("certificate").path("number").asText();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_notifications WHERE recipient_id=? AND title='Chúc mừng bạn đã hoàn thành khóa học'",
                Integer.class, learner.id));
        String body = jdbc.queryForObject("SELECT body FROM student_mail_outbox WHERE kind='COURSE_COMPLETED' AND reference_id=? AND recipient_id=?",
                String.class, enrollment, learner.id);
        for (String part : List.of("Chúc mừng bạn đã hoàn thành khóa Sửa chữa máy tính Laptop chuyên nghiệp", "✓ Thời gian khóa học đã kết thúc",
                "✓ Điểm học phần đạt (điểm tổng kết 8,1)", "✓ Đã trả đủ thiết bị", "✓ Đã tất toán học phí và bồi thường thiết bị",
                "Chứng chỉ số " + number, "http://localhost:8082/login"))
            assertTrue(body.contains(part), part + " in " + body);

        // Delivery: a failure stays queued and is retried later instead of being lost.
        var sender = mock(JavaMailSender.class);
        var outbox = new StudentMailOutbox(workflowData, transactionManager, sender, "smtp@example.test");
        doThrow(new MailSendException("SMTP down")).when(sender).send(any(SimpleMailMessage.class));
        outbox.deliverPending();
        assertEquals("FAILED", mailStatus(enrollment));
        outbox.deliverPending();
        verify(sender, times(1)).send(any(SimpleMailMessage.class));
        jdbc.update("UPDATE student_mail_outbox SET attempted_at=? WHERE reference_id=?", OffsetDateTime.now().minusMinutes(10), enrollment);
        doNothing().when(sender).send(any(SimpleMailMessage.class));
        outbox.deliverPending();
        assertEquals("SENT", mailStatus(enrollment));
        verify(sender, times(2)).send(argThat((SimpleMailMessage message) -> message.getTo()[0].equals(learner.email)
                && message.getSubject().startsWith("BK-VTCMS - Chúc mừng bạn đã hoàn thành khóa")));
    }

    @Test
    void failedWithdrawnAndOpenIncidentsAreNeverCompleted() throws Exception {
        var manager = actor("MANAGER", "Quản lý đào tạo");
        var lecturer = actor("LECTURER", "Giảng viên");
        UUID course = course(manager);
        UUID ended = classroom(course, lecturer, manager, LocalDate.now(ZONE).minusDays(1));
        attendOnce(ended);
        User failing = actor("STUDENT", "Học viên chưa đạt"), leaving = actor("STUDENT", "Học viên thôi học"), damaged = actor("STUDENT", "Học viên làm hỏng máy");
        UUID failed = enroll(ended, failing, null), withdrawn = enroll(ended, leaving, null), waiting = enroll(ended, damaged, null);
        jdbc.update("UPDATE training_enrollments SET academic_failed_at=CURRENT_TIMESTAMP WHERE id=?", failed);
        jdbc.update("UPDATE training_enrollments SET status='WITHDRAWN',academic_completed_at=CURRENT_TIMESTAMP WHERE id=?", withdrawn);
        jdbc.update("UPDATE training_enrollments SET academic_completed_at=CURRENT_TIMESTAMP WHERE id=?", waiting);
        UUID asset = UUID.randomUUID(), loan = UUID.randomUUID();
        jdbc.update("INSERT INTO equipment_assets(id,code,name,status) VALUES (?,?,?,'MAINTENANCE')", asset, "TS-" + asset, "Bộ thực hành");
        jdbc.update("INSERT INTO equipment_loans(id,asset_id,student_id,class_id,return_status,returned_at) VALUES (?,?,?,?,'RETURNED',CURRENT_TIMESTAMP)",
                loan, asset, damaged.id, ended);
        UUID incident = UUID.randomUUID();
        jdbc.update("INSERT INTO equipment_incidents(id,asset_id,reported_by,description,status,loan_id,compensation_due) VALUES (?,?,?,'Hỏng bàn phím','IN_PROGRESS',?,500000)",
                incident, asset, lecturer.id, loan);

        assertEquals(0, completion.sweep());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_enrollments WHERE course_completed_at IS NOT NULL AND class_id=?", Integer.class, ended));
        // Once the accountant has recorded the settlement, the learner who damaged the device completes too.
        jdbc.update("UPDATE equipment_incidents SET approved_amount=500000,approval_reference='Phê duyệt',status='RESOLVED' WHERE id=?", incident);
        assertEquals(1, completion.sweep());
        assertNotNull(jdbc.queryForObject("SELECT course_completed_at FROM training_enrollments WHERE id=?", Object.class, waiting));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_enrollments WHERE course_completed_at IS NOT NULL AND id IN (?,?)", Integer.class, failed, withdrawn));
    }

    private String mailStatus(UUID enrollment) {
        return jdbc.queryForObject("SELECT status FROM student_mail_outbox WHERE kind='COURSE_COMPLETED' AND reference_id=?", String.class, enrollment);
    }

    private JsonNode item(JsonNode overview, UUID enrollment) {
        for (JsonNode item : overview.path("items")) if (item.path("enrollmentId").asText().equals(enrollment.toString())) return item;
        throw new AssertionError("no item for " + enrollment);
    }

    private User actor(String role, String name) {
        User actor = new User();
        actor.email = UUID.randomUUID() + "@completion.test";
        actor.fullName = name;
        actor.passwordHash = "fixture";
        actor.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(actor);
    }

    private UUID course(User manager) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,?,?,'Điện tử',4,3,1000,'Thực hành','OPEN',?,20)",
                id, "DONE-" + id.toString().substring(0, 8), "Sửa chữa máy tính Laptop chuyên nghiệp", manager.id);
        return id;
    }

    private UUID classroom(UUID course, User lecturer, User manager, LocalDate endsOn) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_classes(id,code,name,course_id,lecturer_id,manager_id,status,capacity,starts_on,ends_on) VALUES (?,?,?,?,?,?,'ACTIVE',20,?,?)",
                id, "DONE-" + id.toString().substring(0, 8), "Lớp Laptop K1", course, lecturer.id, manager.id, LocalDate.now(ZONE).minusDays(30), endsOn);
        return id;
    }

    private UUID contract(User learner, User manager, UUID classId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_contracts(id,student_id,code,status,class_id,manager_id,tuition_due,deposit_due) VALUES (?,?,?,'ACTIVE',?,?,1000,0)",
                id, learner.id, "HD-" + id.toString().substring(0, 8), classId, manager.id);
        return id;
    }

    private UUID enroll(UUID classId, User student, UUID contract) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status,contract_id) VALUES (?,?,?,'ACTIVE',?)", id, classId, student.id, contract);
        return id;
    }

    private UUID session(UUID classId, OffsetDateTime starts) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room,attendance_finalized) VALUES (?,?,?,?,?,'P-01',TRUE)",
                id, classId, "Buổi học", starts, starts.plusHours(2));
        return id;
    }

    private void attendOnce(UUID classId) {
        session(classId, OffsetDateTime.now(ZONE).minusDays(3));
    }

    private void attend(UUID session, User student) {
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'PRESENT')", UUID.randomUUID(), session, student.id);
    }

    private void grades(UUID enrollment, double... scores) {
        OffsetDateTime published = OffsetDateTime.now(ZONE).minusHours(1);
        for (int index = 0; index < scores.length; index++)
            jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,?,?)",
                    UUID.randomUUID(), enrollment, TESTS.get(index), scores[index], published);
    }

    private ResultActions read(User actor, String path) throws Exception {
        return mvc.perform(get(path).with(user(actor.email).roles(actor.getRoleCode())));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
