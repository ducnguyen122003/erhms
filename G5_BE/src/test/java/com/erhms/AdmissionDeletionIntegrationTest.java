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

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:admission_deletion;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","logging.level.root=WARN","debug=false"})
@AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class AdmissionDeletionIntegrationTest {
    static final String LIST="/api/workspace/screens/ListAdmissionApplication";
    static final String DELETE=LIST+"/new/actions/delete-cancelled";
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired UserRepository users;@Autowired RoleRepository roles;
    User hr,otherHr,manager;String term;

    User actor(String role){var user=new User();user.email=UUID.randomUUID()+"@deletion.test";user.fullName="Kiểm thử "+role;user.passwordHash="fixture";user.role=roles.findByCode(role).orElseThrow();return users.saveAndFlush(user);}
    @BeforeEach void setup(){hr=actor("HR");otherHr=actor("HR");manager=actor("MANAGER");term=UUID.randomUUID().toString();}

    UUID admission(User owner,String status){
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,contact_time,created_date) VALUES (?,?,'0912345678',?,'Khóa điện','any',CURRENT_TIMESTAMP)",id,term+" Học viên",id+"@gmail.com");
        jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,discontinuation_reason) VALUES (?,?,?,?,?)",UUID.randomUUID(),id,owner.id,status,"NOT_PROCEEDING".equals(status)?"Đã đăng ký nơi khác":null);
        jdbc.update("INSERT INTO consultation_notes(id,consultation_id,actor_id,channel,outcome,content) VALUES (?,?,?,'PHONE',?,'Đã gọi điện')",UUID.randomUUID(),id,owner.id,status);
        jdbc.update("INSERT INTO user_notifications(id,recipient_id,title,content,target_screen,target_id) VALUES (?,?,'Hồ sơ','Nội dung','ListAdmissionApplicationDetail',?)",UUID.randomUUID(),owner.id,id.toString());
        return id;
    }
    UUID document(UUID admission){
        UUID file=UUID.randomUUID();byte[] bytes="%PDF-1.4".getBytes(StandardCharsets.US_ASCII);
        jdbc.update("INSERT INTO workflow_files(id,uploaded_by,filename,content_type,file_size,file_data) VALUES (?,?,'scan.pdf','application/pdf',?,?)",file,hr.id,bytes.length,bytes);
        jdbc.update("INSERT INTO admission_profile_documents(id,consultation_id,document_type,file_id,submitted_by) VALUES (?,?,'IDENTITY_CARD',?,?)",UUID.randomUUID(),admission,file,hr.id);
        return file;
    }
    JsonNode tab(User actor,String tab)throws Exception{
        var result=mvc.perform(get(LIST).param("tab",tab).param("q",term).with(user(actor.email).roles(actor.getRoleCode()))).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
    Map<String,JsonNode> rows(JsonNode list){var rows=new HashMap<String,JsonNode>();list.path("items").forEach(row->rows.put(row.path("id").asText(),row));return rows;}
    ResultActions delete(User actor,Map<?,?>... admissions)throws Exception{
        return mvc.perform(post(DELETE).with(user(actor.email).roles(actor.getRoleCode())).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("admissions",List.of(admissions)))));
    }
    Map<String,Object> pick(JsonNode row){return Map.of("id",row.path("id").asText(),"version",row.path("version").asLong());}
    long count(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}

    @Test void cancelledDossiersHaveTheirOwnListAndLeaveTheIntakeQueue()throws Exception{
        UUID fresh=admission(hr,"NEW"),cancelled=admission(hr,"NOT_PROCEEDING");admission(otherHr,"NOT_PROCEEDING");
        var list=tab(hr,"cancelled");
        assertEquals(Set.of(cancelled.toString()),rows(list).keySet());
        assertTrue(list.path("canDelete").asBoolean());
        var row=rows(list).get(cancelled.toString());
        assertTrue(row.path("canDelete").asBoolean());assertEquals("Đã đăng ký nơi khác",row.path("discontinuationReason").asText());
        assertEquals(Set.of(fresh.toString()),rows(tab(hr,"intake")).keySet());
        assertFalse(tab(hr,"intake").path("canDelete").asBoolean());
        assertEquals(1,tab(hr,"intake").path("stats").get(0).path("value").asInt());
        mvc.perform(get(LIST).param("tab","cancelled").with(user(manager.email).roles("MANAGER"))).andExpect(status().isForbidden());
    }

    @Test void deletingRemovesTheDossierWithEverythingRecordedForIt()throws Exception{
        UUID first=admission(hr,"NOT_PROCEEDING"),second=admission(hr,"NOT_PROCEEDING"),kept=admission(hr,"NOT_PROCEEDING");
        UUID file=document(first);document(second);
        var rows=rows(tab(hr,"cancelled"));
        delete(hr,pick(rows.get(first.toString())),pick(rows.get(second.toString())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deletedCount").value(2)).andExpect(jsonPath("$.notice").value("Đã xóa vĩnh viễn 2 hồ sơ hủy."));
        for(UUID id:List.of(first,second)){
            assertEquals(0,count("SELECT COUNT(*) FROM consultation_registrations WHERE id=?",id));
            assertEquals(0,count("SELECT COUNT(*) FROM consultation_followups WHERE consultation_id=?",id));
            assertEquals(0,count("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=?",id));
            assertEquals(0,count("SELECT COUNT(*) FROM admission_profile_documents WHERE consultation_id=?",id));
            assertEquals(0,count("SELECT COUNT(*) FROM user_notifications WHERE target_id=?",id.toString()));
        }
        assertEquals(0,count("SELECT COUNT(*) FROM workflow_files WHERE id=?",file));
        assertEquals(1,count("SELECT COUNT(*) FROM consultation_registrations WHERE id=?",kept));
        assertEquals(1,count("SELECT COUNT(*) FROM consultation_notes WHERE consultation_id=?",kept));
        assertEquals(Set.of(kept.toString()),rows(tab(hr,"cancelled")).keySet());
    }

    @Test void onlyUnchangedCancelledDossiersInTheActorsScopeCanBeDeleted()throws Exception{
        UUID cancelled=admission(hr,"NOT_PROCEEDING"),active=admission(hr,"NEEDS_COUNSELING"),foreign=admission(otherHr,"NOT_PROCEEDING");
        var row=pick(rows(tab(hr,"cancelled")).get(cancelled.toString()));
        long version=((Number)row.get("version")).longValue();
        var activeRow=Map.of("id",active.toString(),"version",version);
        // One invalid dossier rejects the whole selection.
        delete(hr,row,activeRow).andExpect(status().isConflict());
        assertEquals(1,count("SELECT COUNT(*) FROM consultation_registrations WHERE id=?",cancelled));
        delete(hr,Map.of("id",cancelled.toString(),"version",version+1)).andExpect(status().isConflict());
        delete(hr,Map.of("id",foreign.toString(),"version",version)).andExpect(status().is4xxClientError());
        assertEquals(1,count("SELECT COUNT(*) FROM consultation_registrations WHERE id=?",foreign));
        delete(hr,row,row).andExpect(status().isBadRequest());
        delete(hr).andExpect(status().isBadRequest());
        delete(manager,row).andExpect(status().isForbidden());
        jdbc.update("UPDATE consultation_followups SET forwarded_at=CURRENT_TIMESTAMP WHERE consultation_id=?",cancelled);
        assertFalse(rows(tab(hr,"cancelled")).get(cancelled.toString()).path("canDelete").asBoolean());
        delete(hr,pick(rows(tab(hr,"cancelled")).get(cancelled.toString()))).andExpect(status().isConflict());
        assertEquals(1,count("SELECT COUNT(*) FROM consultation_registrations WHERE id=?",cancelled));
    }
}
