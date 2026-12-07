package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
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

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:class_management;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000","logging.level.root=WARN","debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ClassManagementIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    User admin,manager,lecturer;
    UUID course,room;

    @BeforeEach void setup() {
        admin=account("ADMIN");manager=account("MANAGER");lecturer=account("LECTURER");
        course=course(manager);room=UUID.randomUUID();
        jdbc.update("INSERT INTO m_classroom(id,code,name,name_key) VALUES (?,?,?,?)",room,room.toString(),"Phòng "+room,"phòng "+room);
    }
    User account(String role) {
        User value=new User();value.email=UUID.randomUUID()+"@class.test";value.fullName="Học viên "+UUID.randomUUID();
        value.passwordHash="unused-test-hash";value.role=roles.findByCode(role).orElseThrow();return users.saveAndFlush(value);
    }
    UUID course(User owner) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,?,?,'Điện',3,12,1000,'Thực hành','OPEN',?,20)",id,id.toString(),"Khóa "+id,owner.id);
        jdbc.update("INSERT INTO course_lecturers(course_id,lecturer_id) VALUES (?,?)",id,lecturer.id);return id;
    }
    Map<String,Object> values(Object...pairs) {
        var result=new LinkedHashMap<String,Object>();for(int i=0;i<pairs.length;i+=2)result.put((String)pairs[i],pairs[i+1]);return result;
    }
    Map<String,Object> classInput() {return values("courseId",course.toString(),"name","Lớp thực hành","lecturerId",lecturer.id,"capacity",20,"startsOn","2027-01-04","endsOn","2027-03-31");}
    String path(String code,String id) {return "/api/workspace/screens/"+code+(id==null?"":"/"+id);}
    JsonNode body(MvcResult result)throws Exception {return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));}
    ResultActions read(User actor,String code,String id)throws Exception {return mvc.perform(get(path(code,id)).with(user(actor.email).roles(actor.getRoleCode())));}
    JsonNode view(User actor,String code,String id)throws Exception {return body(read(actor,code,id).andExpect(status().isOk()).andReturn());}
    ResultActions write(User actor,String code,String id,Map<String,Object> input)throws Exception {return mvc.perform(post(path(code,id)).with(user(actor.email).roles(actor.getRoleCode())).with(csrf()).contentType("application/json").content(json.writeValueAsString(input)));}
    String createClass(Map<String,Object> input)throws Exception {UUID id=UUID.randomUUID();jdbc.update("INSERT INTO training_classes(id,code,name,course_id,manager_id,lecturer_id,capacity,starts_on,ends_on,status,total_sessions) VALUES (?,?,'Lớp legacy',?,?,?,?,?,? ,'PLANNED',12)",id,id.toString(),course,manager.id,lecturer.id,input.get("capacity"),input.get("startsOn"),input.get("endsOn"));return id.toString();}
    String createClass()throws Exception {return createClass(classInput());}
    long version(String id)throws Exception {return view(manager,"ClassDetail",id).path("record").path("version").asLong();}
    Map<String,Object> session(String id) {return values("classId",id,"title","Buổi thực hành","startsAt","2027-01-04T08:00:00+07:00","endsAt","2027-01-04T10:00:00+07:00","classroomId",room.toString(),"changeNote","Lập lịch lớp");}

    @Test
    @Transactional
    void everyManagerTracksAdmissionLearnersOfASharedClassNobodyManages() throws Exception {
        UUID classId=UUID.fromString(createClass());
        jdbc.update("""
                UPDATE training_classes SET course_id=?,plan_fixed=TRUE,status='ACTIVE',plan_year=2027,manager_id=NULL,
                    weekdays='1',start_time=TIME '08:00',end_time=TIME '10:00',classroom_id=? WHERE id=?
                """,UUID.fromString("64000000-0000-0000-0000-000000000001"),room,classId);
        User admitted=account("STUDENT"), owned=account("STUDENT"), otherManager=account("MANAGER");
        // Admissions creates the learner profile without an individual manager.
        jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,NULL)",admitted.id);
        jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,?)",owned.id,otherManager.id);
        for(User learner:List.of(admitted,owned))
            jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",UUID.randomUUID(),classId,learner.id);
        UUID session=UUID.randomUUID();var yesterday=OffsetDateTime.now().minusDays(1);
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,attendance_finalized) VALUES (?,?,?,?,?,TRUE)",session,classId,"Buổi đã học",yesterday,yesterday.plusHours(1));
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'PRESENT')",UUID.randomUUID(),session,admitted.id);

        String admittedRow="$.related.students[?(@.studentId == "+admitted.id+")]";
        read(manager,"ClassProgressDetail",classId.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.related.students.length()").value(1))
                .andExpect(jsonPath(admittedRow+".attendedSessions").value(1))
                .andExpect(jsonPath(admittedRow+".finalizedSessions").value(1));
        mvc.perform(get("/api/workspace/classes/"+classId+"/students/"+admitted.id).with(user(manager.email).roles("MANAGER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.record.email").value(admitted.email));
        // A learner another manager owns stays private to that manager.
        mvc.perform(get("/api/workspace/classes/"+classId+"/students/"+owned.id).with(user(manager.email).roles("MANAGER")))
                .andExpect(status().isNotFound());
        read(otherManager,"ClassProgressDetail",classId.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.related.students.length()").value(2));
    }

    @Test
    @Transactional
    void assignedManagerSeesTheClassRosterAndOnlyItsPublishedScoresAndAttendance() throws Exception {
        UUID classId=UUID.fromString(createClass()), otherClassId=UUID.fromString(createClass());
        User learner=account("STUDENT"), outsider=account("STUDENT"), otherManager=account("MANAGER");
        UUID fixedCourse=UUID.fromString("64000000-0000-0000-0000-000000000001");
        jdbc.update("""
                UPDATE training_classes SET course_id=?,plan_fixed=TRUE,status='ACTIVE',plan_year=2027,
                    weekdays='1',start_time=TIME '08:00',end_time=TIME '10:00',classroom_id=? WHERE id=?
                """,fixedCourse,room,classId);
        jdbc.update("UPDATE training_classes SET status='COMPLETED' WHERE id=?",otherClassId);
        jdbc.update("INSERT INTO student_profiles(user_id,address) VALUES (?,?)",learner.id,"Hà Nội");
        UUID enrollment=UUID.randomUUID(), otherEnrollment=UUID.randomUUID();
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",enrollment,classId,learner.id);
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",otherEnrollment,otherClassId,learner.id);
        var yesterday=OffsetDateTime.now().minusDays(1);
        jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,0,?)",
                UUID.randomUUID(),enrollment,"Điểm kiểm tra lần 1",yesterday);
        jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score) VALUES (?,?,?,8)",
                UUID.randomUUID(),enrollment,"Điểm kiểm tra lần 2");
        jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,9,?)",
                UUID.randomUUID(),otherEnrollment,"Điểm kiểm tra cuối kỳ",yesterday);
        UUID marked=UUID.randomUUID(), upcoming=UUID.randomUUID(), otherSession=UUID.randomUUID();
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,attendance_finalized) VALUES (?,?,?,?,?,TRUE)",
                marked,classId,"Buổi đã học",yesterday,yesterday.plusHours(1));
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at) VALUES (?,?,?,?,?)",
                upcoming,classId,"Buổi sắp tới",yesterday.plusDays(2),yesterday.plusDays(2).plusHours(1));
        jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at) VALUES (?,?,?,?,?)",
                otherSession,otherClassId,"Buổi lớp khác",yesterday,yesterday.plusHours(1));
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'PRESENT')",
                UUID.randomUUID(),marked,learner.id);
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'ABSENT')",
                UUID.randomUUID(),otherSession,learner.id);

        mvc.perform(get(path("ListClass",null)).param("status","ACTIVE").with(user(manager.email).roles("MANAGER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id == '"+classId+"')]").isNotEmpty())
                .andExpect(jsonPath("$.items[?(@.id == '"+otherClassId+"')]").isEmpty());
        read(manager,"ClassDetail",classId.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.record.lecturerName").value(lecturer.fullName))
                .andExpect(jsonPath("$.related.students[0].studentId").value(learner.id.intValue()));
        User graded=account("STUDENT");UUID gradedEnrollment=UUID.randomUUID();
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",gradedEnrollment,classId,graded.id);
        jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'ABSENT')",UUID.randomUUID(),marked,graded.id);
        for(var score:List.of(Map.entry("Điểm kiểm tra lần 1",6),Map.entry("Điểm kiểm tra lần 2",7),Map.entry("Điểm kiểm tra cuối kỳ",8)))
            jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,?,?)",
                    UUID.randomUUID(),gradedEnrollment,score.getKey(),score.getValue(),yesterday);
        String learnerRow="$.related.students[?(@.studentId == "+learner.id+")]",gradedRow="$.related.students[?(@.studentId == "+graded.id+")]";
        // Class management keeps a plain roster; attendance and scores are on the separate tracking screen.
        read(manager,"ClassDetail",classId.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.related.students.length()").value(2))
                .andExpect(jsonPath("$.related.students[0].totalScore").doesNotExist());
        mvc.perform(get(path("ListClassProgress",null)).param("status","ACTIVE").with(user(manager.email).roles("MANAGER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id == '"+classId+"')]").isNotEmpty())
                .andExpect(jsonPath("$.canWrite").value(false));
        read(lecturer,"ClassProgressDetail",classId.toString()).andExpect(status().isForbidden());
        read(manager,"ClassProgressDetail",classId.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.canWrite").value(false))
                .andExpect(jsonPath("$.related.students.length()").value(2))
                .andExpect(jsonPath(learnerRow+".totalSessions").value(2))
                .andExpect(jsonPath(learnerRow+".finalizedSessions").value(1))
                .andExpect(jsonPath(learnerRow+".attendedSessions").value(1))
                .andExpect(jsonPath(learnerRow+".absentSessions").value(0))
                .andExpect(jsonPath(learnerRow+".attendanceRate").value(100.0))
                .andExpect(jsonPath(learnerRow+".firstTestScore").value(0.0))
                // Unpublished scores and scores from the learner's other class stay hidden.
                .andExpect(jsonPath(learnerRow+".secondTestScore").value(org.hamcrest.Matchers.contains((Object)null)))
                .andExpect(jsonPath(learnerRow+".finalTestScore").value(org.hamcrest.Matchers.contains((Object)null)))
                .andExpect(jsonPath(learnerRow+".totalScore").value(org.hamcrest.Matchers.contains((Object)null)))
                .andExpect(jsonPath(gradedRow+".attendedSessions").value(0))
                .andExpect(jsonPath(gradedRow+".absentSessions").value(1))
                .andExpect(jsonPath(gradedRow+".attendanceRate").value(0.0))
                .andExpect(jsonPath(gradedRow+".finalTestScore").value(8.0))
                .andExpect(jsonPath(gradedRow+".totalScore").value(7.1));
        read(otherManager,"ClassDetail",classId.toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.related.students").isEmpty());
        String endpoint="/api/workspace/classes/"+classId+"/students/";
        mvc.perform(get(endpoint+learner.id).with(user(manager.email).roles("MANAGER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.record.address").value("Hà Nội"))
                .andExpect(jsonPath("$.classRecord.lecturerName").value(lecturer.fullName))
                .andExpect(jsonPath("$.grades.length()").value(1)).andExpect(jsonPath("$.grades[0].score").value(0))
                .andExpect(jsonPath("$.grades[0].weight").value(30))
                .andExpect(jsonPath("$.attendance.length()").value(2))
                .andExpect(jsonPath("$.attendance[0].status").value("PRESENT"))
                .andExpect(jsonPath("$.attendance[1].id").value(upcoming.toString()))
                .andExpect(jsonPath("$.attendance[1].status").isEmpty())
                .andExpect(jsonPath("$.academicDetails.attendedSessions").value(1));
        mvc.perform(get(endpoint+outsider.id).with(user(manager.email).roles("MANAGER"))).andExpect(status().isNotFound());
        mvc.perform(get(endpoint+learner.id).with(user(otherManager.email).roles("MANAGER"))).andExpect(status().isNotFound());
        mvc.perform(get(endpoint+learner.id).with(user(lecturer.email).roles("LECTURER"))).andExpect(status().isForbidden());
        jdbc.update("DELETE FROM role_function WHERE role_id=6 AND function_code='ClassProgressDetail'");
        mvc.perform(get(endpoint+learner.id).with(user(manager.email).roles("MANAGER"))).andExpect(status().isForbidden());
        jdbc.update("INSERT INTO role_function(role_id,function_code) VALUES (6,'ClassProgressDetail')");
        mvc.perform(get(endpoint+learner.id).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk());
        jdbc.update("DELETE FROM role_function WHERE role_id=6 AND function_code='StudentProfileDetail'");
        mvc.perform(get(endpoint+learner.id).with(user(manager.email).roles("MANAGER"))).andExpect(status().isForbidden());
    }

    @Test void sessionsRespectClassDatesAndRoomTeacherConflicts()throws Exception {
        String target=createClass();var input=session(target);input.put("startsAt","2027-01-03T08:00:00+07:00");input.put("endsAt","2027-01-03T10:00:00+07:00");
        write(admin,"TimeTable_EditSession",null,input).andExpect(status().isBadRequest());
        input=session(target);input.put("endsAt","2027-04-01T00:01:00+07:00");write(admin,"TimeTable_EditSession",null,input).andExpect(status().isBadRequest());
        write(admin,"TimeTable_EditSession",null,session(target)).andExpect(status().isOk());
        write(admin,"TimeTable_EditSession",null,session(target)).andExpect(status().isConflict());
        String other=createClass();write(admin,"TimeTable_EditSession",null,session(other)).andExpect(status().isConflict());
        var edit=values("version",version(target),"status","PLANNED","lecturerId",lecturer.id,"capacity",20,"startsOn","2027-01-05","endsOn","2027-03-31","changeNote","Đổi ngày khai giảng");
        write(admin,"EditClass",target,edit).andExpect(status().isBadRequest());
        jdbc.update("UPDATE training_classes SET status='CANCELLED' WHERE id=?",UUID.fromString(target));
        write(admin,"TimeTable_EditSession",null,session(target)).andExpect(status().isConflict());
    }
}
