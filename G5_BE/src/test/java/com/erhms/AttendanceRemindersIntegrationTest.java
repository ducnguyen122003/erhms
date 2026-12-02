package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.AttendanceReminders;
import com.erhms.workspace.CourseCompletion;
import com.erhms.workspace.WorkflowData;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:attendance_reminders;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "logging.level.root=WARN", "debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AttendanceRemindersIntegrationTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ObjectMapper json;
    @Autowired WorkflowData workflowData;
    @Autowired CourseCompletion completion;
    @Autowired PlatformTransactionManager transactionManager;

    @Test
    void learnersGetOneReminderAtThreeFourAndFiveAbsencesAndStillCompleteTheCourse() throws Exception {
        var lecturer = actor("LECTURER", "Giảng viên");
        var manager = actor("MANAGER", "Quản lý");
        var frequent = actor("STUDENT", "Nguyễn Văn Vắng");
        var excused = actor("STUDENT", "Trần Có Phép");
        var regular = actor("STUDENT", "Lê Đi Đều");
        UUID classId = classroom(lecturer, manager);
        UUID frequentEnrollment = enroll(classId, frequent);
        enroll(classId, excused);
        enroll(classId, regular);
        OffsetDateTime start = OffsetDateTime.now(ZONE).toLocalDate().atStartOfDay(ZONE).toOffsetDateTime();
        List<UUID> sessions = new ArrayList<>();
        for (int index = 0; index < 7; index++) sessions.add(session(classId, start, "Buổi " + (index + 1)));
        var sender = mock(JavaMailSender.class);
        var mailer = new AttendanceReminders(workflowData, transactionManager, sender, "smtp@example.test", new int[]{5, 3, 4});

        UUID upcoming = session(classId, OffsetDateTime.now(ZONE).plusDays(2), "Buổi 8 sắp tới");
        // Reminder rows after each finalized session: none for 1–2 absences, one per level at 3, 4 and 5, none after.
        List<Integer> expectedLevels = List.of(0, 0, 1, 2, 3, 3, 3);
        for (int index = 0; index < sessions.size(); index++) {
            finalize(lecturer, sessions.get(index), Map.of(frequent, index < 6 ? "ABSENT" : "PRESENT", excused, "EXCUSED", regular, "PRESENT"));
            assertEquals(expectedLevels.get(index), reminders(frequent), "after session " + (index + 1));
            if (index == 2) {
                // The third absence: one e-mail listing the three missed sessions and the next class.
                mailer.deliverPending();
                verify(sender).send(argThat((SimpleMailMessage message) -> message.getTo()[0].equals(frequent.email)
                        && message.getSubject().contains("Nhắc nhở đi học")
                        && message.getText().contains("bạn đã vắng 3 buổi")
                        && message.getText().contains("Buổi 1") && message.getText().contains("Buổi 3")
                        && message.getText().contains("Buổi học tiếp theo") && message.getText().contains("Buổi 8 sắp tới")));
                assertEquals("SENT", jdbc.queryForObject("SELECT email_status FROM attendance_reminders WHERE student_id=? AND absences=3", String.class, frequent.id));
            }
        }
        assertEquals(List.of(3, 4, 5), jdbc.queryForList("SELECT absences FROM attendance_reminders WHERE student_id=? ORDER BY absences", Integer.class, frequent.id));
        assertEquals(0, reminders(excused), "excused absences are not reminded");
        assertEquals(0, reminders(regular));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM user_notifications WHERE recipient_id=? AND title='Nhắc nhở đi học đầy đủ'", Integer.class, frequent.id));

        // Delivery failures stay queued and are retried later rather than lost.
        doThrow(new MailSendException("SMTP down")).when(sender).send(any(SimpleMailMessage.class));
        mailer.deliverPending();
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM attendance_reminders WHERE student_id=? AND email_status='FAILED'", Integer.class, frequent.id));
        jdbc.update("UPDATE attendance_reminders SET email_attempted_at=? WHERE student_id=?", OffsetDateTime.now().minusMinutes(10), frequent.id);
        doNothing().when(sender).send(any(SimpleMailMessage.class));
        mailer.deliverPending();
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM attendance_reminders WHERE student_id=? AND email_status='SENT'", Integer.class, frequent.id));

        // Six absences out of seven no longer stop the learner from completing the course.
        jdbc.update("DELETE FROM training_sessions WHERE id=?", upcoming);
        for (int index = 0; index < sessions.size(); index++) {
            OffsetDateTime historicalStart = start.minusDays(sessions.size() - index);
            jdbc.update("UPDATE training_sessions SET starts_at=?,ends_at=? WHERE id=?", historicalStart, historicalStart.plusHours(2), sessions.get(index));
        }
        grades(frequentEnrollment, 7, 7, 7);
        assertEquals(1, completion.sweep());
        assertNotNull(jdbc.queryForObject("SELECT academic_completed_at FROM training_enrollments WHERE id=?", Object.class, frequentEnrollment));
    }

    @Test
    void reminderLevelIsTheHighestConfiguredLevelReached() throws Exception {
        var method = AttendanceReminders.class.getDeclaredMethod("level", int[].class, long.class);
        method.setAccessible(true);
        int[] levels = {3, 5};
        assertEquals(0, method.invoke(null, levels, 2L));
        assertEquals(3, method.invoke(null, levels, 3L));
        assertEquals(3, method.invoke(null, levels, 4L));
        assertEquals(5, method.invoke(null, levels, 9L));
    }

    private int reminders(User student) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_reminders WHERE student_id=?", Integer.class, student.id);
    }

    private void finalize(User lecturer, UUID session, Map<User, String> statuses) throws Exception {
        List<Map<String, Object>> records = new ArrayList<>();
        statuses.forEach((student, value) -> records.add(Map.of("studentId", student.id, "status", value, "note", "")));
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("version", 0);
        input.put("records", records);
        input.put("finalize", true);
        write(lecturer, "/api/workspace/screens/ClassAttendance/" + session + "/actions/save", input).andExpect(status().isOk());
    }

    private User actor(String role, String name) {
        User actor = new User();
        actor.email = UUID.randomUUID() + "@reminders.test";
        actor.fullName = name;
        actor.passwordHash = "fixture";
        actor.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(actor);
    }

    private UUID classroom(User lecturer, User manager) {
        UUID course = UUID.randomUUID(), id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,?,?,'Điện tử',4,7,1000,'Thực hành','OPEN',?,20)",
                course, "REM-" + course.toString().substring(0, 8), "Sửa chữa laptop", manager.id);
        jdbc.update("INSERT INTO training_classes(id,code,name,course_id,lecturer_id,manager_id,status,capacity) VALUES (?,?,?,?,?,?,'ACTIVE',20)",
                id, "REM-" + id.toString().substring(0, 8), "Lớp nhắc chuyên cần", course, lecturer.id, manager.id);
        return id;
    }

    private UUID enroll(UUID classId, User student) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')", id, classId, student.id);
        return id;
    }

    private UUID session(UUID classId, OffsetDateTime starts, String title) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room) VALUES (?,?,?,?,?,'P-01')",
                id, classId, title, starts, starts.plusHours(2));
        return id;
    }

    private void grades(UUID enrollment, double... scores) {
        List<String> titles = List.of("Điểm kiểm tra lần 1", "Điểm kiểm tra lần 2", "Điểm kiểm tra cuối kỳ");
        for (int index = 0; index < scores.length; index++) {
            jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,?,?)",
                    UUID.randomUUID(), enrollment, titles.get(index), scores[index], OffsetDateTime.now().minusHours(1));
        }
    }

    private ResultActions write(User actor, String path, Object input) throws Exception {
        return mvc.perform(post(path).with(user(actor.email).roles(actor.getRoleCode())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input)));
    }
}
