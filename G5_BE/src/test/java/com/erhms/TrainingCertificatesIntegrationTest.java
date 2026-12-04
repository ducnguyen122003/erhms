package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.CourseCompletion;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:training_certificates;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "logging.level.root=WARN", "debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TrainingCertificatesIntegrationTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String CODE_PATTERN = "[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{12}";
    private static final List<String> TESTS = List.of("Điểm kiểm tra lần 1", "Điểm kiểm tra lần 2", "Điểm kiểm tra cuối kỳ");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ObjectMapper json;
    @Autowired CourseCompletion completion;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void publishingTheLastGradeBeforeTheCourseEndsIssuesCertificatesOnlyForPassingLearners() throws Exception {
        var manager = actor("MANAGER", "Trần Thị Quản Lý");
        var lecturer = actor("LECTURER", "Lê Văn Giảng");
        var passing = actor("STUDENT", "Nguyễn Anh Đức");
        var failing = actor("STUDENT", "Phạm Văn Chưa Đạt");
        jdbc.update("INSERT INTO student_profiles(user_id,date_of_birth) VALUES (?,?)", passing.id, LocalDate.of(2003, 5, 17));
        UUID course = course(manager);
        for (int index = 0; index < TESTS.size(); index++) {
            jdbc.update("INSERT INTO course_assessments(id,course_id,title,weight) VALUES (?,?,?,?)",
                    UUID.randomUUID(), course, TESTS.get(index), index == 2 ? 40 : 30);
        }
        UUID classId = classroom(course, lecturer, manager);
        OffsetDateTime upcoming = OffsetDateTime.now(ZONE).plusDays(2);
        jdbc.update("UPDATE training_classes SET ends_on=? WHERE id=?", upcoming.toLocalDate(), classId);
        UUID passed = enroll(classId, passing, "ACTIVE"), failed = enroll(classId, failing, "ACTIVE");
        OffsetDateTime start = OffsetDateTime.now(ZONE).minusDays(12);
        for (int index = 0; index < 5; index++) {
            UUID session = session(classId, start.plusDays(index));
            attend(session, passing, index == 2 ? "LATE" : "PRESENT");
            attend(session, failing, index < 2 ? "PRESENT" : "ABSENT");
        }
        UUID lastSession = session(classId, upcoming);
        jdbc.update("UPDATE training_sessions SET attendance_finalized=FALSE WHERE id=?", lastSession);
        grades(passed, 8, 7.5);
        grades(failed, 5, 5);

        var before = body(read(passing, "/api/workspace/certificates").andExpect(status().isOk()));
        assertEquals(0, before.path("issued").asInt());
        assertEquals("IN_PROGRESS", before.path("items").get(0).path("state").asText());
        assertEquals(5, before.path("items").get(0).path("progress").path("attendedSessions").asInt());
        assertFalse(before.path("items").get(0).path("progress").path("totalPass").asBoolean());
        assertTrue(before.path("items").get(0).path("certificate").isMissingNode());

        String finalTest = TESTS.get(2);
        var publication = Map.of("version", 0, "assessmentTitle", finalTest, "records", List.of(
                Map.of("enrollmentId", passed, "title", finalTest, "score", 8.5),
                Map.of("enrollmentId", failed, "title", finalTest, "score", 4)));
        mvc.perform(post("/api/workspace/screens/ClassGradebook/" + classId + "/actions/publish")
                        .with(user(lecturer.email).roles("LECTURER")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(publication)))
                .andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE enrollment_id=?", Long.class, passed));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE enrollment_id=?", Long.class, failed));
        assertNull(jdbc.queryForObject("SELECT academic_failed_at FROM training_enrollments WHERE id=?", Object.class, failed));
        String certificate = jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM training_certificates WHERE enrollment_id=?", String.class, passed);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_notifications WHERE recipient_id=? AND title='Chúc mừng bạn đã hoàn thành khóa học' AND target_screen='StudentCertificates' AND target_id=?",
                Long.class, passing.id, certificate));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM user_notifications WHERE recipient_id=? AND target_screen='StudentCertificates'", Long.class, failing.id));

        var overview = body(read(passing, "/api/workspace/certificates").andExpect(status().isOk()));
        assertEquals(1, overview.path("issued").asInt());
        var item = overview.path("items").get(0);
        assertEquals("ISSUED", item.path("state").asText());
        assertEquals(certificate, item.path("certificate").path("id").asText());
        assertEquals("Giỏi", item.path("certificate").path("classification").asText());
        assertEquals(8.05, item.path("certificate").path("totalScore").asDouble());

        var detail = body(read(passing, "/api/workspace/certificates/" + certificate).andExpect(status().isOk()));
        String number = detail.path("certificateNumber").asText(), code = detail.path("verificationCode").asText();
        assertTrue(number.matches("BKV-\\d{4}-\\d{5}"), number);
        assertTrue(code.matches(CODE_PATTERN), code);
        assertEquals("/public/CertificateVerify/" + code, detail.path("verifyPath").asText());
        assertEquals("Nguyễn Anh Đức", detail.path("studentName").asText());
        assertEquals("2003-05-17", detail.path("dateOfBirth").asText());
        assertTrue(detail.path("studentCode").asText().startsWith("HV"));
        assertEquals("Sửa chữa máy tính Laptop chuyên nghiệp", detail.path("courseName").asText());
        assertEquals(4, detail.path("durationMonths").asInt());
        assertEquals("Lê Văn Giảng", detail.path("lecturerName").asText());
        assertEquals("Trần Thị Quản Lý", detail.path("signerName").asText());
        assertEquals("Quản lý đào tạo", detail.path("signerTitle").asText());
        assertEquals(jdbc.queryForObject("SELECT center_name FROM system_settings WHERE id=1", String.class), detail.path("centerName").asText());
        assertEquals(5, detail.path("attendedSessions").asInt());
        assertEquals(6, detail.path("totalSessions").asInt());
        assertEquals(8.5, detail.path("finalScore").asDouble());
        assertEquals(LocalDate.now(ZONE).toString(), detail.path("completedOn").asText());

        OffsetDateTime lastLesson = OffsetDateTime.now(ZONE).minusDays(7);
        jdbc.update("UPDATE training_sessions SET starts_at=?,ends_at=? WHERE id=?", lastLesson, lastLesson.plusHours(2), lastSession);
        jdbc.update("UPDATE training_classes SET ends_on=? WHERE id=?", lastLesson.toLocalDate(), classId);
        assertEquals(0, completion.sweep());
        assertNotNull(jdbc.queryForObject("SELECT academic_failed_at FROM training_enrollments WHERE id=?", Object.class, failed));
        var refused = body(read(failing, "/api/workspace/certificates").andExpect(status().isOk()));
        assertEquals(0, refused.path("issued").asInt());
        assertEquals("FAILED", refused.path("items").get(0).path("state").asText());
        assertFalse(refused.path("items").get(0).path("progress").path("finalPass").asBoolean());
        read(failing, "/api/workspace/certificates/" + certificate).andExpect(status().isNotFound());
        read(manager, "/api/workspace/certificates").andExpect(status().isForbidden());
        read(manager, "/api/workspace/certificates/" + certificate).andExpect(status().isForbidden());

        // Anyone holding the certificate can verify it, without signing in, and sees only what is printed on it.
        mvc.perform(get("/api/public/certificates/" + code.toLowerCase())).andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.certificateNumber").value(number))
                .andExpect(jsonPath("$.studentName").value("Nguyễn Anh Đức"))
                .andExpect(jsonPath("$.classification").value("Giỏi"))
                .andExpect(jsonPath("$.dateOfBirth").doesNotExist())
                .andExpect(jsonPath("$.studentCode").doesNotExist());
        String unknown = (code.charAt(0) == 'A' ? "B" : "A") + code.substring(1);
        mvc.perform(get("/api/public/certificates/" + unknown)).andExpect(status().isNotFound());
        mvc.perform(get("/api/public/certificates/not-a-code")).andExpect(status().isNotFound());

        read(passing, "/api/workspace/certificates").andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE student_id=?", Long.class, passing.id));
    }

    @Test
    void completionsConfirmedBeforeCertificatesExistedAreIssuedOnceAndWithdrawalsNever() throws Exception {
        var manager = actor("MANAGER", "Quản lý");
        var learner = actor("STUDENT", "Học viên cũ");
        UUID course = course(manager);
        UUID legacy = enroll(classroom(course, actor("LECTURER", "Giảng viên"), manager), learner, "COMPLETED");
        OffsetDateTime closed = OffsetDateTime.parse("2025-09-20T03:00:00Z");
        jdbc.update("UPDATE training_enrollments SET closure_outcome='COMPLETED',closed_at=? WHERE id=?", closed, legacy);
        enroll(classroom(course, actor("LECTURER", "Giảng viên"), manager), learner, "WITHDRAWN");
        enroll(classroom(course, actor("LECTURER", "Giảng viên"), manager), learner, "ACTIVE");

        var generic = body(read(learner, "/api/workspace/screens/StudentCertificates").andExpect(status().isOk()));
        assertEquals("PENDING_ISSUE", state(generic, legacy));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE student_id=?", Long.class, learner.id));

        var first = body(read(learner, "/api/workspace/certificates").andExpect(status().isOk()));
        var second = body(read(learner, "/api/workspace/certificates").andExpect(status().isOk()));
        assertEquals(first, second);
        assertEquals(1, first.path("issued").asInt());
        assertEquals(3, first.path("total").asInt());
        assertEquals("ISSUED", state(first, legacy));
        assertEquals(java.util.Set.of("ISSUED", "WITHDRAWN", "IN_PROGRESS"), java.util.Set.copyOf(first.path("items").findValuesAsText("state")));
        assertEquals("ISSUED", first.path("items").get(0).path("state").asText(), "issued certificates are listed first");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE student_id=?", Long.class, learner.id));
        assertEquals("2025-09-20", jdbc.queryForObject("SELECT CAST(completed_on AS VARCHAR) FROM training_certificates WHERE enrollment_id=?", String.class, legacy));
        assertTrue(jdbc.queryForObject("SELECT certificate_number FROM training_certificates WHERE enrollment_id=?", String.class, legacy).startsWith("BKV-2025-"));
    }

    private String state(JsonNode overview, UUID enrollment) {
        for (JsonNode item : overview.path("items")) if (item.path("enrollmentId").asText().equals(enrollment.toString())) return item.path("state").asText();
        return null;
    }

    private User actor(String role, String name) {
        User actor = new User();
        actor.email = UUID.randomUUID() + "@certificates.test";
        actor.fullName = name;
        actor.passwordHash = "fixture";
        actor.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(actor);
    }

    private UUID course(User manager) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,?,?,'Điện tử',4,5,1000,'Thực hành','OPEN',?,20)",
                id, "CERT-" + id.toString().substring(0, 8), "Sửa chữa máy tính Laptop chuyên nghiệp", manager.id);
        return id;
    }

    private UUID classroom(UUID course, User lecturer, User manager) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_classes(id,code,name,course_id,lecturer_id,manager_id,status,capacity) VALUES (?,?,?,?,?,?,'ACTIVE',20)",
                id, "CERT-" + id.toString().substring(0, 8), "Lớp Laptop K1", course, lecturer.id, manager.id);
        return id;
    }

    private UUID enroll(UUID classId, User student, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,?)", id, classId, student.id, status);
        return id;
    }

    private UUID session(UUID classId, OffsetDateTime starts) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room,attendance_finalized) VALUES (?,?,?,?,?,'P-01',TRUE)",
                id, classId, "Buổi học", starts, starts.plusHours(2));
        return id;
    }

    private void attend(UUID session, User student, String status) {
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,?)", UUID.randomUUID(), session, student.id, status);
    }

    private void grades(UUID enrollment, double... scores) {
        OffsetDateTime published = OffsetDateTime.now(ZONE).minusHours(1);
        for (int index = 0; index < scores.length; index++) {
            jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,?,?)",
                    UUID.randomUUID(), enrollment, TESTS.get(index), scores[index], published);
        }
    }

    private ResultActions read(User actor, String path) throws Exception {
        return mvc.perform(get(path).with(user(actor.email).roles(actor.getRoleCode())));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
