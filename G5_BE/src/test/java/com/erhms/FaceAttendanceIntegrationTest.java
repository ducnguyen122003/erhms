package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:face_attendance;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "logging.level.root=WARN", "debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class FaceAttendanceIntegrationTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, (byte) 0xFF, (byte) 0xD9};
    private static final String PHOTO = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(JPEG);
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ObjectMapper json;

    @Test
    void onlyAdmissionsMayUseRegistrationEvenWithStaleGrants() throws Exception {
        var admissions = actor("HR");
        var student = actor("STUDENT");
        var input = Map.of("samples", List.of(sample(face(0), "UPLOAD")));
        String detail = "/api/workspace/face/students/" + student.id;
        String screen = "/api/workspace/screens/FaceEnrollment";

        read(admissions, detail).andExpect(status().isOk()).andExpect(jsonPath("$.canWrite").value(true));
        read(admissions, screen + "/" + student.id).andExpect(status().isOk()).andExpect(jsonPath("$.canWrite").value(true));

        for (String role : List.of("ADMIN", "LECTURER", "MANAGER", "STUDENT", "ACCOUNTANT", "IT_SUPPORT")) {
            var denied = role.equals("STUDENT") ? student : actor(role);
            jdbc.update("INSERT INTO role_function(role_id,function_code) VALUES (?,'FaceEnrollment')", denied.getRoleId());
            read(denied, "/api/workspace/face/students").andExpect(status().isForbidden());
            read(denied, screen).andExpect(status().isForbidden());
            read(denied, detail).andExpect(status().isForbidden());
            write(denied, samples(student), input).andExpect(status().isForbidden());
        }
        jdbc.update("DELETE FROM role_function WHERE role_id=7 AND function_code='FaceEnrollment'");
        read(admissions, detail).andExpect(status().isForbidden());
        write(admissions, samples(student), input).andExpect(status().isForbidden());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM face_samples WHERE user_id=?", Long.class, student.id));
    }

    @Test
    void registrationFromAdmissionsUsesOnlyTheAccountLinkedToTheAssignedDossier() throws Exception {
        User admissions = actor("HR"), otherAdmissions = actor("HR");
        User student = actor("STUDENT"), otherStudent = actor("STUDENT");
        UUID admission = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO consultation_registrations(id,full_name,phone,email,contact_time,program_name,created_date)
                VALUES (?,?,'0912345678',?,'any','Khóa thực hành',CURRENT_TIMESTAMP)
                """, admission, student.fullName, student.email);
        jdbc.update("""
                INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,profile_student_id,profile_created_at)
                VALUES (?,?,?,'PROFILE_CREATED',?,CURRENT_TIMESTAMP)
                """, UUID.randomUUID(), admission, admissions.id, student.id);
        String context = "?admissionId=" + admission;
        String detail = "/api/workspace/face/students/" + student.id;
        var sampleSet = Map.of("samples", List.of(sample(face(0), "UPLOAD")));

        read(admissions, detail + context).andExpect(status().isOk()).andExpect(jsonPath("$.record.id").value(student.id));
        read(otherAdmissions, detail + context).andExpect(status().isNotFound());
        read(admissions, "/api/workspace/face/students/" + otherStudent.id + context).andExpect(status().isNotFound());
        write(admissions, samples(otherStudent) + context, sampleSet).andExpect(status().isNotFound());
        write(otherAdmissions, samples(student) + context, sampleSet).andExpect(status().isNotFound());
        write(admissions, samples(student) + context, sampleSet).andExpect(status().isOk())
                .andExpect(jsonPath("$.canWrite").value(false));
        read(admissions, "/api/workspace/screens/ListAdmissionApplicationDetail/" + admission)
                .andExpect(status().isOk()).andExpect(jsonPath("$.faceRegistered").value(true));
        write(admissions, samples(student) + context, sampleSet).andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM face_samples WHERE user_id=?", Long.class, otherStudent.id));
    }

    @Test
    void faceRegistrationPlacesTheLearnerInTheClassChosenAtTheAppointment() throws Exception {
        User admissions = actor("HR"), teacher = actor("LECTURER"), manager = actor("MANAGER");
        User learner = actor("STUDENT"), late = actor("STUDENT"), seated = actor("STUDENT");
        UUID chosen = classroom(teacher, manager), full = classroom(teacher, manager);
        jdbc.update("UPDATE training_classes SET capacity=1 WHERE id=?", full);
        enroll(full, seated, "ACTIVE");
        UUID admission = createdProfile(admissions, learner, chosen), lateAdmission = createdProfile(admissions, late, full);
        String detail = "/api/workspace/face/students/" + learner.id + "?admissionId=" + admission;

        read(admissions, detail).andExpect(status().isOk()).andExpect(jsonPath("$.plannedClass.id").value(chosen.toString()));
        var saved = body(write(admissions, samples(learner) + "?admissionId=" + admission, Map.of("samples", List.of(sample(face(0), "UPLOAD"))))
                .andExpect(status().isOk()));
        assertTrue(saved.path("notice").asText().contains("Đã tự động xếp học viên vào lớp FACE-"), saved.path("notice").asText());
        assertEquals(chosen.toString(), saved.path("classes").get(0).path("id").asText());
        assertTrue(saved.path("plannedClass").isNull());
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM training_enrollments WHERE class_id=? AND student_id=?", String.class, chosen, learner.id));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=? AND outcome='CLASS_ASSIGNED'", Long.class, admission));

        // A class that filled up meanwhile does not block the face registration; the class is chosen by hand later.
        var waiting = body(write(admissions, samples(late) + "?admissionId=" + lateAdmission, Map.of("samples", List.of(sample(face(1), "UPLOAD"))))
                .andExpect(status().isOk()));
        assertTrue(waiting.path("notice").asText().contains("đã đủ chỗ"), waiting.path("notice").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_enrollments WHERE student_id=?", Long.class, late.id));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM face_samples WHERE user_id=?", Long.class, late.id));
    }

    private UUID createdProfile(User admissions, User student, UUID preferredClass) {
        UUID admission = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO consultation_registrations(id,full_name,phone,email,contact_time,program_name,created_date,preferred_class_id)
                VALUES (?,?,'0912345678',?,'any','Khóa thực hành',CURRENT_TIMESTAMP,?)
                """, admission, student.fullName, student.email, preferredClass);
        jdbc.update("""
                INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,profile_student_id,profile_created_at)
                VALUES (?,?,?,'PROFILE_CREATED',?,CURRENT_TIMESTAMP)
                """, UUID.randomUUID(), admission, admissions.id, student.id);
        return admission;
    }

    @Test
    void enrollmentListsStudentsAndAcceptsExactlyOneFacePerAccount() throws Exception {
        var teacher = actor("LECTURER");
        var admissions = actor("HR");
        var first = actor("STUDENT");
        var second = actor("STUDENT");
        var outsider = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        enroll(classId, first, "ACTIVE");
        enroll(classId, second, "ACTIVE");

        var list = body(read(admissions, "/api/workspace/face/students?classId=" + classId)
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2)));
        assertEquals(List.of(first.id, second.id).stream().sorted().toList(), ids(list.path("items")));
        assertEquals(0, list.path("stats").get(1).path("value").asLong());
        assertTrue(ids(body(read(admissions, "/api/workspace/face/students?q=" + outsider.email).andExpect(status().isOk()))
                .path("items")).contains(outsider.id));
        read(admissions, "/api/workspace/face/students/" + teacher.id).andExpect(status().isNotFound());

        write(admissions, samples(first), Map.of("samples", List.of(sample(face(0), "UPLOAD"), sample(shift(face(0), 0.02), "CAMERA"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.samples").exists());
        var shortDescriptor = new HashMap<>(sample(face(1), "UPLOAD"));
        shortDescriptor.put("descriptor", list(face(1)).subList(0, 127));
        write(admissions, samples(second), Map.of("samples", List.of(shortDescriptor))).andExpect(status().isBadRequest());
        var png = new HashMap<>(sample(face(1), "UPLOAD"));
        png.put("photo", "data:image/png;base64,iVBORw0KGgo=");
        write(admissions, samples(second), Map.of("samples", List.of(png))).andExpect(status().isBadRequest());

        var registered = body(write(admissions, samples(first), Map.of("samples", List.of(sample(face(0), "UPLOAD"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.samples.length()").value(1))
                .andExpect(jsonPath("$.canWrite").value(false)));
        String sampleId = registered.path("samples").get(0).path("id").asText();
        write(admissions, samples(first), Map.of("samples", List.of(sample(face(0), "CAMERA"))))
                .andExpect(status().isConflict());
        write(admissions, samples(first), Map.of("samples", List.of(sample(face(1), "UPLOAD"))))
                .andExpect(status().isConflict());
        write(admissions, samples(second), Map.of("samples", List.of(sample(shift(face(0), 0.03), "UPLOAD"))))
                .andExpect(status().isConflict());
        write(admissions, samples(second), Map.of("samples", cameraSet(face(1)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.samples.length()").value(5));
        write(admissions, samples(first) + "/delete", Map.of("all", true)).andExpect(status().is4xxClientError());
        assertEquals(sampleId, jdbc.queryForObject("SELECT CAST(id AS VARCHAR) FROM face_samples WHERE user_id=?", String.class, first.id));
        read(admissions, "/api/workspace/face/students?classId=" + classId + "&status=REGISTERED")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2));

        read(admissions, "/api/workspace/face/samples/" + sampleId + "/photo").andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG)).andExpect(content().bytes(JPEG));
        read(teacher, "/api/workspace/face/samples/" + sampleId + "/photo").andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG)).andExpect(content().bytes(JPEG));
        UUID outsiderSample = insertSample(outsider, face(3));
        read(teacher, "/api/workspace/face/samples/" + outsiderSample + "/photo").andExpect(status().isNotFound());
        read(admissions, "/api/workspace/face/samples/" + outsiderSample + "/photo").andExpect(status().isOk());
        read(actor("ADMIN"), "/api/workspace/face/samples/" + outsiderSample + "/photo").andExpect(status().isForbidden());
    }

    @Test
    void cameraRegistrationNeedsFiveAnglesOfTheSamePersonAndKeepsTheirOrder() throws Exception {
        var admissions = actor("HR");
        var student = actor("STUDENT");
        var other = actor("STUDENT");
        var registered = cameraSet(face(2));

        write(admissions, samples(student), Map.of("samples", registered.subList(0, 4))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("đủ 5 góc")));
        var repeated = new ArrayList<>(registered);
        repeated.set(4, registered.get(1));
        write(admissions, samples(student), Map.of("samples", repeated)).andExpect(status().isBadRequest());
        var someoneElse = new ArrayList<>(registered);
        var stranger = new HashMap<>(registered.get(3));
        stranger.put("descriptor", list(shift(face(2), 0.06)));
        someoneElse.set(3, stranger);
        write(admissions, samples(student), Map.of("samples", someoneElse)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("không cùng một khuôn mặt")));
        var mixed = new ArrayList<>(registered);
        var uploaded = new HashMap<>(registered.get(2));
        uploaded.put("source", "UPLOAD");
        mixed.set(2, uploaded);
        write(admissions, samples(student), Map.of("samples", mixed)).andExpect(status().isBadRequest());
        var unknownPose = new HashMap<>(registered.get(4));
        unknownPose.put("pose", "BACK");
        write(admissions, samples(student), Map.of("samples", List.of(registered.get(0), registered.get(1), registered.get(2), registered.get(3), unknownPose)))
                .andExpect(status().isBadRequest());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM face_samples WHERE user_id=?", Long.class, student.id));

        // Shuffled input is stored and listed in capture order, with the frontal photo as the learner's picture.
        var shuffled = new ArrayList<>(registered);
        java.util.Collections.reverse(shuffled);
        var saved = body(write(admissions, samples(student), Map.of("samples", shuffled)).andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value("Đã đăng ký khuôn mặt 5 góc cho học viên.")));
        assertEquals(List.of("FRONT", "LEFT", "RIGHT", "UP", "DOWN"), saved.path("samples").findValuesAsText("pose"));
        String front = saved.path("samples").get(0).path("id").asText();
        var listed = body(read(admissions, "/api/workspace/face/students?q=" + student.email).andExpect(status().isOk()));
        assertEquals(front, listed.path("items").get(0).path("photoId").asText());
        write(admissions, samples(student), Map.of("samples", cameraSet(face(2)))).andExpect(status().isConflict());
        // Any angle that matches an already registered learner is refused.
        write(admissions, samples(other), Map.of("samples", cameraSet(shift(face(2), 0.01)))).andExpect(status().isConflict());
        write(admissions, samples(other), Map.of("samples", List.of(sample(face(3), "UPLOAD")))).andExpect(status().isOk())
                .andExpect(jsonPath("$.samples[0].pose").value("FRONT"));
    }

    @Test
    void existingAccountsWithMultipleSamplesAreReadOnly() throws Exception {
        var admissions = actor("HR");
        var student = actor("STUDENT");
        insertSample(student, face(0));
        insertSample(student, shift(face(0), 0.02));

        read(admissions, "/api/workspace/face/students/" + student.id).andExpect(status().isOk())
                .andExpect(jsonPath("$.samples.length()").value(2)).andExpect(jsonPath("$.canWrite").value(false));
        write(admissions, samples(student), Map.of("samples", List.of(sample(face(0), "UPLOAD"))))
                .andExpect(status().isConflict());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM face_samples WHERE user_id=?", Long.class, student.id));
    }

    @Test
    void checkInRecordsEachLearnerOnceAndRespectsTimingScopeAndFinalization() throws Exception {
        var teacher = actor("LECTURER");
        var manager = actor("MANAGER");
        var first = actor("STUDENT");
        var second = actor("STUDENT");
        UUID classId = classroom(teacher, manager);
        enroll(classId, first, "ACTIVE");
        enroll(classId, second, "ACTIVE");
        insertSample(first, face(0));
        insertSample(second, face(1));
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        UUID current = session(classId, now, false);
        UUID earlier = session(classId, now.toLocalDate().atStartOfDay(ZONE).toOffsetDateTime(), false);
        UUID finalized = session(classId, now, true);
        long version = jdbc.queryForObject("SELECT version FROM training_sessions WHERE id=?", Long.class, current);

        var picker = body(read(teacher, "/api/workspace/face/sessions?date=" + now.toLocalDate()).andExpect(status().isOk()));
        assertTrue(picker.path("items").toString().contains(current.toString()));
        read(teacher, "/api/workspace/face/sessions/" + current).andExpect(status().isOk())
                .andExpect(jsonPath("$.canWrite").value(true)).andExpect(jsonPath("$.counts.registered").value(2))
                .andExpect(jsonPath("$.counts.pending").value(2));

        write(teacher, checkIn(current), probe(shift(face(0), 0.03))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("CHECKED_IN"))
                .andExpect(jsonPath("$.student.studentId").value(first.id))
                .andExpect(jsonPath("$.student.status").value("PRESENT"))
                .andExpect(jsonPath("$.counts.present").value(1));
        var record = jdbc.queryForMap("SELECT status,check_in_method,checked_in_at,face_distance FROM training_attendance WHERE session_id=? AND student_id=?", current, first.id);
        assertEquals("PRESENT", record.get("STATUS"));
        assertEquals("FACE", record.get("CHECK_IN_METHOD"));
        assertNotNull(record.get("CHECKED_IN_AT"));
        assertEquals(version + 1, jdbc.queryForObject("SELECT version FROM training_sessions WHERE id=?", Long.class, current));

        write(teacher, checkIn(current), probe(face(0))).andExpect(jsonPath("$.outcome").value("ALREADY"));
        write(teacher, checkIn(current), probe(face(3))).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("UNKNOWN")).andExpect(jsonPath("$.student").doesNotExist());
        write(teacher, checkIn(current), probe(shift(face(1), 0.05))).andExpect(jsonPath("$.outcome").value("UNKNOWN"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM training_attendance WHERE session_id=?", Long.class, current));

        // Learners scanned after the grace period are late; a lecturer may switch lateness off.
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'ABSENT')", UUID.randomUUID(), earlier, second.id);
        write(teacher, checkIn(earlier), Map.of("descriptor", face(1), "lateAfterMinutes", 0)).andExpect(jsonPath("$.outcome").value("CHECKED_IN"))
                .andExpect(jsonPath("$.student.status").value("LATE"));
        var noLateness = new HashMap<>(probe(face(0)));
        noLateness.put("lateAfterMinutes", null);
        write(teacher, checkIn(earlier), noLateness).andExpect(jsonPath("$.student.status").value("PRESENT"));

        write(teacher, checkIn(finalized), probe(face(0))).andExpect(status().isConflict());
        write(teacher, checkIn(current), Map.of("descriptor", List.of(0.1, 0.2))).andExpect(status().isBadRequest());
        write(actor("LECTURER"), checkIn(current), probe(face(1))).andExpect(status().isNotFound());
        write(manager, checkIn(current), probe(face(1))).andExpect(status().isForbidden());

        // Changing a scanned learner by hand marks the record as manual; unchanged rows keep the face method.
        long latest = jdbc.queryForObject("SELECT version FROM training_sessions WHERE id=?", Long.class, earlier);
        write(teacher, "/api/workspace/screens/ClassAttendance/" + earlier + "/actions/save", Map.of("version", latest, "finalize", false,
                "records", List.of(Map.of("studentId", first.id, "status", "PRESENT", "note", ""),
                        Map.of("studentId", second.id, "status", "EXCUSED", "note", "Có giấy phép")))).andExpect(status().isOk());
        assertEquals("FACE", jdbc.queryForObject("SELECT check_in_method FROM training_attendance WHERE session_id=? AND student_id=?", String.class, earlier, first.id));
        assertEquals("MANUAL", jdbc.queryForObject("SELECT check_in_method FROM training_attendance WHERE session_id=? AND student_id=?", String.class, earlier, second.id));
    }

    @Test
    void lecturerCanViewButCannotRecordOrCorrectAttendanceOutsideTheSessionDay() throws Exception {
        var teacher = actor("LECTURER");
        var learner = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        enroll(classId, learner, "ACTIVE");
        insertSample(learner, face(0));
        var midnight = LocalDate.now(ZONE).atStartOfDay(ZONE).toOffsetDateTime();
        UUID today = session(classId, midnight.plusMinutes(15), false);
        read(teacher, "/api/workspace/screens/ClassAttendance/" + today).andExpect(jsonPath("$.canWrite").value(true));
        read(teacher, "/api/workspace/face/sessions/" + today).andExpect(jsonPath("$.canWrite").value(true));
        write(teacher, "/api/workspace/screens/Attendance_Correction/" + today, Map.of(
                "version", 0, "sessionId", today, "studentId", learner.id, "status", "PRESENT", "note", "Đã đối chiếu"))
                .andExpect(status().isOk());

        for (UUID otherDay : List.of(session(classId, midnight.minusMinutes(15), false), session(classId, midnight.plusDays(1), false))) {
            String attendance = "/api/workspace/screens/ClassAttendance/" + otherDay;
            String correction = "/api/workspace/screens/Attendance_Correction/" + otherDay;
            read(teacher, attendance).andExpect(status().isOk()).andExpect(jsonPath("$.canWrite").value(false))
                    .andExpect(jsonPath("$.related.attendance.length()").value(1));
            read(teacher, correction).andExpect(status().isOk()).andExpect(jsonPath("$.canWrite").value(false));
            read(teacher, "/api/workspace/face/sessions/" + otherDay).andExpect(status().isOk()).andExpect(jsonPath("$.canWrite").value(false));

            for (boolean finalize : List.of(false, true)) {
                write(teacher, attendance + "/actions/save", Map.of("version", 0, "finalize", finalize,
                        "records", List.of(Map.of("studentId", learner.id, "status", "PRESENT"))))
                        .andExpect(status().isConflict());
            }
            write(teacher, correction, Map.of("version", 0, "sessionId", otherDay, "studentId", learner.id,
                    "status", "PRESENT", "note", "Đã đối chiếu")).andExpect(status().isConflict());
            write(teacher, checkIn(otherDay), probe(face(0))).andExpect(status().isConflict());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_attendance WHERE session_id=?", Long.class, otherDay));
            assertEquals(0, jdbc.queryForObject("SELECT version FROM training_sessions WHERE id=?", Long.class, otherDay));
        }
    }

    @Test
    void indistinguishableRegisteredFacesAreNeverGuessed() throws Exception {
        var teacher = actor("LECTURER");
        var first = actor("STUDENT");
        var twin = actor("STUDENT");
        UUID classId = classroom(teacher, actor("MANAGER"));
        enroll(classId, first, "ACTIVE");
        enroll(classId, twin, "ACTIVE");
        insertSample(first, face(0));
        insertSample(twin, shift(face(0), 0.04));
        UUID current = session(classId, OffsetDateTime.now(ZONE), false);
        write(teacher, checkIn(current), probe(shift(face(0), 0.02))).andExpect(jsonPath("$.outcome").value("AMBIGUOUS"))
                .andExpect(jsonPath("$.student").doesNotExist());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM training_attendance WHERE session_id=?", Long.class, current));
    }

    @Test
    void reportFlagsFrequentAbsenceAndExportsExcel() throws Exception {
        var teacher = actor("LECTURER");
        var manager = actor("MANAGER");
        var regular = actor("STUDENT");
        var absent = actor("STUDENT");
        var undecided = actor("STUDENT");
        var withdrawn = actor("STUDENT");
        UUID classId = classroom(teacher, manager);
        enroll(classId, regular, "ACTIVE");
        enroll(classId, absent, "ACTIVE");
        enroll(classId, undecided, "ACTIVE");
        enroll(classId, withdrawn, "WITHDRAWN");
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        List<UUID> sessions = new ArrayList<>();
        for (int day = 4; day >= 1; day--) sessions.add(session(classId, now.minusDays(day), true));
        sessions.add(session(classId, now.plusDays(1), false));
        mark(sessions.get(0), regular, "PRESENT", "FACE");
        mark(sessions.get(1), regular, "PRESENT", "FACE");
        mark(sessions.get(2), regular, "PRESENT", null);
        mark(sessions.get(3), regular, "LATE", "FACE");
        mark(sessions.get(0), absent, "ABSENT", null);
        mark(sessions.get(1), absent, "ABSENT", null);
        mark(sessions.get(2), absent, "PRESENT", null);
        mark(sessions.get(3), absent, "ABSENT", null);
        mark(sessions.get(0), undecided, "PRESENT", null);
        mark(sessions.get(1), undecided, "EXCUSED", null);

        var report = body(read(teacher, "/api/workspace/attendance-report/" + classId).andExpect(status().isOk()));
        var summary = report.path("summary");
        assertEquals(3, summary.path("students").asLong());
        assertEquals(1, summary.path("withdrawn").asLong());
        // Attendance no longer fails anyone: three absences only flag the learner for reminders.
        assertEquals(2, summary.path("regular").asLong());
        assertEquals(1, summary.path("frequentAbsence").asLong());
        assertEquals(3, summary.path("reminderLevel").asLong());
        assertEquals(0, summary.path("remindersSent").asLong());
        assertEquals(5, summary.path("totalSessions").asLong());
        assertEquals(4, summary.path("heldSessions").asLong());
        assertEquals(3, summary.path("faceCheckIns").asLong());
        assertFalse(summary.path("complete").asBoolean());
        Map<Long, JsonNode> byStudent = new HashMap<>();
        report.path("students").forEach(row -> byStudent.put(row.path("studentId").asLong(), row));
        assertEquals("REGULAR", byStudent.get(regular.id).path("result").asText());
        assertEquals(80.0, byStudent.get(regular.id).path("attendanceRate").asDouble());
        assertEquals("FREQUENT_ABSENCE", byStudent.get(absent.id).path("result").asText());
        assertEquals(3, byStudent.get(absent.id).path("absent").asLong());
        assertEquals(0, byStudent.get(absent.id).path("pending").asLong());
        assertEquals("REGULAR", byStudent.get(undecided.id).path("result").asText());
        assertEquals("WITHDRAWN", byStudent.get(withdrawn.id).path("result").asText());
        var firstSession = report.path("sessions").get(0);
        assertEquals(2, firstSession.path("present").asLong());
        assertEquals(1, firstSession.path("absent").asLong());
        assertEquals(0, firstSession.path("pending").asLong());
        assertTrue(report.path("sessions").get(4).path("pending").isNull());

        read(teacher, "/api/workspace/attendance-report").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(classId.toString()))
                .andExpect(jsonPath("$.items[0].heldSessions").value(4)).andExpect(jsonPath("$.items[0].studentCount").value(4));
        var file = read(manager, "/api/workspace/attendance-report/" + classId + "/export").andExpect(status().isOk())
                .andReturn().getResponse();
        assertTrue(file.getHeader("Content-Disposition").contains(".xlsx"));
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(file.getContentAsByteArray()))) {
            var sheet = workbook.getSheet("Hoc vien");
            assertTrue(sheet.getRow(0).getCell(0).getStringCellValue().contains("THỐNG KÊ CHUYÊN CẦN"));
            boolean found = false;
            for (var row : sheet) {
                if (row.getCell(2) != null && regular.fullName.equals(row.getCell(2).getStringCellValue())) {
                    assertEquals("Đi học đều", row.getCell(10).getStringCellValue());
                    assertEquals(0, row.getCell(11).getNumericCellValue());
                    found = true;
                }
            }
            assertTrue(found);
            assertEquals(5, workbook.getSheet("Buoi hoc").getLastRowNum() - 2);
        }
        read(actor("LECTURER"), "/api/workspace/attendance-report/" + classId).andExpect(status().isNotFound());
        read(actor("STUDENT"), "/api/workspace/attendance-report").andExpect(status().isForbidden());
    }

    private User actor(String role) {
        User actor = new User();
        actor.email = UUID.randomUUID() + "@face.test";
        actor.fullName = "Kiểm thử " + role + " " + UUID.randomUUID().toString().substring(0, 6);
        actor.passwordHash = "fixture";
        actor.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(actor);
    }

    private UUID classroom(User teacher, User manager) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_classes(id,code,name,lecturer_id,manager_id,status,capacity) VALUES (?,?,?,?,?,'ACTIVE',20)",
                id, "FACE-" + id.toString().substring(0, 8), "Lớp điểm danh khuôn mặt", teacher.id, manager.id);
        return id;
    }

    private void enroll(UUID classId, User student, String status) {
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,?)", UUID.randomUUID(), classId, student.id, status);
    }

    private UUID session(UUID classId, OffsetDateTime starts, boolean finalized) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,attendance_finalized) VALUES (?,?,?,?,?,?)",
                id, classId, "Buổi " + starts.toLocalDate(), starts, starts.plusHours(2), finalized);
        return id;
    }

    private void mark(UUID session, User student, String status, String method) {
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status,check_in_method) VALUES (?,?,?,?,?)",
                UUID.randomUUID(), session, student.id, status, method);
    }

    private UUID insertSample(User student, double[] descriptor) {
        UUID id = UUID.randomUUID();
        ByteBuffer buffer = ByteBuffer.allocate(128 * Float.BYTES);
        for (double value : descriptor) buffer.putFloat((float) value);
        jdbc.update("INSERT INTO face_samples(id,user_id,descriptor,photo,source,created_by) VALUES (?,?,?,?,'UPLOAD',?)",
                id, student.id, buffer.array(), JPEG, student.id);
        return id;
    }

    /** Alternating sign patterns of ±0.1: any two patterns are 1.6 apart; shifting all values by d moves 11.3·d. */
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

    private static List<Double> list(double[] values) {
        return Arrays.stream(values).boxed().toList();
    }

    private static Map<String, Object> sample(double[] descriptor, String source) {
        return Map.of("descriptor", list(descriptor), "photo", PHOTO, "source", source, "score", 0.92);
    }

    /** The five angles of a guided camera registration: nearly the same face, as the real capture produces. */
    private static List<Map<String, Object>> cameraSet(double[] front) {
        List<Map<String, Object>> set = new ArrayList<>();
        String[] poses = {"FRONT", "LEFT", "RIGHT", "UP", "DOWN"};
        for (int index = 0; index < poses.length; index++) {
            var item = new HashMap<>(sample(shift(front, 0.004 * index), "CAMERA"));
            item.put("pose", poses[index]);
            set.add(item);
        }
        return set;
    }

    private static Map<String, Object> probe(double[] descriptor) {
        return Map.of("descriptor", list(descriptor));
    }

    private static String samples(User student) {
        return "/api/workspace/face/students/" + student.id + "/samples";
    }

    private static String checkIn(UUID session) {
        return "/api/workspace/face/sessions/" + session + "/check-in";
    }

    private List<Long> ids(JsonNode items) {
        List<Long> ids = new ArrayList<>();
        items.forEach(item -> ids.add(item.path("id").asLong()));
        return ids.stream().sorted().toList();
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
