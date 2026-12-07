package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.EnrollmentCourses;
import com.erhms.workspace.FixedCourseCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:consultation_outcomes;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","logging.level.root=WARN","debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdmissionConsultationIntegrationTest {
    private static final String NOTIFICATIONS = "/api/workspace/screens/ListNotification";
    private static final String CONSULTATION_DETAIL = "ListAdmissionApplicationDetail";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired ObjectMapper json;
    User hr;
    UUID admission;

    User actor(String role) {
        var user=new User();user.email=UUID.randomUUID()+"@outcomes.test";user.fullName="Kiểm thử tư vấn";user.passwordHash="fixture";user.role=roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(user);
    }
    @BeforeEach void setup() {
        hr=actor("HR");admission=UUID.randomUUID();
        jdbc.update("INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,contact_time,created_date) VALUES (?,'Học viên thử nghiệm','0912345678',?,'Nghề điện','any',CURRENT_TIMESTAMP)",admission,UUID.randomUUID()+"@gmail.com");
    }
    Map<String,Object> input(String outcome) {
        var input=new LinkedHashMap<String,Object>();input.put("version",0);input.put("channel","PHONE");input.put("status",outcome);input.put("notes","");input.put("appointmentAt","");input.put("documentDueOn","");input.put("discontinuationReason","");return input;
    }
    ResultActions save(User actor,Map<String,Object> input)throws Exception {
        return mvc.perform(post("/api/workspace/screens/AdmissionConsultation/"+admission).with(user(actor.email).roles(actor.getRoleCode())).with(csrf()).contentType("application/json").content(json.writeValueAsString(input)));
    }
    JsonNode detail()throws Exception {
        return json.readTree(mvc.perform(get("/api/workspace/screens/ListAdmissionApplicationDetail/"+admission).with(user(hr.email).roles("HR"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test void websiteRegistrationNotifiesEligibleAdmissionsStaffAndOpensTheNewRecord() throws Exception {
        User otherHr = actor("HR");
        User lockedHr = actor("HR");
        User disabledHr = actor("HR");
        User accountant = actor("ACCOUNTANT");
        jdbc.update("UPDATE m_user SET account_locked=TRUE WHERE user_id=?", lockedHr.id);
        jdbc.update("UPDATE m_user SET account_enabled=FALSE WHERE user_id=?", disabledHr.id);
        var input = publicConsultation();

        String registrationId = register(input);

        for (User recipient : List.of(hr, otherHr)) {
            var response = mvc.perform(get(NOTIFICATIONS).param("status", "UNREAD").with(user(recipient.email).roles("HR")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].title").value("Có học viên muốn nhận tư vấn"))
                    .andExpect(jsonPath("$.items[0].targetScreen").value(CONSULTATION_DETAIL))
                    .andExpect(jsonPath("$.items[0].targetId").value(registrationId))
                    .andReturn().getResponse();
            var notice = json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("items").get(0);
            assertTrue(notice.path("senderId").isNull());
            String content = notice.path("content").asText();
            assertTrue(content.contains(input.get("fullName")));
            assertTrue(content.contains(input.get("program_name")));
            assertFalse(content.contains(input.get("email")));
            assertFalse(content.contains(input.get("phone")));

            mvc.perform(get("/api/workspace/screens/" + notice.path("targetScreen").asText() + "/" + notice.path("targetId").asText())
                            .with(user(recipient.email).roles("HR")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.record.id").value(registrationId))
                    .andExpect(jsonPath("$.record.status").value("NEW"));
        }
        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*) FROM user_notifications WHERE target_id=? AND recipient_id IN (?,?,?)
                """, Long.class, registrationId, lockedHr.id, disabledHr.id, accountant.id));
    }

    @Test void invalidRegistrationAndMissingDetailPermissionDoNotNotifyAdmissionsStaff() throws Exception {
        var invalid = new LinkedHashMap<>(publicConsultation());
        invalid.remove("phone");
        submitConsultation(invalid).andExpect(status().isBadRequest());
        mvc.perform(get(NOTIFICATIONS).param("status", "UNREAD").with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));

        jdbc.update("DELETE FROM role_function WHERE role_id=? AND function_code=?", hr.getRoleId(), CONSULTATION_DETAIL);
        String registrationId = register(publicConsultation());
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM consultation_registrations WHERE id=?",
                Long.class, UUID.fromString(registrationId)));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM user_notifications WHERE target_id=?",
                Long.class, registrationId));
    }

    @Test void publicConsultationAcceptsGmailAndRejectsOtherDomains() throws Exception {
        var input = new LinkedHashMap<>(publicConsultation());
        for (String email : List.of("learner@example.com", "learner@gmail.com.example")) {
            input.put("email", email);
            submitConsultation(input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.email").exists());
        }
        input.put("email", " Learner+trial@GMAIL.COM ");
        submitConsultation(input).andExpect(status().isCreated());
        input.remove("email");
        submitConsultation(input).andExpect(status().isCreated());
    }

    private static Map<String, String> publicConsultation() {
        return Map.of("fullName", "Học viên đăng ký tư vấn", "phone", "0912345678", "email", "learner@gmail.com",
                "program_name", "Nghề sửa chữa máy tính", "contactTime", "any");
    }

    private String register(Map<String, String> input) throws Exception {
        var response = submitConsultation(input).andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("id").asText();
    }

    private ResultActions submitConsultation(Map<String, String> input) throws Exception {
        return mvc.perform(post("/api/public/consultations").with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(input)));
    }

    @Test void consultationSavesCourseEmailAndAppointmentTogetherAndCanCloseTheRecord()throws Exception {
        String originalEmail=detail().path("record").path("email").asText();
        var consultation=mvc.perform(get("/api/workspace/screens/AdmissionConsultation/"+admission).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.options.enrollmentCourses.length()").value(4))
                .andReturn().getResponse();
        var courses=json.readTree(consultation.getContentAsString(StandardCharsets.UTF_8)).path("options").path("enrollmentCourses");
        String course=courses.get(0).asText();
        var booking=input("DOCUMENT_APPOINTMENT");
        booking.put("email","new.admission@gmail.com");
        booking.put("enrollmentCourse","Khóa không có trong danh mục");
        booking.put("documentDueOn","2026-12-20");
        save(hr,booking).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.enrollmentCourse").exists());
        assertEquals(originalEmail,detail().path("record").path("email").asText());

        booking.put("enrollmentCourse",course);
        save(hr,booking).andExpect(status().isOk());
        var appointment=detail().path("record");
        assertEquals("new.admission@gmail.com",appointment.path("email").asText());
        assertEquals(course,appointment.path("enrollmentCourse").asText());
        assertEquals("2026-12-20",appointment.path("documentDueOn").asText());
        var bookmarked=mvc.perform(get("/api/workspace/screens/AdmissionConsultation/"+admission).with(user(hr.email).roles("HR")));
        bookmarked.andExpect(status().isOk()).andExpect(jsonPath("$.canWrite").value(false));
        assertFalse(detail().path("canConsult").asBoolean());
        assertTrue(detail().path("canSubmitProfile").asBoolean());
        booking.put("version",appointment.path("version").asLong());
        save(hr,booking).andExpect(status().isConflict());

        var cancel=input("NOT_PROCEEDING");
        cancel.put("version",appointment.path("version").asInt());
        cancel.put("email","discarded@gmail.com");
        cancel.put("enrollmentCourse",courses.get(1).asText());
        save(hr,cancel).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.discontinuationReason").exists());
        cancel.put("discontinuationReason","Học viên không còn quan tâm");
        save(hr,cancel).andExpect(status().isOk());
        var closed=detail();
        assertEquals("NOT_PROCEEDING",closed.path("record").path("status").asText());
        assertEquals("new.admission@gmail.com",closed.path("record").path("email").asText());
        assertEquals(course,closed.path("record").path("enrollmentCourse").asText());
        assertTrue(closed.path("record").path("documentDueOn").isNull());
        assertFalse(closed.path("canSubmitProfile").asBoolean());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=? AND outcome='DOCUMENT_APPOINTMENT'",Integer.class,admission));
        assertFalse(closed.path("canConsult").asBoolean());
        assertFalse(closed.path("canEditCourse").asBoolean());
        assertFalse(closed.path("canEditEmail").asBoolean());
        assertEquals("Học viên không còn quan tâm",jdbc.queryForObject(
                "SELECT discontinuation_reason FROM consultation_notes WHERE consultation_id=? AND outcome='NOT_PROCEEDING'",
                String.class,admission));
    }

    @Test void furtherCounsellingRequiresContentAndSupportsAnOptionalCallback()throws Exception {
        var input=input("NEEDS_COUNSELING");save(hr,input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.notes").exists());
        input.put("notes","Cần giải đáp thêm về học phí");save(hr,input).andExpect(status().isOk());
        assertEquals("NEEDS_COUNSELING",detail().path("record").path("status").asText());assertTrue(detail().path("record").path("appointmentAt").isNull());
        input.put("appointmentAt","2026-12-15T01:30:00Z");input.put("documentDueOn","2026-12-20");input.put("discontinuationReason","Nội dung cũ");
        save(hr,input).andExpect(status().isOk());var record=detail().path("record");
        assertEquals("2026-12-15T01:30:00Z",record.path("appointmentAt").asText());assertTrue(record.path("documentDueOn").isNull());assertTrue(record.path("discontinuationReason").isNull());
        // Further counselling is not a document appointment, so no documents can be uploaded yet.
        assertFalse(detail().path("canSubmitProfile").asBoolean());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=? AND outcome='NEEDS_COUNSELING'",Integer.class,admission));
    }

    @Test void appointmentOffersWeeklyPlansAndSavesOnlyAClassFromTheRegisteredCourse()throws Exception {
        long manager=actor("MANAGER").id;
        UUID laptopCourse=FixedCourseCatalog.IDS.get(0), pcCourse=FixedCourseCatalog.IDS.get(1);
        String laptopClass=ClassPlanTestFixtures.withClass(jdbc,manager,Map.of("courseId",laptopCourse,"consultationId",admission)).get("classId").toString();
        String pcClass=ClassPlanTestFixtures.withClass(jdbc,manager,Map.of("courseId",pcCourse,"consultationId",admission)).get("classId").toString();
        jdbc.update("UPDATE training_classes SET weekdays='1,3,5' WHERE id=?",UUID.fromString(laptopClass));

        var response=mvc.perform(get("/api/workspace/screens/AdmissionConsultation/"+admission).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andReturn().getResponse();
        var choices=json.readTree(response.getContentAsString(StandardCharsets.UTF_8)).path("options").path("appointmentClasses");
        var laptop=choices.findParents("id").stream().filter(row->row.path("id").asText().equals(laptopClass)).findFirst().orElseThrow();
        assertEquals(List.of(1,3,5),json.convertValue(laptop.path("weekdays"),List.class));
        assertEquals("08:00",laptop.path("startTime").asText().substring(0,5));

        var booking=input("DOCUMENT_APPOINTMENT");
        booking.put("documentDueOn","2026-12-20");booking.put("enrollmentCourse",EnrollmentCourses.NAMES.get(0));booking.put("preferredClassId",pcClass);
        save(hr,booking).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.preferredClassId").exists());
        assertTrue(detail().path("record").path("enrollmentCourse").isNull());
        booking.put("preferredClassId",laptopClass);save(hr,booking).andExpect(status().isOk());
        var booked=detail().path("record");
        assertEquals(laptopClass,booked.path("preferredClassId").asText());
        assertTrue(booked.path("preferredClassName").asText().contains(laptopClass));

        var followup=input("NEEDS_COUNSELING");
        followup.put("version",booked.path("version").asLong());followup.put("notes","Học viên hỏi về lịch học");
        followup.put("enrollmentCourse",EnrollmentCourses.NAMES.get(1));followup.put("preferredClassId",pcClass);
        save(hr,followup).andExpect(status().isConflict());
        assertEquals(laptopClass,detail().path("record").path("preferredClassId").asText());
        assertEquals(EnrollmentCourses.NAMES.get(0),detail().path("record").path("enrollmentCourse").asText());
    }

    @Test void documentAppointmentRequiresADateAndDoesNotRequireConsultationNotes()throws Exception {
        var input=input("DOCUMENT_APPOINTMENT");input.put("appointmentAt","2026-12-15T01:30:00Z");
        save(hr,input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.documentDueOn").exists());
        input.put("documentDueOn","invalid-date");save(hr,input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.documentDueOn").exists());
        input.put("documentDueOn","2026-12-20");save(hr,input).andExpect(status().isOk());
        var view=detail();assertTrue(view.path("canSubmitProfile").asBoolean());assertEquals("2026-12-20",view.path("record").path("documentDueOn").asText());
        assertTrue(view.path("record").path("appointmentAt").isNull());assertTrue(view.path("record").path("notes").isNull());
        assertEquals("2026-12-20",view.path("related").path("history").get(0).path("documentDueOn").asText());
        assertTrue(view.path("related").path("history").get(0).path("content").asText().contains("20/12/2026"));
    }

    @Test void discontinuationRequiresItsOwnReasonAndPreservesTheEarlierConsultationHistory()throws Exception {
        var first=input("NEEDS_COUNSELING");first.put("notes","Đã tư vấn ngành học");first.put("appointmentAt","2026-12-15T01:30:00Z");save(hr,first).andExpect(status().isOk());
        var stopped=input("NOT_PROCEEDING");stopped.put("notes","Nội dung tư vấn không thay thế lý do");
        save(hr,stopped).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.discontinuationReason").exists());
        stopped.put("discontinuationReason","Đã chọn chương trình học khác");stopped.put("documentDueOn","2026-12-20");stopped.put("appointmentAt","2026-12-15T01:30:00Z");
        save(hr,stopped).andExpect(status().isOk());var view=detail();
        assertEquals("NOT_PROCEEDING",view.path("record").path("status").asText());assertEquals(stopped.get("discontinuationReason"),view.path("record").path("discontinuationReason").asText());
        assertTrue(view.path("record").path("notes").isNull());assertTrue(view.path("record").path("appointmentAt").isNull());assertTrue(view.path("record").path("documentDueOn").isNull());assertFalse(view.path("canSubmitProfile").asBoolean());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=? AND outcome='NEEDS_COUNSELING' AND appointment_at IS NOT NULL",Integer.class,admission));
        assertEquals(stopped.get("discontinuationReason"),jdbc.queryForObject("SELECT content FROM consultation_notes WHERE consultation_id=? AND outcome='NOT_PROCEEDING'",String.class,admission));
    }

    @Test void permissionsVersionsAndAutomaticStagesRemainProtected()throws Exception {
        var input=input("NEEDS_COUNSELING");input.put("notes","Cần tư vấn thêm về lịch học");save(hr,input).andExpect(status().isOk());
        save(actor("HR"),input).andExpect(status().isNotFound());save(actor("MANAGER"),input).andExpect(status().isForbidden());
        input.put("version",1);save(hr,input).andExpect(status().isConflict());input.put("version",0);
        for(String outcome:new String[]{"CONTACTED","APPOINTMENT","CLOSED","PROFILE_PENDING","PROFILE_CREATED","CONTRACTED"}) {
            input.put("status",outcome);save(hr,input).andExpect(status().isBadRequest());
        }
        input.put("status","NEEDS_COUNSELING");
        mvc.perform(post("/api/workspace/screens/AdmissionConsultation/"+admission).with(user(hr.email).roles("HR")).contentType("application/json").content(json.writeValueAsString(input))).andExpect(status().isForbidden());
    }

    @Test void profilesAlreadySentToTheManagerCannotRecordMoreConsultations()throws Exception {
        var appointment=input("DOCUMENT_APPOINTMENT");appointment.put("documentDueOn","2026-12-20");save(hr,appointment).andExpect(status().isOk());
        jdbc.update("UPDATE consultation_followups SET status='PROFILE_PENDING' WHERE consultation_id=?",admission);
        var notes=input("PROFILE_PENDING");notes.put("notes","Đã nhắc học viên bổ sung giấy tờ");save(hr,notes).andExpect(status().isConflict());
        assertFalse(detail().path("canConsult").asBoolean());assertTrue(detail().path("canEditProfile").asBoolean());
        assertEquals("2026-12-20",detail().path("record").path("documentDueOn").asText());
        notes.put("version",1);notes.put("status","NEEDS_COUNSELING");save(hr,notes).andExpect(status().isConflict());
    }

    @Test void emptyEmailOnANewConsultationPreservesTheProfileEmailAndNewNotesAreSavedSeparately()throws Exception {
        String originalEmail=jdbc.queryForObject("SELECT email FROM consultation_registrations WHERE id=?",String.class,admission);
        var first=input("NEEDS_COUNSELING");first.put("notes","Lượt một: cần hỏi gia đình");first.put("appointmentAt","2026-12-15T01:30:00Z");save(hr,first).andExpect(status().isOk());
        var next=input("DOCUMENT_APPOINTMENT");next.put("email","   ");next.put("documentDueOn","2026-12-20");save(hr,next).andExpect(status().isOk());
        var view=detail();assertEquals(originalEmail,view.path("record").path("email").asText());
        assertTrue(view.path("record").path("notes").isNull());assertTrue(view.path("record").path("appointmentAt").isNull());
        assertEquals("DOCUMENT_APPOINTMENT",view.path("record").path("status").asText());assertFalse(view.path("canConsult").asBoolean());
        assertEquals(2,view.path("related").path("history").size());
        assertEquals("Lượt một: cần hỏi gia đình",jdbc.queryForObject("SELECT content FROM consultation_notes WHERE consultation_id=? AND outcome='NEEDS_COUNSELING'",String.class,admission));
    }

    @Test void admissionDetailWarnsAboutExistingAccountsAndRechecksAfterAnEmailChange()throws Exception {
        var initial=detail().path("record");
        String email=initial.path("email").asText();
        assertFalse(initial.path("emailHasAccount").asBoolean(true));

        User existing=actor("STUDENT");
        jdbc.update("UPDATE m_user SET email=?,account_enabled=FALSE,account_locked=TRUE WHERE user_id=?",
                " " + email.toUpperCase(Locale.ROOT) + " ",existing.id);
        assertTrue(detail().path("record").path("emailHasAccount").asBoolean());

        assertTrue(detail().path("canEditEmail").asBoolean());
        String updatePath="/api/workspace/screens/ListAdmissionApplicationDetail/" + admission + "/actions/update-email";
        var edit=Map.of("email","new-"+email,"version",0);
        mvc.perform(post(updatePath).with(user(hr.email).roles("HR")).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(edit))).andExpect(status().isOk());
        var record=detail().path("record");
        assertEquals("new-" + email,record.path("email").asText());
        assertFalse(record.path("emailHasAccount").asBoolean(true));
        assertEquals("NEW",record.path("status").asText());
        assertEquals(0,detail().path("related").path("history").size());

        mvc.perform(post(updatePath).with(user(hr.email).roles("HR")).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(edit))).andExpect(status().isConflict());
        jdbc.update("UPDATE consultation_followups SET forwarded_at=CURRENT_TIMESTAMP WHERE consultation_id=?",admission);
        assertFalse(detail().path("canEditEmail").asBoolean(true));

        User otherHr=actor("HR");
        mvc.perform(get("/api/workspace/screens/ListAdmissionApplicationDetail/" + admission)
                .with(user(otherHr.email).roles("HR"))).andExpect(status().isNotFound());
    }

    @Test void discontinuedAdmissionRejectsEveryFurtherConsultationAndTheDirectFormIsReadOnly()throws Exception {
        var first=input("NEEDS_COUNSELING");first.put("notes","Đã tư vấn lịch học");save(hr,first).andExpect(status().isOk());
        var stopped=input("NOT_PROCEEDING");stopped.put("discontinuationReason","Chưa có nhu cầu học");save(hr,stopped).andExpect(status().isOk());
        var before=detail();assertFalse(before.path("canConsult").asBoolean());assertFalse(before.path("canSubmitProfile").asBoolean());
        mvc.perform(get("/api/workspace/screens/AdmissionConsultation/"+admission).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.canWrite").value(false)).andExpect(jsonPath("$.canConsult").value(false));
        for(String outcome:new String[]{"NEEDS_COUNSELING","DOCUMENT_APPOINTMENT","NOT_PROCEEDING"}) {
            var next=input(outcome);next.put("version",before.path("record").path("version").asLong());
            next.put("notes","Không được ghi thêm");next.put("documentDueOn","2026-12-20");next.put("discontinuationReason","Không được sửa lý do");next.put("email","changed@gmail.com");
            save(hr,next).andExpect(status().isConflict());
        }
        assertEquals(before,detail());
        save(hr,first).andExpect(status().isConflict());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=?",Integer.class,admission));
    }
}
