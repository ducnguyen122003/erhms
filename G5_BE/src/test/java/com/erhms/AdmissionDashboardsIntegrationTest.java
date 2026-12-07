package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:admission_dashboards;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","logging.level.root=WARN","debug=false"})
@AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class AdmissionDashboardsIntegrationTest {
    static final String INTAKE="ListAdmissionApplication";
    static final List<String> TYPES=List.of("IDENTITY_CARD","BIRTH_CERTIFICATE","CURRICULUM_VITAE","ID_PHOTO","HEALTH_CERTIFICATE","HIGH_SCHOOL_DIPLOMA");
    static final int COMPLETE=TYPES.size();
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired UserRepository users;@Autowired RoleRepository roles;
    User hr,otherHr,manager,student;String term;
    User actor(String role){var user=new User();user.email=UUID.randomUUID()+"@dashboards.test";user.fullName="Kiểm thử "+role;user.passwordHash="fixture";user.role=roles.findByCode(role).orElseThrow();return users.saveAndFlush(user);}
    @BeforeEach void setup(){hr=actor("HR");otherHr=actor("HR");manager=actor("MANAGER");student=actor("STUDENT");term=UUID.randomUUID().toString();}
    UUID admission(User owner,String status,int count){
        UUID id=UUID.randomUUID();jdbc.update("INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,contact_time,created_date) VALUES (?,?,'0912345678',?,'Khóa điện','any',CURRENT_TIMESTAMP)",id,term+" Học viên",id+"@gmail.com");
        jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,profile_submitted_at) VALUES (?,?,?,?,?)",UUID.randomUUID(),id,owner==null?null:owner.id,status,count>0?java.time.OffsetDateTime.now():null);
        for(int index=0;index<count;index++)document(id,TYPES.get(index%TYPES.size()));return id;
    }
    void document(UUID admission,String type){UUID file=UUID.randomUUID();byte[] bytes="%PDF-1.4".getBytes(StandardCharsets.US_ASCII);jdbc.update("INSERT INTO workflow_files(id,uploaded_by,filename,content_type,file_size,file_data) VALUES (?,?,'scan.pdf','application/pdf',?,?)",file,hr.id,bytes.length,bytes);jdbc.update("INSERT INTO admission_profile_documents(id,consultation_id,document_type,file_id,submitted_by) VALUES (?,?,?,?,?)",UUID.randomUUID(),admission,type,file,hr.id);}
    ResultActions request(User actor,String code,String search,String status,int page)throws Exception{return mvc.perform(get("/api/workspace/screens/"+code).param("q",search).param("status",status).param("page",String.valueOf(page)).with(user(actor.email).roles(actor.getRoleCode())));}
    JsonNode list(String code,String status)throws Exception{return body(request(hr,code,term,status,0).andExpect(status().isOk()).andReturn());}
    JsonNode body(MvcResult result)throws Exception{return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));}
    Set<String> ids(JsonNode list){var values=new HashSet<String>();list.path("items").forEach(item->values.add(item.path("id").asText()));return values;}

    @Test void admissionListIncludesCompleteProfilesAndRespectsAssignedScope()throws Exception{
        UUID fresh=admission(null,"NEW",0),counseling=admission(hr,"NEEDS_COUNSELING",0),appointment=admission(hr,"DOCUMENT_APPOINTMENT",0),partial=admission(hr,"PROFILE_PENDING",2),complete=admission(hr,"PROFILE_PENDING",COMPLETE),stopped=admission(hr,"NOT_PROCEEDING",0);
        UUID foreign=admission(otherHr,"PROFILE_PENDING",COMPLETE);admission(otherHr,"NEW",0);
        var intake=list(INTAKE,"");
        assertEquals(Set.of(fresh.toString(),counseling.toString(),appointment.toString(),partial.toString(),stopped.toString(),complete.toString()),ids(intake));
        var documentAccess=new HashSet<String>();
        intake.path("items").forEach(row->{if(row.path("canManageDocuments").asBoolean())documentAccess.add(row.path("id").asText());});
        // Documents are uploaded only after the consultation books a document appointment.
        assertEquals(Set.of(appointment.toString(),partial.toString(),complete.toString()),documentAccess);
        assertEquals(Set.of(complete.toString()),ids(list(INTAKE,"DOCUMENTS_COMPLETE")));assertFalse(ids(list(INTAKE,"DOCUMENTS_COMPLETE")).contains(foreign.toString()));
        var stats=list(INTAKE,"").path("stats");assertEquals(6,stats.get(0).path("value").asInt());assertEquals(2,stats.get(1).path("value").asInt());assertEquals(1,stats.get(2).path("value").asInt());assertEquals(1,stats.get(3).path("value").asInt());
        document(partial,"IDENTITY_CARD");assertEquals(1,list(INTAKE,"DOCUMENTS_COMPLETE").path("total").asInt());
        for(String type:TYPES.subList(2,TYPES.size()))document(partial,type);
        assertEquals(Set.of(partial.toString(),complete.toString()),ids(list(INTAKE,"DOCUMENTS_COMPLETE")));assertTrue(ids(list(INTAKE,"")).contains(partial.toString()));
        jdbc.update("DELETE FROM admission_profile_documents WHERE consultation_id=? AND document_type='ID_PHOTO'",partial);
        assertTrue(ids(list(INTAKE,"DOCUMENTS_INCOMPLETE")).contains(partial.toString()));assertEquals(Set.of(complete.toString()),ids(list(INTAKE,"DOCUMENTS_COMPLETE")));
    }

    @Test void searchPaginationFiltersAndRevokedOrSpoofedGrantsStayWithinTheChosenDashboard()throws Exception{
        for(int index=0;index<27;index++)admission(hr,"PROFILE_PENDING",COMPLETE);
        var first=body(request(hr,INTAKE,term,"",0).andExpect(status().isOk()).andReturn());
        var second=body(request(hr,INTAKE,term,"",1).andExpect(status().isOk()).andReturn());
        assertEquals(27,first.path("total").asInt());assertEquals(25,first.path("items").size());assertEquals(2,second.path("items").size());assertEquals(27,second.path("stats").get(0).path("value").asInt());
        assertTrue(Collections.disjoint(ids(first),ids(second)));request(hr,INTAKE,"%", "",0).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        request(hr,INTAKE,term,"WAIT_SIGNATURE",0).andExpect(status().isBadRequest());
        for(User actor:List.of(manager,student))request(actor,INTAKE,term,"",0).andExpect(status().isForbidden());
        for(String removed:List.of("ListAdmissionEnrollment","AdmissionContractSigning"))
            request(hr,removed,term,"",0).andExpect(status().isNotFound());
    }

    @Test void appointmentAndFollowUpTabsKeepTheirOwnScopedQueues()throws Exception{
        UUID fresh=admission(null,"NEW",0),needsCounseling=admission(hr,"NEEDS_COUNSELING",0);
        UUID later=admission(hr,"DOCUMENT_APPOINTMENT",0),sooner=admission(hr,"DOCUMENT_APPOINTMENT",0);
        UUID complete=admission(hr,"PROFILE_PENDING",COMPLETE);
        admission(otherHr,"DOCUMENT_APPOINTMENT",0);admission(otherHr,"NEEDS_COUNSELING",0);
        jdbc.update("UPDATE consultation_followups SET document_due_on=DATE '2027-01-12' WHERE consultation_id=?",later);
        jdbc.update("UPDATE consultation_followups SET document_due_on=DATE '2027-01-10' WHERE consultation_id=?",sooner);

        String path="/api/workspace/screens/"+INTAKE;
        var appointments=body(mvc.perform(get(path).param("tab","appointments").param("q",term).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2)).andReturn());
        assertEquals(sooner.toString(),appointments.path("items").get(0).path("id").asText());
        assertEquals(later.toString(),appointments.path("items").get(1).path("id").asText());
        assertTrue(appointments.path("items").get(0).path("canManageDocuments").asBoolean());
        assertEquals(ids(appointments),ids(list(INTAKE,"DOCUMENT_APPOINTMENT")));
        var followUp=body(mvc.perform(get(path).param("tab","follow-up").param("q",term).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andReturn());
        assertEquals(Set.of(needsCounseling.toString()),ids(followUp));
        assertEquals(ids(followUp),ids(list(INTAKE,"NEEDS_COUNSELING")));
        var intake=body(mvc.perform(get(path).param("tab","intake").param("q",term).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andReturn());
        assertEquals(Set.of(fresh.toString(),complete.toString()),ids(intake));
        assertEquals(2,intake.path("stats").get(2).path("value").asInt());
    }
}
