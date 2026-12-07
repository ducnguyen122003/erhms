package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.onboarding.StudentAccountMailer;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.WorkflowException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:student_accounts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000","logging.level.root=WARN","debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StudentAccountsIntegrationTest {
    private static final String API="/api/workspace/student-accounts";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PasswordEncoder passwords;
    @MockitoBean StudentAccountMailer mailer;
    private Map<String,User> actors;
    private User manager;
    private String unique;

    @BeforeEach void setup() {
        reset(mailer);unique="onboard-"+UUID.randomUUID();actors=new LinkedHashMap<>();
        for(String code:List.of("ADMIN","MANAGER","HR","LECTURER","STUDENT","ACCOUNTANT","IT_SUPPORT"))actors.put(code,account(code,UUID.randomUUID()+"@actor.test"));
        manager=actors.get("MANAGER");
    }

    private User account(String code,String email) {
        var user=new User();user.email=email;user.fullName=unique+" "+code;user.passwordHash="existing-hash";user.role=roles.findByCode(code).orElseThrow();
        return users.saveAndFlush(user);
    }
    private String admission(String state,String email) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO consultation_registrations(id,full_name,phone,email,contact_time,created_date,program_name) VALUES (?,?,?,?,?,CURRENT_TIMESTAMP,?)",id,unique+" Học viên","0912345678",email,"morning",unique+" Khóa học");
        if(!state.equals("NEW"))jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,version) VALUES (?,?,?,?,0)",UUID.randomUUID(),id,actors.get("HR").id,state);
        if(state.equals("DOCUMENT_APPOINTMENT"))jdbc.update("UPDATE consultation_followups SET document_due_on=DATE '2026-12-15' WHERE consultation_id=?",id);
        if(List.of("PROFILE_PENDING","CONTRACTED","PROFILE_CREATED").contains(state))jdbc.update("UPDATE consultation_followups SET forwarded_at=CURRENT_TIMESTAMP,forwarded_by=? WHERE consultation_id=?",actors.get("HR").id,id);
        return id.toString();
    }
    private ResultActions create(User actor,String id,Map<String,Object> input)throws Exception {
        return mvc.perform(post(API+"/"+id).with(user(actor.email).roles(actor.getRoleCode())).with(csrf()).contentType("application/json").content(json.writeValueAsString(input)));
    }
    private ResultActions createFromAdmission(User actor,String id,String email,long version)throws Exception {
        return mvc.perform(post(API+"/admissions/"+id).with(user(actor.email).roles(actor.getRoleCode())).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of("expectedEmail",email,"version",version))));
    }
    private ResultActions listForAdmissions(User actor,String query,int page,int size)throws Exception {
        return mvc.perform(get(API+"/admissions").param("q",query).param("page",Integer.toString(page))
                .param("size",Integer.toString(size)).with(user(actor.email).roles(actor.getRoleCode())));
    }
    private ResultActions batch(User actor,List<Map<String,Object>> students)throws Exception {
        return mvc.perform(post(API+"/batch").with(user(actor.email).roles(actor.getRoleCode())).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of("students",students))));
    }
    private Map<String,Object> batchRow(String id,String email) {
        return Map.of("id",id,"expectedEmail",email,"version",0);
    }
    private String readyAdmission(String email) {
        String id=admission("PROFILE_PENDING",email);
        jdbc.update("UPDATE consultation_registrations SET enrollment_course=? WHERE id=?",
                "Sửa chữa máy tính Laptop chuyên nghiệp",UUID.fromString(id));
        return id;
    }
    private ResultActions create(String id,String email)throws Exception {return create(manager,id,Map.of("expectedEmail",email,"version",0));}
    private JsonNode body(MvcResult result)throws Exception {return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));}
    private JsonNode list()throws Exception {return body(mvc.perform(get(API).param("q",unique).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andReturn());}
    private JsonNode row(String id)throws Exception {for(JsonNode row:list().path("items"))if(row.path("id").asText().equals(id))return row;throw new AssertionError("Missing admission "+id);}

    private Map<String,Object> documentInput(long version,String fileId) {return Map.of("version",version,"documents",List.of(Map.of("type","IDENTITY_CARD","files",List.of(fileId))));}
    private ResultActions submitProfile(User actor,String id,Map<String,Object> input)throws Exception {
        return mvc.perform(post("/api/workspace/screens/ListAdmissionApplicationDetail/"+id+"/actions/submit-profile")
                .with(user(actor.email).roles(actor.getRoleCode())).with(csrf()).contentType("application/json").content(json.writeValueAsString(input)));
    }
    private JsonNode scan(User actor)throws Exception {
        return body(mvc.perform(multipart("/api/workspace/files").file(new MockMultipartFile("file","ho-so.pdf","application/pdf","%PDF-1.4\nScanned application".getBytes(StandardCharsets.US_ASCII)))
                .param("screen","AdmissionConsultation").with(user(actor.email).roles(actor.getRoleCode())).with(csrf())).andExpect(status().isOk()).andReturn());
    }

    private Map<String,Object> completeDocuments(User hr,long version)throws Exception {
        List<Map<String,Object>> documents=new ArrayList<>();
        for(String type:List.of("IDENTITY_CARD","BIRTH_CERTIFICATE","CURRICULUM_VITAE","ID_PHOTO","HEALTH_CERTIFICATE","HIGH_SCHOOL_DIPLOMA"))
            documents.add(Map.of("type",type,"files",List.of(scan(hr).path("id").asText())));
        return Map.of("version",version,"documents",documents);
    }

    @Test void assignedAdmissionsStaffCanCreateTheLearnerOnlyAfterTheirDocumentsAreComplete()throws Exception {
        User hr=actors.get("HR"),otherHr=account("HR",UUID.randomUUID()+"@actor.test");
        String email=unique+"@gmail.com",id=admission("DOCUMENT_APPOINTMENT",email);
        createFromAdmission(hr,id,email,0).andExpect(status().isConflict());
        submitProfile(hr,id,documentInput(0,scan(hr).path("id").asText())).andExpect(status().isOk());
        createFromAdmission(hr,id,email,1).andExpect(status().isConflict());
        listForAdmissions(hr,unique,0,10).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        workspaceAction(hr,"ListAdmissionApplicationDetail",id,"update-profile",completeDocuments(hr,1)).andExpect(status().isOk());

        listForAdmissions(hr,email.toUpperCase(Locale.ROOT),0,10).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].version").value(2)).andExpect(jsonPath("$.items[0].canCreate").value(true));
        listForAdmissions(otherHr,unique,0,10).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        listForAdmissions(manager,unique,0,10).andExpect(status().isForbidden());
        createFromAdmission(otherHr,id,email,2).andExpect(status().isNotFound());
        createFromAdmission(manager,id,email,2).andExpect(status().isForbidden());
        createFromAdmission(hr,id,email,1).andExpect(status().isConflict());
        createFromAdmission(hr,id,unique+"-old@gmail.com",2).andExpect(status().isConflict());
        mvc.perform(get(API).with(user(hr.email).roles("HR"))).andExpect(status().isForbidden());
        batch(hr,List.of(batchRow(id,email))).andExpect(status().isForbidden());
        create(hr,id,Map.of("expectedEmail",email,"version",2)).andExpect(status().isForbidden());
        verifyNoInteractions(mailer);

        JsonNode result=body(createFromAdmission(hr,id,email,2).andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true)).andExpect(jsonPath("$.password").doesNotExist()).andReturn());
        long accountId=result.path("accountId").asLong();
        UUID admissionId=UUID.fromString(id);
        assertEquals("STUDENT",users.findWithRoleById(accountId).orElseThrow().getRoleCode());
        assertEquals(accountId,jdbc.queryForObject("SELECT profile_student_id FROM consultation_followups WHERE consultation_id=?",Long.class,admissionId));
        assertEquals("PROFILE_CREATED",jdbc.queryForObject("SELECT status FROM consultation_followups WHERE consultation_id=?",String.class,admissionId));
        assertNull(jdbc.queryForObject("SELECT forwarded_at FROM consultation_followups WHERE consultation_id=?",Object.class,admissionId));
        assertNull(jdbc.queryForObject("SELECT manager_id FROM student_profiles WHERE user_id=?",Long.class,accountId));
        createFromAdmission(hr,id,email,3).andExpect(status().isConflict());
        listForAdmissions(hr,unique,0,10).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        assertEquals(1,users.findAllByEmailIgnoreCase(email).size());
        verify(mailer,times(1)).sendCredentials(eq(email),eq(unique+" Học viên"),anyString());
    }

    @Test void admissionsProvisioningNeverTakesOverAnExistingAccountAndRequiresUploadPermission()throws Exception {
        User hr=actors.get("HR");
        String email=unique+"@gmail.com",id=admission("DOCUMENT_APPOINTMENT",email);
        User existing=account("STUDENT",email);
        submitProfile(hr,id,completeDocuments(hr,0)).andExpect(status().isOk());

        listForAdmissions(hr,unique,0,10).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].emailHasAccount").value(true))
                .andExpect(jsonPath("$.items[0].canCreate").value(false))
                .andExpect(jsonPath("$.items[0].blockedReason").value("Email này đã có tài khoản. Hãy kiểm tra lại email trên hồ sơ."));
        jdbc.update("DELETE FROM role_function WHERE role_id=7 AND function_code='AdmissionConsultation'");
        try {
            listForAdmissions(hr,unique,0,10).andExpect(status().isForbidden());
            createFromAdmission(hr,id,email,1).andExpect(status().isForbidden());
        }
        finally {jdbc.update("INSERT INTO role_function(role_id,function_code) VALUES (7,'AdmissionConsultation')");}
        createFromAdmission(hr,id,email,1).andExpect(status().isConflict());
        assertNull(jdbc.queryForObject("SELECT profile_student_id FROM consultation_followups WHERE consultation_id=?",Long.class,UUID.fromString(id)));
        assertEquals("existing-hash",users.findById(existing.id).orElseThrow().passwordHash);
        verifyNoInteractions(mailer);
    }

    @Test void admissionAccountQueueAppliesSearchBeforePagination()throws Exception {
        User hr=actors.get("HR");
        String first=admission("DOCUMENT_APPOINTMENT",unique+"-first@gmail.com");
        String second=admission("DOCUMENT_APPOINTMENT",unique+"-second@gmail.com");
        submitProfile(hr,first,completeDocuments(hr,0)).andExpect(status().isOk());
        submitProfile(hr,second,completeDocuments(hr,0)).andExpect(status().isOk());
        JsonNode pageOne=body(listForAdmissions(hr,unique,0,1).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.totalPages").value(2)).andReturn());
        JsonNode pageTwo=body(listForAdmissions(hr,unique,1,1).andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1)).andReturn());
        assertEquals(Set.of(first,second),Set.of(pageOne.path("items").get(0).path("id").asText(),
                pageTwo.path("items").get(0).path("id").asText()));
        listForAdmissions(hr,unique+"-second",0,1).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(second));
        listForAdmissions(hr,unique,-1,10).andExpect(status().isBadRequest());
        verifyNoInteractions(mailer);
    }

    private ResultActions workspaceWrite(User actor,String screen,String id,Map<String,Object> values)throws Exception {
        return mvc.perform(post("/api/workspace/screens/"+screen+(id==null?"":"/"+id)).with(user(actor.email).roles(actor.getRoleCode())).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(values)));
    }

    private ResultActions workspaceAction(User actor,String screen,String id,String action,Map<String,Object> values)throws Exception {
        return mvc.perform(post("/api/workspace/screens/"+screen+"/"+id+"/actions/"+action).with(user(actor.email).roles(actor.getRoleCode())).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(values)));
    }

    private JsonNode workspaceView(User actor,String screen,String id)throws Exception {
        return body(mvc.perform(get("/api/workspace/screens/"+screen+"/"+id).with(user(actor.email).roles(actor.getRoleCode()))).andExpect(status().isOk()).andReturn());
    }

    private Map<String,String> classForRegisteredProgram(String program)throws Exception {
        UUID course=UUID.randomUUID();
        jdbc.update("INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,?,?,'Điện',4,20,14200000,'Training fixture','ACTIVE',?,10)",course,course.toString(),program,manager.id);
        String classId=ClassPlanTestFixtures.withClass(jdbc,manager.id,Map.of("consultationId",UUID.randomUUID().toString(),"courseId",course.toString(),"startsOn","2026-12-15")).get("classId").toString();
        return Map.of("courseId",course.toString(),"classId",classId);
    }

    @Test void scannedApplicationIsSentToManagerAndChangesStatusOnlyAfterProfileCreation()throws Exception {
        User hr=actors.get("HR");String email=unique+"@gmail.com",id=admission("DOCUMENT_APPOINTMENT"," "+email.toUpperCase(Locale.ROOT)+" ");
        assertEquals(0,list().path("total").asInt());create(id,email).andExpect(status().isConflict());
        JsonNode file=scan(hr);
        mvc.perform(get("/api/workspace/files/"+file.path("id").asText()).with(user(manager.email).roles("MANAGER"))).andExpect(status().isNotFound());
        submitProfile(hr,id,documentInput(0,file.path("id").asText())).andExpect(status().isOk());
        assertEquals(0,list().path("total").asInt());
        var documents=new ArrayList<Map<String,Object>>();documents.add(Map.of("type","IDENTITY_CARD","files",List.of(file.path("id").asText())));
        for(String type:List.of("BIRTH_CERTIFICATE","CURRICULUM_VITAE","ID_PHOTO","HEALTH_CERTIFICATE","HIGH_SCHOOL_DIPLOMA"))documents.add(Map.of("type",type,"files",List.of(scan(hr).path("id").asText())));
        mvc.perform(post("/api/workspace/screens/ListAdmissionApplicationDetail/"+id+"/actions/update-profile").with(user(hr.email).roles("HR")).with(csrf()).contentType("application/json").content(json.writeValueAsString(Map.of("version",1,"documents",documents)))).andExpect(status().isOk());
        jdbc.update("UPDATE consultation_registrations SET enrollment_course=? WHERE id=?","Sửa chữa máy tính Laptop chuyên nghiệp",UUID.fromString(id));
        mvc.perform(post("/api/workspace/screens/ListAdmissionApplication/new/actions/forward-profiles").with(user(hr.email).roles("HR")).with(csrf()).contentType("application/json").content(json.writeValueAsString(Map.of("admissions",List.of(Map.of("id",id,"version",2)))))).andExpect(status().isOk());
        JsonNode pending=row(id);assertEquals("PROFILE_PENDING",pending.path("profileStatus").asText());assertTrue(pending.path("canCreate").asBoolean());
        assertEquals(file.path("reference").asText(),pending.path("profileEvidence").asText());assertFalse(pending.path("profileSubmittedAt").isNull());
        mvc.perform(get("/api/workspace/files/"+file.path("id").asText()).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf"));
        mvc.perform(get("/api/workspace/files/"+file.path("id").asText()).with(user(actors.get("STUDENT").email).roles("STUDENT"))).andExpect(status().isNotFound());
        submitProfile(hr,id,documentInput(1,file.path("id").asText())).andExpect(status().isConflict());
        create(manager,id,Map.of("expectedEmail",email,"version",0)).andExpect(status().isConflict());
        create(manager,id,Map.of("expectedEmail",email,"version",pending.path("version").asLong())).andExpect(status().isOk());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM training_contracts WHERE consultation_id=?",Integer.class,UUID.fromString(id)));
        assertEquals(0,list().path("total").asInt());
        assertEquals("PROFILE_CREATED",jdbc.queryForObject("SELECT status FROM consultation_followups WHERE consultation_id=?",String.class,UUID.fromString(id)));
        assertNotNull(jdbc.queryForObject("SELECT profile_created_at FROM consultation_followups WHERE consultation_id=?",Object.class,UUID.fromString(id)));
        mvc.perform(get("/api/workspace/screens/ListAdmissionApplication").param("q",unique).param("status","FORWARDED").with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].profileEvidence").value(file.path("reference").asText()));
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=?",Integer.class,UUID.fromString(id)));
    }

    @Test void scanSubmissionRequiresAnOwnedFileCurrentVersionAndHrPermission()throws Exception {
        User hr=actors.get("HR"),otherHr=account("HR",UUID.randomUUID()+"@actor.test");String id=admission("DOCUMENT_APPOINTMENT",unique+"@gmail.com");
        JsonNode file=scan(hr),otherFile=scan(otherHr);Map<String,Object> valid=documentInput(0,file.path("id").asText());
        for(String reference:List.of("", "Bản giấy tại văn phòng", UUID.randomUUID().toString(),otherFile.path("id").asText()))
            submitProfile(hr,id,documentInput(0,reference)).andExpect(status().isBadRequest());
        submitProfile(otherHr,id,valid).andExpect(status().isNotFound());submitProfile(manager,id,valid).andExpect(status().isForbidden());
        submitProfile(hr,id,documentInput(1,file.path("id").asText())).andExpect(status().isConflict());
        for(String state:List.of("PROFILE_PENDING","PROFILE_CREATED"))
            mvc.perform(post("/api/workspace/screens/AdmissionConsultation/"+id).with(user(hr.email).roles("HR")).with(csrf()).contentType("application/json")
                    .content(json.writeValueAsString(Map.of("version",0,"channel","PHONE","status",state,"notes","Thử bỏ qua quy trình"))))
                    .andExpect(status().isBadRequest());
        mvc.perform(post("/api/workspace/screens/ListAdmissionApplicationDetail/"+id+"/actions/submit-profile").with(user(hr.email).roles("HR"))
                .contentType("application/json").content(json.writeValueAsString(valid))).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/workspace/files").file(new MockMultipartFile("file","bad.html","text/html","<html>file</html>".getBytes()))
                .param("screen","AdmissionConsultation").with(user(hr.email).roles("HR")).with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/workspace/files").file(new MockMultipartFile("file","big.pdf","application/pdf",new byte[2097153]))
                .param("screen","AdmissionConsultation").with(user(hr.email).roles("HR")).with(csrf())).andExpect(status().isBadRequest());
        jdbc.update("DELETE FROM role_function WHERE role_id=7 AND function_code='AdmissionConsultation'");
        try {
            submitProfile(hr,id,valid).andExpect(status().isForbidden());
            mvc.perform(multipart("/api/workspace/files").file(new MockMultipartFile("file","scan.pdf","application/pdf","%PDF-1.4".getBytes()))
                    .param("screen","AdmissionConsultation").with(user(hr.email).roles("HR")).with(csrf())).andExpect(status().isForbidden());
        } finally {jdbc.update("INSERT INTO role_function(role_id,function_code) VALUES (7,'AdmissionConsultation')");}
        assertEquals("DOCUMENT_APPOINTMENT",jdbc.queryForObject("SELECT status FROM consultation_followups WHERE consultation_id=?",String.class,UUID.fromString(id)));
    }

    @Test void existingStudentCanReceiveAProfileWithoutChangingCredentialsOrTakingAnotherManagersProfile()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(email);User existing=account("STUDENT",email);
        assertTrue(row(id).path("canCreate").asBoolean());create(id,email).andExpect(status().isOk());
        assertEquals("existing-hash",users.findById(existing.id).orElseThrow().passwordHash);
        assertEquals(0,list().path("total").asInt());
        assertEquals(existing.id,jdbc.queryForObject("SELECT profile_student_id FROM consultation_followups WHERE consultation_id=?",Long.class,UUID.fromString(id)));
        verifyNoInteractions(mailer);
        String another=readyAdmission(email);User otherManager=account("MANAGER",UUID.randomUUID()+"@actor.test");
        create(otherManager,another,Map.of("expectedEmail",email,"version",0)).andExpect(status().isConflict());
        assertEquals(manager.id,jdbc.queryForObject("SELECT manager_id FROM student_profiles WHERE user_id=?",Long.class,existing.id));
    }

    @Test void hrCannotChangeTheEmailAfterTheHandoff()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(email);User hr=actors.get("HR");
        var input=Map.of("version",0,"channel","PHONE","status","NEEDS_COUNSELING","notes","Bổ sung tư vấn","email",unique+"-changed@gmail.com");
        mvc.perform(post("/api/workspace/screens/AdmissionConsultation/"+id).with(user(hr.email).roles("HR")).with(csrf()).contentType("application/json").content(json.writeValueAsString(input)))
                .andExpect(status().isConflict());
        assertEquals(email,jdbc.queryForObject("SELECT email FROM consultation_registrations WHERE id=?",String.class,UUID.fromString(id)));
    }

    @Test void onlyManagersWithTheScreenGrantCanListAndCreateEvenWithSpoofedOrAccidentalGrants()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(email);
        var selected=List.of(batchRow(id,email));
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(post(API+"/batch").with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("students",selected)))).andExpect(status().isUnauthorized());
        for(User actor:actors.values())if(actor!=manager) {
            jdbc.update("INSERT INTO role_function(role_id,function_code) VALUES (?,'ListStudentAccount')",actor.getRoleId());
            try {
                mvc.perform(get(API).with(user(actor.email).roles("MANAGER"))).andExpect(status().isForbidden());
                create(actor,id,Map.of("expectedEmail",email,"version",0)).andExpect(status().isForbidden());
                batch(actor,selected).andExpect(status().isForbidden());
            } finally {jdbc.update("DELETE FROM role_function WHERE role_id=? AND function_code='ListStudentAccount'",actor.getRoleId());}
        }
        jdbc.update("DELETE FROM role_function WHERE role_id=6 AND function_code='ListStudentAccount'");
        try {
            mvc.perform(get(API).with(user(manager.email).roles("MANAGER"))).andExpect(status().isForbidden());
            create(id,email).andExpect(status().isForbidden());
            batch(manager,selected).andExpect(status().isForbidden());
        } finally {jdbc.update("INSERT INTO role_function(role_id,function_code) VALUES (6,'ListStudentAccount')");}
        mvc.perform(post(API+"/"+id).with(user(manager.email).roles("MANAGER")).contentType("application/json").content(json.writeValueAsString(Map.of("expectedEmail",email,"version",0)))).andExpect(status().isForbidden());
        mvc.perform(post(API+"/batch").with(user(manager.email).roles("MANAGER")).contentType("application/json")
                .content(json.writeValueAsString(Map.of("students",selected)))).andExpect(status().isForbidden());
        verifyNoInteractions(mailer);
    }

    @Test void batchCreatesAndLinksReadyStudentsWhileRollingBackOnlyFailedRows()throws Exception {
        String firstEmail=unique+"-first@gmail.com",secondEmail=unique+"-second@gmail.com";
        String linkEmail=unique+"-linked@gmail.com",staleEmail=unique+"-stale@gmail.com";
        String smtpEmail=unique+"-smtp@gmail.com",otherEmail=unique+"-other@gmail.com";
        String first=readyAdmission(firstEmail),second=readyAdmission(secondEmail),link=readyAdmission(linkEmail);
        String stale=readyAdmission(staleEmail),smtp=readyAdmission(smtpEmail),other=readyAdmission(otherEmail);
        User existing=account("STUDENT",linkEmail);
        User otherManager=account("MANAGER",unique+"-other@actor.test");
        jdbc.update("UPDATE consultation_followups SET version=1 WHERE consultation_id=?",UUID.fromString(stale));
        User otherLearner=account("STUDENT",otherEmail);
        jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,?)",otherLearner.id,otherManager.id);
        doThrow(new IllegalStateException("SECRET SMTP MESSAGE")).when(mailer)
                .sendCredentials(eq(smtpEmail),anyString(),anyString());

        var selected=List.of(batchRow(first,firstEmail),batchRow(stale,staleEmail),batchRow(link,linkEmail),
                batchRow(smtp,smtpEmail),batchRow(other,otherEmail),batchRow(second,secondEmail));
        JsonNode result=body(batch(manager,selected).andExpect(status().isOk())
                .andExpect(jsonPath("$.createdCount").value(2)).andExpect(jsonPath("$.linkedCount").value(1))
                .andExpect(jsonPath("$.failedCount").value(3)).andExpect(jsonPath("$.results.length()").value(6)).andReturn());
        var expected=List.of("CREATED","FAILED","LINKED","FAILED","FAILED","CREATED");
        for(int index=0;index<selected.size();index++){
            JsonNode outcome=result.path("results").get(index);
            assertEquals(selected.get(index).get("id"),outcome.path("id").asText());
            assertEquals(expected.get(index),outcome.path("status").asText());
            assertFalse(outcome.path("message").asText().isBlank());
        }
        assertFalse(result.toString().contains("SECRET SMTP MESSAGE"));
        JsonNode remaining=list();
        assertEquals(3,remaining.path("total").asInt());
        assertEquals(Set.of(stale,smtp,other),new HashSet<>(remaining.path("items").findValuesAsText("id")));
        for(String id:List.of(first,second,link)){
            assertEquals("PROFILE_CREATED",jdbc.queryForObject("SELECT status FROM consultation_followups WHERE consultation_id=?",String.class,UUID.fromString(id)));
            assertNotNull(jdbc.queryForObject("SELECT profile_created_at FROM consultation_followups WHERE consultation_id=?",Object.class,UUID.fromString(id)));
        }
        assertEquals(existing.id,jdbc.queryForObject("SELECT profile_student_id FROM consultation_followups WHERE consultation_id=?",Long.class,UUID.fromString(link)));
        assertEquals("existing-hash",users.findById(existing.id).orElseThrow().passwordHash);
        for(String id:List.of(stale,smtp,other)){
            assertEquals("PROFILE_PENDING",row(id).path("profileStatus").asText());
            assertNull(jdbc.queryForObject("SELECT profile_student_id FROM consultation_followups WHERE consultation_id=?",Long.class,UUID.fromString(id)));
        }
        assertFalse(users.existsByEmailIgnoreCase(staleEmail));
        assertFalse(users.existsByEmailIgnoreCase(smtpEmail));
        assertEquals(otherLearner.id,users.findByEmail(otherEmail).orElseThrow().id);
        var credentials=ArgumentCaptor.forClass(String.class);
        verify(mailer).sendCredentials(eq(firstEmail),anyString(),credentials.capture());
        assertFalse(result.toString().contains(credentials.getValue()));
        verify(mailer).sendCredentials(eq(secondEmail),anyString(),anyString());
        verify(mailer).sendCredentials(eq(smtpEmail),anyString(),anyString());
        verify(mailer,times(3)).sendCredentials(anyString(),anyString(),anyString());

        batch(manager,List.of(batchRow(first,firstEmail))).andExpect(status().isOk())
                .andExpect(jsonPath("$.createdCount").value(0)).andExpect(jsonPath("$.failedCount").value(1));
        verify(mailer,times(3)).sendCredentials(anyString(),anyString(),anyString());
    }

    @Test void anInvalidBatchIsRejectedBeforeCreatingAnyAccounts()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(email);
        Map<String,Object> valid=batchRow(id,email);
        batch(manager,List.of(valid,batchRow(id.toUpperCase(Locale.ROOT),email))).andExpect(status().isBadRequest());
        batch(manager,List.of(valid,batchRow("not-an-id",email))).andExpect(status().isBadRequest());
        var forged=new LinkedHashMap<>(batchRow(UUID.randomUUID().toString(),email));forged.put("roleId",1);
        batch(manager,List.of(valid,forged)).andExpect(status().isBadRequest());
        batch(manager,List.of()).andExpect(status().isBadRequest());
        var oversized=new ArrayList<Map<String,Object>>();oversized.add(valid);
        for(int index=0;index<20;index++)oversized.add(batchRow(UUID.randomUUID().toString(),email));
        batch(manager,oversized).andExpect(status().isBadRequest());
        assertFalse(users.existsByEmailIgnoreCase(email));
        assertEquals("PROFILE_PENDING",row(id).path("profileStatus").asText());
        verifyNoInteractions(mailer);
    }

    @Test void permissionMatrixOnlyAllowsManagerToReceiveTheProvisioningGrant()throws Exception {
        User admin=actors.get("ADMIN");
        JsonNode matrix=body(mvc.perform(get("/api/admin/permissions").with(user(admin.email).roles("ADMIN"))).andExpect(status().isOk()).andReturn());
        JsonNode target=null;
        for(JsonNode function:matrix.path("functions"))if(function.path("code").asText().equals("ListStudentAccount"))target=function;
        assertNotNull(target);assertEquals(json.valueToTree(List.of(6)),target.path("allowedRoles"));
        for(long roleId:List.of(1L,2L,3L,4L,5L,7L)) {
            var input=json.createObjectNode().put("version",matrix.path("version").asLong());
            var grants=matrix.path("grants").deepCopy();((com.fasterxml.jackson.databind.node.ArrayNode)grants).addObject().put("roleId",roleId).put("functionCode","ListStudentAccount");input.set("grants",grants);
            mvc.perform(put("/api/admin/permissions").with(user(admin.email).roles("ADMIN")).with(csrf()).contentType("application/json").content(input.toString())).andExpect(status().isBadRequest());
        }
    }

    @Test void accountQueueFiltersCompletedProfilesBeforeSearchingAndPaging()throws Exception {
        String first=readyAdmission(unique+"-first@gmail.com"),second=readyAdmission(unique+"-second@gmail.com");
        for(String state:List.of("NEW","NEEDS_COUNSELING","DOCUMENT_APPOINTMENT","NOT_PROCEEDING"))admission(state,unique+"-"+state+"@gmail.com");
        String issuedEmail=unique+"-issued@gmail.com";
        User existing=account("STUDENT",issuedEmail);
        String issued=readyAdmission(issuedEmail);
        jdbc.update("UPDATE consultation_followups SET profile_student_id=? WHERE consultation_id=?",existing.id,UUID.fromString(issued));
        String archivedEmail=unique+"-archived@gmail.com";
        String archived=readyAdmission(archivedEmail);
        jdbc.update("UPDATE consultation_followups SET profile_created_at=CURRENT_TIMESTAMP WHERE consultation_id=?",UUID.fromString(archived));
        admission("PROFILE_CREATED",unique+"-completed@gmail.com");
        assertEquals(2,list().path("total").asInt());
        JsonNode page0=body(mvc.perform(get(API).param("q",unique).param("size","1").with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andReturn());
        JsonNode page1=body(mvc.perform(get(API).param("q",unique).param("size","1").param("page","1").with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andReturn());
        assertEquals(2,page0.path("totalPages").asInt());assertNotEquals(page0.path("items").get(0).path("id"),page1.path("items").get(0).path("id"));
        mvc.perform(get(API).param("q",unique+"-FIRST").with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(first));
        for(String completedEmail:List.of(issuedEmail,archivedEmail,unique+"-completed@gmail.com"))
            mvc.perform(get(API).param("q",completedEmail).with(user(manager.email).roles("MANAGER")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        create(issued,issuedEmail).andExpect(status().isConflict());
        create(archived,archivedEmail).andExpect(status().isConflict());
        verifyNoInteractions(mailer);
        mvc.perform(get(API).param("q",unique+"%").with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        assertTrue(row(second).path("canCreate").asBoolean());
        for(String invalid:List.of("0","101"))mvc.perform(get(API).param("size",invalid).with(user(manager.email).roles("MANAGER"))).andExpect(status().isBadRequest());
        mvc.perform(get(API).param("page","-1").with(user(manager.email).roles("MANAGER"))).andExpect(status().isBadRequest());
    }

    @Test void listExplainsMissingInvalidExistingAndUnavailableAccounts()throws Exception {
        for(String email:new String[]{null,"","not-an-email"}) {
            String id=readyAdmission(email);JsonNode item=row(id);
            assertEquals("INVALID_EMAIL",item.path("accountStatus").asText());assertFalse(item.path("canCreate").asBoolean());assertFalse(item.path("blockedReason").asText().isBlank());
            create(id,email==null||email.isEmpty()?"missing@gmail.com":email).andExpect(status().is4xxClientError());
        }
        for(String state:List.of("OTHER_ROLE","DISABLED","LOCKED")) {
            String email=unique+"-"+state.toLowerCase(Locale.ROOT)+"@gmail.com";
            User existing=account(state.equals("OTHER_ROLE")?"HR":"STUDENT",email.toUpperCase(Locale.ROOT));
            if(state.equals("DISABLED"))jdbc.update("UPDATE m_user SET account_enabled=FALSE WHERE user_id=?",existing.id);
            if(state.equals("LOCKED"))jdbc.update("UPDATE m_user SET account_locked=TRUE WHERE user_id=?",existing.id);
            String id=readyAdmission(" "+email+" ");JsonNode item=row(id);
            assertEquals(state,item.path("accountStatus").asText());assertEquals(existing.id,item.path("accountId").asLong());assertFalse(item.path("canCreate").asBoolean());
            create(id,email).andExpect(status().isConflict());assertEquals("existing-hash",users.findById(existing.id).orElseThrow().passwordHash);
        }
        verifyNoInteractions(mailer);
    }

    @Test void creationUsesStoredProfileCreatesOnlyStudentAndSendsAWorkingSecretWithoutReturningOrAuditingIt()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(" "+email.toUpperCase(Locale.ROOT)+" ");
        MvcResult result=create(id,email).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email)).andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.passwordHash").doesNotExist()).andReturn();
        long accountId=body(result).path("accountId").asLong();User created=users.findWithRoleById(accountId).orElseThrow();
        assertEquals(created.getStudentCode(),body(result).path("studentCode").asText());
        var secret=ArgumentCaptor.forClass(String.class);verify(mailer).requireConfigured();verify(mailer).sendCredentials(eq(email),eq(unique+" Học viên"),secret.capture());
        String password=secret.getValue();assertTrue(password.length()>=16);assertTrue(passwords.matches(password,created.passwordHash));assertNotEquals(password,created.passwordHash);
        assertEquals(3L,created.getRoleId());assertEquals("STUDENT",created.getRoleCode());assertEquals("0912345678",created.phone);assertTrue(created.accountEnabled);assertFalse(created.accountLocked);
        assertEquals(manager.id,jdbc.queryForObject("SELECT manager_id FROM student_profiles WHERE user_id=?",Long.class,accountId));
        assertFalse(result.getResponse().getContentAsString().contains(password));
        String audit=json.writeValueAsString(jdbc.queryForList("SELECT * FROM system_audit_log WHERE action_code='STUDENT_ACCOUNT_CREATE' AND target_id=?",Long.toString(accountId)));
        assertFalse(audit.contains(password));assertFalse(audit.contains(created.passwordHash));
        MvcResult login=mvc.perform(post("/api/auth/login").with(csrf()).param("username",email).param("password",password)).andExpect(status().isNoContent()).andReturn();
        mvc.perform(get("/api/auth/me").session((MockHttpSession)login.getRequest().getSession(false))).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("STUDENT"));
        mvc.perform(get("/api/workspace/screens/ListStudent").param("q",email).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/workspace/screens/ListStudent").param("q",created.getStudentCode()).with(user(manager.email).roles("MANAGER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].studentCode").value(created.getStudentCode()));
        assertEquals(0,list().path("total").asInt());create(id,email).andExpect(status().isConflict());verify(mailer,times(1)).sendCredentials(anyString(),anyString(),anyString());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM training_contracts WHERE consultation_id=?",Integer.class,UUID.fromString(id)));
    }

    @Test void changedEmailVersionOrContactStateRequiresReloadAndArbitraryAccountFieldsAreRejected()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(email);
        jdbc.update("UPDATE consultation_registrations SET email=? WHERE id=?",unique+"-updated@gmail.com",UUID.fromString(id));create(id,email).andExpect(status().isConflict());
        jdbc.update("UPDATE consultation_registrations SET email=? WHERE id=?",email,UUID.fromString(id));
        jdbc.update("UPDATE consultation_followups SET version=1 WHERE consultation_id=?",UUID.fromString(id));create(id,email).andExpect(status().isConflict());
        for(String state:List.of("NEEDS_COUNSELING","DOCUMENT_APPOINTMENT","NOT_PROCEEDING","PROFILE_CREATED")) {
            jdbc.update("UPDATE consultation_followups SET version=0,status=? WHERE consultation_id=?",state,UUID.fromString(id));create(id,email).andExpect(status().isConflict());
        }
        jdbc.update("UPDATE consultation_followups SET status='PROFILE_PENDING' WHERE consultation_id=?",UUID.fromString(id));
        for(String field:List.of("roleId","password","recipient","email","fullName")) {
            var input=new LinkedHashMap<String,Object>(Map.of("expectedEmail",email,"version",0));input.put(field,"forged");
            create(manager,id,input).andExpect(status().isBadRequest());
        }
        create(UUID.randomUUID().toString(),email).andExpect(status().isNotFound());
        verifyNoInteractions(mailer);assertFalse(users.existsByEmailIgnoreCase(email));
    }

    @Test void smtpFailureRollsBackAccountAndProfileAndAllowsANewAttempt()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(email);
        long profiles=jdbc.queryForObject("SELECT COUNT(*) FROM student_profiles",Long.class);
        doThrow(new IllegalStateException("SECRET SMTP BODY AND CREDENTIALS")).when(mailer).sendCredentials(anyString(),anyString(),anyString());
        MvcResult failure=create(id,email).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("MAIL_DELIVERY_FAILED")).andReturn();
        assertFalse(failure.getResponse().getContentAsString().contains("SECRET"));assertFalse(users.existsByEmailIgnoreCase(email));
        assertEquals(profiles,jdbc.queryForObject("SELECT COUNT(*) FROM student_profiles",Long.class));assertTrue(row(id).path("canCreate").asBoolean());
        assertEquals("PROFILE_PENDING",row(id).path("profileStatus").asText());assertTrue(row(id).path("profileCreatedAt").isNull());
        assertNull(jdbc.queryForObject("SELECT profile_student_id FROM consultation_followups WHERE consultation_id=?",Long.class,UUID.fromString(id)));
        assertEquals(0,jdbc.queryForObject("SELECT version FROM consultation_followups WHERE consultation_id=?",Long.class,UUID.fromString(id)));
        reset(mailer);create(id,email).andExpect(status().isOk());assertTrue(users.existsByEmailIgnoreCase(email));
    }

    @Test void missingMailConfigurationFailsBeforeCreatingAnAccount()throws Exception {
        String email=unique+"@gmail.com",id=readyAdmission(email);
        doThrow(new WorkflowException(HttpStatus.SERVICE_UNAVAILABLE,"MAIL_NOT_CONFIGURED","Chưa cấu hình email",Map.of())).when(mailer).requireConfigured();
        create(id,email).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MAIL_NOT_CONFIGURED"));
        assertFalse(users.existsByEmailIgnoreCase(email));verify(mailer,never()).sendCredentials(anyString(),anyString(),anyString());
    }

    @Test void concurrentManagersCannotCreateOrEmailTheSameAccountTwice()throws Exception {
        String email=unique+"@gmail.com",first=readyAdmission(email),second=readyAdmission(email.toUpperCase(Locale.ROOT));
        User other=account("MANAGER",UUID.randomUUID()+"@actor.test");
        CountDownLatch sending=new CountDownLatch(1),release=new CountDownLatch(1);
        doAnswer(call->{sending.countDown();assertTrue(release.await(10,TimeUnit.SECONDS));return null;}).when(mailer).sendCredentials(eq(email),anyString(),anyString());
        var pool=Executors.newFixedThreadPool(2);
        try {
            var created=pool.submit(()->create(first,email).andReturn().getResponse().getStatus());
            assertTrue(sending.await(10,TimeUnit.SECONDS));
            var duplicate=pool.submit(()->create(other,second,Map.of("expectedEmail",email,"version",0)).andReturn().getResponse().getStatus());
            release.countDown();assertEquals(200,created.get(15,TimeUnit.SECONDS));assertEquals(409,duplicate.get(15,TimeUnit.SECONDS));
            assertEquals(1,users.findAllByEmailIgnoreCase(email).size());verify(mailer,times(1)).sendCredentials(eq(email),anyString(),anyString());
        } finally {release.countDown();pool.shutdownNow();}
    }
}
