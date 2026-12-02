package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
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
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:self_check_in;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "logging.level.root=WARN", "debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SelfCheckInIntegrationTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String CODE_PATTERN = "[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ObjectMapper json;

    @Test
    void lecturersGetOneCodePerSessionAndDayAndCanReplaceIt() throws Exception {
        var teacher = actor("LECTURER");
        var manager = actor("MANAGER");
        UUID classId = classroom(teacher, manager);
        enroll(classId, actor("STUDENT"));
        OffsetDateTime noon = OffsetDateTime.now(ZONE).toLocalDate().atTime(12, 0).atZone(ZONE).toOffsetDateTime();
        UUID today = session(classId, noon, noon.plusHours(2), false);
        UUID tomorrow = session(classId, noon.plusDays(1), noon.plusDays(1).plusHours(2), false);
        UUID finalized = session(classId, noon.minusHours(3), noon.minusHours(1), true);

        var first = body(write(teacher, code(today), Map.of()).andExpect(status().isOk()));
        assertTrue(first.path("available").asBoolean());
        String value = first.path("code").asText();
        assertTrue(value.matches(CODE_PATTERN), value);
        assertEquals(value, body(write(teacher, code(today), Map.of())).path("code").asText());
        read(teacher, code(today)).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(value))
                .andExpect(jsonPath("$.counts.total").value(1)).andExpect(jsonPath("$.counts.attended").value(0));
        var replaced = body(write(teacher, code(today) + "/regenerate", Map.of()).andExpect(status().isOk()));
        assertNotEquals(value, replaced.path("code").asText());
        assertTrue(replaced.path("notice").asText().contains("Đã đổi mã"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM session_check_in_codes WHERE session_id=?", Long.class, today));

        var future = body(write(teacher, code(tomorrow), Map.of()).andExpect(status().isOk()));
        assertFalse(future.path("available").asBoolean());
        assertTrue(future.path("message").asText().contains("chỉ có trong ngày"));
        assertTrue(future.path("code").isNull());
        assertFalse(body(write(teacher, code(finalized), Map.of())).path("available").asBoolean());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM session_check_in_codes WHERE session_id IN (?,?)", Long.class, tomorrow, finalized));

        write(manager, code(today), Map.of()).andExpect(status().isForbidden());
        write(actor("LECTURER"), code(today), Map.of()).andExpect(status().isNotFound());
        read(actor("STUDENT"), code(today)).andExpect(status().isForbidden());
    }

    @Test
    void todaysCodeCannotBeUsedAfterTheSessionIsMovedToAnotherDay() throws Exception {
        var teacher = actor("LECTURER");
        var learner = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        enroll(classId, learner);
        insertSample(learner, face(0));
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        OffsetDateTime midnight = now.toLocalDate().atStartOfDay(ZONE).toOffsetDateTime();
        UUID lesson = session(classId, now, now.plusHours(1), false);
        String value = body(write(teacher, code(lesson), Map.of()).andExpect(status().isOk())).path("code").asText();
        write(learner, "/api/workspace/self-check-in/code", Map.of("code", value)).andExpect(jsonPath("$.outcome").value("OK"));

        jdbc.update("UPDATE training_sessions SET starts_at=?,ends_at=? WHERE id=?", midnight.minusMinutes(30), now.plusHours(1), lesson);
        read(teacher, code(lesson)).andExpect(jsonPath("$.available").value(false));
        write(learner, "/api/workspace/self-check-in/code", Map.of("code", value)).andExpect(jsonPath("$.outcome").value("WRONG_CODE"));
        write(learner, "/api/workspace/self-check-in", checkIn(value, face(0))).andExpect(jsonPath("$.outcome").value("WRONG_CODE"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_attendance WHERE session_id=?", Long.class, lesson));
    }

    @Test
    void learnersCheckInWithTodaysCodeAndOnlyWithTheirOwnFace() throws Exception {
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        assumeTrue(now.toLocalTime().isAfter(LocalTime.of(0, 10)), "the session must start on the current day");
        var teacher = actor("LECTURER");
        var first = actor("STUDENT");
        var second = actor("STUDENT");
        var withoutFace = actor("STUDENT");
        var outsider = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        for (User learner : List.of(first, second, withoutFace)) enroll(classId, learner);
        insertSample(first, face(0));
        insertSample(second, face(1));
        insertSample(outsider, face(2));
        UUID current = session(classId, now.minusMinutes(5), now.plusHours(2), false);
        String value = body(write(teacher, code(current), Map.of())).path("code").asText();
        long version = jdbc.queryForObject("SELECT version FROM training_sessions WHERE id=?", Long.class, current);

        read(first, "/api/workspace/self-check-in").andExpect(status().isOk())
                .andExpect(jsonPath("$.hasFace").value(true))
                .andExpect(jsonPath("$.sessions[0].id").value(current.toString()))
                .andExpect(jsonPath("$.sessions[0].window").value("OPEN"));
        read(withoutFace, "/api/workspace/self-check-in").andExpect(jsonPath("$.hasFace").value(false));

        String wrong = (value.charAt(0) == 'A' ? "B" : "A") + value.substring(1);
        write(first, "/api/workspace/self-check-in/code", Map.of("code", wrong)).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("WRONG_CODE")).andExpect(jsonPath("$.remainingAttempts").value(4));
        String typed = value.substring(0, 3).toLowerCase() + " - " + value.substring(3).toLowerCase();
        write(first, "/api/workspace/self-check-in/code", Map.of("code", typed)).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("OK")).andExpect(jsonPath("$.session.id").value(current.toString()))
                .andExpect(jsonPath("$.attendance").doesNotExist());
        write(first, "/api/workspace/self-check-in/code", Map.of("code", "AB12")).andExpect(status().isBadRequest());

        write(first, "/api/workspace/self-check-in", checkIn(value, face(1))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("FACE_MISMATCH")).andExpect(jsonPath("$.remainingAttempts").value(7));
        write(first, "/api/workspace/self-check-in", checkIn(value, shift(face(0), 0.02))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("CHECKED_IN"))
                .andExpect(jsonPath("$.attendance.status").value("PRESENT"))
                .andExpect(jsonPath("$.attendance.checkInMethod").value("SELF"));
        write(first, "/api/workspace/self-check-in", checkIn(value, face(0))).andExpect(jsonPath("$.outcome").value("ALREADY"));
        assertEquals("SELF", jdbc.queryForObject("SELECT check_in_method FROM training_attendance WHERE session_id=? AND student_id=?", String.class, current, first.id));
        assertEquals(version + 1, jdbc.queryForObject("SELECT version FROM training_sessions WHERE id=?", Long.class, current));
        assertEquals(List.of("ALREADY", "CHECKED_IN", "FACE_MISMATCH", "WRONG_CODE"), jdbc.queryForList(
                "SELECT outcome FROM self_check_in_attempts WHERE student_id=? ORDER BY outcome", String.class, first.id));

        // Someone else's registered face never checks in this learner, even with the right code.
        write(second, "/api/workspace/self-check-in", checkIn(value, face(0))).andExpect(jsonPath("$.outcome").value("FACE_MISMATCH"));
        write(withoutFace, "/api/workspace/self-check-in", checkIn(value, face(0))).andExpect(jsonPath("$.outcome").value("NO_FACE"));
        write(outsider, "/api/workspace/self-check-in/code", Map.of("code", value)).andExpect(jsonPath("$.outcome").value("WRONG_CODE"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training_attendance WHERE session_id=?", Long.class, current));

        read(teacher, code(current)).andExpect(jsonPath("$.counts.attended").value(1)).andExpect(jsonPath("$.counts.selfChecked").value(1));
        read(teacher, "/api/workspace/face/sessions/" + current).andExpect(jsonPath("$.counts.present").value(1));
        write(teacher, "/api/workspace/self-check-in/code", Map.of("code", value)).andExpect(status().isForbidden());
        read(first, "/api/workspace/screens/StudentCheckIn").andExpect(status().isOk()).andExpect(jsonPath("$.hasFace").value(true));
    }

    @Test
    void guessingCodesIsStoppedAfterFiveWrongAttempts() throws Exception {
        var teacher = actor("LECTURER");
        var learner = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        enroll(classId, learner);
        OffsetDateTime noon = OffsetDateTime.now(ZONE).toLocalDate().atTime(12, 0).atZone(ZONE).toOffsetDateTime();
        String value = body(write(teacher, code(session(classId, noon, noon.plusHours(2), false)), Map.of())).path("code").asText();
        String wrong = (value.charAt(0) == 'A' ? "B" : "A") + value.substring(1);
        for (int attempt = 4; attempt >= 0; attempt--) {
            write(learner, "/api/workspace/self-check-in/code", Map.of("code", wrong))
                    .andExpect(jsonPath("$.outcome").value("WRONG_CODE")).andExpect(jsonPath("$.remainingAttempts").value(attempt));
        }
        // Even the right code is refused until the window passes.
        write(learner, "/api/workspace/self-check-in/code", Map.of("code", value)).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
        write(learner, "/api/workspace/self-check-in", checkIn(value, face(0))).andExpect(status().isTooManyRequests());
    }

    @Test
    void lateArrivalsAreMarkedAndRepeatedFaceMismatchesAreStopped() throws Exception {
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        assumeTrue(now.toLocalTime().isAfter(LocalTime.of(0, 40)), "the session must start on the current day");
        var teacher = actor("LECTURER");
        var learner = actor("STUDENT");
        var mismatched = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        enroll(classId, learner);
        enroll(classId, mismatched);
        insertSample(learner, face(0));
        insertSample(mismatched, face(2));
        UUID current = session(classId, now.minusMinutes(30), now.plusHours(1), false);
        String value = body(write(teacher, code(current), Map.of())).path("code").asText();
        // Thirty minutes after the start (grace period 15 minutes) the learner is recorded late.
        write(learner, "/api/workspace/self-check-in", checkIn(value, face(0))).andExpect(jsonPath("$.outcome").value("CHECKED_IN"))
                .andExpect(jsonPath("$.attendance.status").value("LATE"));
        for (int attempt = 0; attempt < 8; attempt++) {
            write(mismatched, "/api/workspace/self-check-in", checkIn(value, face(3))).andExpect(jsonPath("$.outcome").value("FACE_MISMATCH"));
        }
        write(mismatched, "/api/workspace/self-check-in", checkIn(value, face(2))).andExpect(status().isTooManyRequests());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_attendance WHERE session_id=? AND student_id=?", Long.class, current, mismatched.id));
    }

    @Test
    void codesOutsideTheSessionTimeAreNotAccepted() throws Exception {
        LocalDate today = LocalDate.now(ZONE);
        LocalTime time = LocalTime.now(ZONE);
        var teacher = actor("LECTURER");
        var learner = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        enroll(classId, learner);
        insertSample(learner, face(0));
        int checked = 0;
        if (time.isAfter(LocalTime.of(0, 5))) {
            OffsetDateTime start = today.atTime(0, 1).atZone(ZONE).toOffsetDateTime();
            String ended = body(write(teacher, code(session(classId, start, start.plusMinutes(1), false)), Map.of())).path("code").asText();
            write(learner, "/api/workspace/self-check-in/code", Map.of("code", ended)).andExpect(jsonPath("$.outcome").value("ENDED"));
            write(learner, "/api/workspace/self-check-in", checkIn(ended, face(0))).andExpect(jsonPath("$.outcome").value("ENDED"));
            checked++;
        }
        if (time.isBefore(LocalTime.of(23, 20))) {
            OffsetDateTime start = today.atTime(23, 58).atZone(ZONE).toOffsetDateTime();
            String later = body(write(teacher, code(session(classId, start, start.plusMinutes(1), false)), Map.of())).path("code").asText();
            write(learner, "/api/workspace/self-check-in/code", Map.of("code", later)).andExpect(jsonPath("$.outcome").value("NOT_YET"));
            write(learner, "/api/workspace/self-check-in", checkIn(later, face(0))).andExpect(jsonPath("$.outcome").value("NOT_YET"));
            checked++;
        }
        assertTrue(checked > 0);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_attendance WHERE student_id=?", Long.class, learner.id));
    }

    private User actor(String role) {
        User actor = new User();
        actor.email = UUID.randomUUID() + "@self-check-in.test";
        actor.fullName = "Kiểm thử " + role;
        actor.passwordHash = "fixture";
        actor.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(actor);
    }

    private UUID classroom(User teacher, User manager) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_classes(id,code,name,lecturer_id,manager_id,status,capacity) VALUES (?,?,?,?,?,'ACTIVE',20)",
                id, "SELF-" + id.toString().substring(0, 8), "Lớp tự điểm danh", teacher.id, manager.id);
        return id;
    }

    private void enroll(UUID classId, User student) {
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')", UUID.randomUUID(), classId, student.id);
    }

    private UUID session(UUID classId, OffsetDateTime starts, OffsetDateTime ends, boolean finalized) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,attendance_finalized) VALUES (?,?,?,?,?,?)",
                id, classId, "Buổi học", starts, ends, finalized);
        return id;
    }

    private void insertSample(User student, double[] descriptor) {
        ByteBuffer buffer = ByteBuffer.allocate(128 * Float.BYTES);
        for (double value : descriptor) buffer.putFloat((float) value);
        jdbc.update("INSERT INTO face_samples(id,user_id,descriptor,photo,source,created_by) VALUES (?,?,?,?,'UPLOAD',?)",
                UUID.randomUUID(), student.id, buffer.array(), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9}, student.id);
    }

    /** Alternating sign patterns of ±0.1: any two patterns are 1.6 apart. */
    private static double[] face(int pattern) {
        double[] values = new double[128];
        for (int i = 0; i < values.length; i++) {
            boolean positive = switch (pattern) {
                case 0 -> i % 2 == 0;
                case 1 -> i % 4 < 2;
                case 2 -> i % 8 < 4;
                default -> i < 64;
            };
            values[i] = positive ? 0.1 : -0.1;
        }
        return values;
    }

    private static double[] shift(double[] values, double delta) {
        double[] shifted = values.clone();
        for (int i = 0; i < shifted.length; i++) shifted[i] += delta;
        return shifted;
    }

    private static Map<String, Object> checkIn(String code, double[] descriptor) {
        return Map.of("code", code, "descriptor", Arrays.stream(descriptor).boxed().toList());
    }

    private static String code(UUID session) {
        return "/api/workspace/face/sessions/" + session + "/code";
    }

    private ResultActions read(User actor, String path) throws Exception {
        return mvc.perform(get(path).with(user(actor.email).roles(actor.getRoleCode())));
    }

    private ResultActions write(User actor, String path, Object input) throws Exception {
        return mvc.perform(post(path).with(user(actor.email).roles(actor.getRoleCode())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input)));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
