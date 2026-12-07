package com.erhms;

import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.role.repository.RoleRepository;
import com.erhms.workspace.CourseCompletion;
import com.erhms.workspace.WorkflowData;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:screen_workflows;MODE=PostgreSQL;DB_CLOSE_DELAY=-1","logging.level.root=WARN","debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ScreenWorkflowIntegrationTest {
 @Autowired MockMvc mvc;@Autowired UserRepository users;@Autowired RoleRepository roles;@Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;
 @Autowired WorkflowData workflowData;@Autowired PlatformTransactionManager transactionManager;
 @Autowired CourseCompletion courseCompletion;
 Map<String,User> actors;User admin,manager,lecturer,student,hr,it,otherStudent,otherManager,otherHr;
 static final String GROUP="10000000-0000-0000-0000-000000000001",LOCATION="20000000-0000-0000-0000-000000000001",PROFESSION="30000000-0000-0000-0000-000000000001",ROOM="40000000-0000-0000-0000-000000000001";
 @BeforeEach void setup(){
  for(String[] entry:List.of(new String[]{"m_equipment_group",GROUP,"Điện"},new String[]{"m_storage_location",LOCATION,"Kho A"},new String[]{"m_profession",PROFESSION,"Điện"},new String[]{"m_classroom",ROOM,"P-01"}))jdbc.update("INSERT INTO "+entry[0]+"(id,code,name,name_key) VALUES (?,?,?,?)",UUID.fromString(entry[1]),"FIXTURE",entry[2],entry[2].toLowerCase(Locale.ROOT));actors=new LinkedHashMap<>();for(String role:List.of("ADMIN","MANAGER","LECTURER","STUDENT","HR","IT_SUPPORT"))actors.put(role,create(role));admin=actors.get("ADMIN");manager=actors.get("MANAGER");lecturer=actors.get("LECTURER");student=actors.get("STUDENT");hr=actors.get("HR");it=actors.get("IT_SUPPORT");otherStudent=create("STUDENT");otherManager=create("MANAGER");otherHr=create("HR");}
 User create(String role){User u=new User();u.email=UUID.randomUUID()+(role.equals("STUDENT")?"@gmail.com":"@screen.test");u.fullName="Kiểm thử "+role+" "+UUID.randomUUID().toString().substring(0,6);u.passwordHash="not-a-login-fixture";u.role=roles.findByCode(role).orElseThrow();return users.saveAndFlush(u);}
 String path(String code,String id){return "/api/workspace/screens/"+code+(id==null?"":"/"+id);}
 ResultActions read(User user,String code,String id)throws Exception{return mvc.perform(get(path(code,id)).with(user(user.email).roles(user.getRoleCode())));}
 JsonNode body(MvcResult result)throws Exception{return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));}
 JsonNode view(User user,String code,String id)throws Exception{return body(read(user,code,id).andExpect(status().isOk()).andReturn());}
 ResultActions write(User user,String code,String id,Map<String,Object> input)throws Exception{return mvc.perform(post(path(code,id)).with(user(user.email).roles(user.getRoleCode())).with(csrf()).contentType("application/json").content(json.writeValueAsString(input)));}
 JsonNode save(User user,String code,String id,Map<String,Object> input)throws Exception{return body(write(user,code,id,input).andExpect(status().isOk()).andReturn());}
 ResultActions act(User user,String code,String id,String action,Map<String,Object> input)throws Exception{return mvc.perform(post(path(code,id)+"/actions/"+action).with(user(user.email).roles(user.getRoleCode())).with(csrf()).contentType("application/json").content(json.writeValueAsString(input)));}
 JsonNode action(User user,String code,String id,String action,Map<String,Object> input)throws Exception{return body(act(user,code,id,action,input).andExpect(status().isOk()).andReturn());}
 Map<String,Object> values(Object...pairs){Map<String,Object> result=new LinkedHashMap<>();for(int i=0;i<pairs.length;i+=2)result.put((String)pairs[i],pairs[i+1]);return result;}
 long version(User u,String code,String id)throws Exception{return view(u,code,id).path("record").path("version").asLong();}
 Map<String,Object> courseInput(){return values("name","Khóa thực hành","code","KH-"+UUID.randomUUID().toString().substring(0,8),"professionId",PROFESSION,"managerId",manager.id,"durationMonths",3,"totalSessions",2,"classCapacity",10,"tuitionFee",1000,"objectives","Kỹ năng thực hành","entryRequirements","Theo hồ sơ","status","OPEN","assessments",List.of(values("title","Thực hành","weight",100)),"lecturers",List.of(values("id",lecturer.id)));}
 String createCourse()throws Exception{UUID id=UUID.randomUUID();jdbc.update("INSERT INTO training_courses(id,code,name,profession,profession_id,manager_id,duration_months,total_sessions,class_capacity,tuition_fee,objectives,status) VALUES (?,?,'Khóa thực hành','Điện',?,?,3,1,10,1000,'Kỹ năng thực hành','OPEN')",id,id.toString(),UUID.fromString(PROFESSION),manager.id);jdbc.update("INSERT INTO course_lecturers(course_id,lecturer_id) VALUES (?,?)",id,lecturer.id);jdbc.update("INSERT INTO course_assessments(id,course_id,title,weight) VALUES (?, ?,'Thực hành',100)",UUID.randomUUID(),id);return id.toString();}
 @Test void everyImportedBusinessScreenHasAWorkingEndpointAndDefaultsMatchTheWorkbook()throws Exception{
  var source=json.readValue(new ClassPathResource("workspace/screen-catalog.json").getInputStream(),new TypeReference<List<Map<String,Object>>>(){});
  for(var screen:source){String code=(String)screen.get("code");if(screen.containsKey("masterType")||"student_accounts".equals(screen.get("kind"))||Boolean.TRUE.equals(screen.get("public"))||!code.equals(screen.get("functionCode")))continue;
   @SuppressWarnings("unchecked")List<String> permitted=(List<String>)screen.get("roles");
   for(String role:actors.keySet()){
    var request=read(actors.get(role),code,null);
    if(permitted.contains(role))request.andExpect(status().isOk());else request.andExpect(status().isForbidden());
   }
  }
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM role_function WHERE function_code='SendNotification' AND role_id IN(1,2,7)",Integer.class));
 }
 @Test void studentProfileDetailsRoundTripAndRespectExistingScope()throws Exception{
  String id=student.id.toString();
  jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,?)",student.id,manager.id);
  var legacy=values("version",0,"fullName","Nguyễn Minh An","dateOfBirth","2001-05-19","phone","0912345678",
    "address","Địa chỉ liên hệ","identityNumber","001234567890","emergencyName","Liên hệ","emergencyPhone","0912345679");
  var input=new LinkedHashMap<>(legacy);
  var extended=values("familyName","Nguyễn","middleName","Minh","givenName","An","gender","Nữ","ethnicity","Kinh",
    "religion","Không","nationality","Việt Nam","alternateEmail","alternate@gmail.com","homePhone","024 1234 5678",
    "province","Hà Nội","ward","Ba Đình","identityIssuedOn","2021-04-07","identityIssuePlace","Cơ quan cấp",
    "passportNumber","A0012345","passportExpiresOn","2032-03-04","parentName","Nguyễn Văn B",
    "parentOccupation","Kỹ thuật viên","parentWorkplace","Xưởng thực hành","parentPhone","0912345679",
    "parentEmail","parent@gmail.com","parentAddress","Địa chỉ của phụ huynh","campus","Cơ sở Hà Nội",
    "major","Kỹ thuật máy tính","cohort","K17");
  input.putAll(extended);
  write(otherManager,"EditStudentProfile",id,input).andExpect(status().isNotFound());
  write(student,"EditStudentProfile",id,input).andExpect(status().isForbidden());
  input.put("parentEmail","sai-email");
  write(manager,"EditStudentProfile",id,input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.parentEmail").exists());
  input.putAll(extended);
  save(manager,"EditStudentProfile",id,input);
  for(var record:List.of(view(manager,"StudentProfileDetail",id).path("record"),
      view(student,"StudentProfileDetail_Student",null).path("record"))){
   assertEquals("Nguyễn Minh An",record.path("fullName").asText());
   assertEquals(student.email,record.path("email").asText());
   assertEquals("001234567890",record.path("identityNumber").asText());
   for(var field:extended.entrySet())assertEquals(field.getValue(),record.path(field.getKey()).asText(),field.getKey());
  }
  var other=view(otherStudent,"StudentProfileDetail_Student",id).path("record");
  assertEquals(otherStudent.id,other.path("id").asLong());
  assertFalse(other.path("parentName").isTextual());
  assertFalse(view(manager,"ListStudent",null).path("items").get(0).has("parentEmail"));
  legacy.put("version",1);
  save(manager,"EditStudentProfile",id,legacy);
  assertEquals("parent@gmail.com",view(manager,"StudentProfileDetail",id).path("record").path("parentEmail").asText());
 }

 @Test void managerReadsOnlyLearnersAndPublishedResultsWithinTheSelectedClass() throws Exception {
  String course="64000000-0000-0000-0000-000000000001";
  UUID classId=gradingClass(course), otherClass=gradingClass(course);
  LocalDate today=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
  jdbc.update("""
    UPDATE training_classes SET plan_fixed=TRUE,status='PLANNED',plan_year=?,starts_on=?,ends_on=?,
      weekdays='1',start_time=TIME '08:00:00',end_time=TIME '10:00:00',classroom_id=? WHERE id=?
    """,today.getYear(),today,today.plusMonths(1),UUID.fromString(ROOM),classId);
  jdbc.update("INSERT INTO student_profiles(user_id,parent_name) VALUES (?,?)",student.id,"Người liên hệ");
  jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,?)",otherStudent.id,otherManager.id);
  UUID enrollment=enrollForGrading(classId,student);
  enrollForGrading(classId,otherStudent);
  UUID otherEnrollment=enrollForGrading(otherClass,student);
  User outsider=create("STUDENT");
  enrollForGrading(otherClass,outsider);
  OffsetDateTime now=OffsetDateTime.now();
  UUID firstSession=UUID.randomUUID(), futureSession=UUID.randomUUID(), otherSession=UUID.randomUUID();
  jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,attendance_finalized) VALUES (?,?,?,?,?,TRUE)",
    firstSession,classId,"Buổi đã chốt",now.minusDays(2),now.minusDays(2).plusHours(2));
  jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at) VALUES (?,?,?,?,?)",
    futureSession,classId,"Buổi sắp học",now.plusDays(2),now.plusDays(2).plusHours(2));
  jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at) VALUES (?,?,?,?,?)",
    otherSession,otherClass,"Buổi của lớp khác",now.minusDays(1),now.minusDays(1).plusHours(2));
  jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'LATE')",UUID.randomUUID(),firstSession,student.id);
  jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'ABSENT')",UUID.randomUUID(),otherSession,student.id);
  String firstTest="Điểm kiểm tra lần 1";
  jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,?,?)",
    UUID.randomUUID(),enrollment,firstTest,7,now.minusHours(4));
  jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,?,?)",
    UUID.randomUUID(),enrollment,firstTest,8,now.minusHours(2));
  jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score) VALUES (?,?,?,?)",
    UUID.randomUUID(),enrollment,"Điểm kiểm tra lần 2",10);
  jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?,?,?,?)",
    UUID.randomUUID(),otherEnrollment,"Điểm lớp khác",9,now.minusHours(2));

  mvc.perform(get(path("ListClass",null)).param("status","ACTIVE").with(user(manager.email).roles("MANAGER")))
    .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id == '"+classId+"')].lecturerName",
      org.hamcrest.Matchers.hasItem(lecturer.fullName)));
  read(manager,"ClassDetail",classId.toString()).andExpect(status().isOk())
    .andExpect(jsonPath("$.related.students.length()").value(2));
  read(otherManager,"ClassDetail",classId.toString()).andExpect(status().isOk())
    .andExpect(jsonPath("$.related.students.length()").value(1))
    .andExpect(jsonPath("$.related.students[0].studentId").value(otherStudent.id));

  String url="/api/workspace/classes/"+classId+"/students/"+student.id;
  mvc.perform(get(url).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk())
    .andExpect(jsonPath("$.record.email").value(student.email))
    .andExpect(jsonPath("$.record.parentName").value("Người liên hệ"))
    .andExpect(jsonPath("$.classRecord.lecturerName").value(lecturer.fullName))
    .andExpect(jsonPath("$.grades.length()").value(1))
    .andExpect(jsonPath("$.grades[0].title").value(firstTest))
    .andExpect(jsonPath("$.grades[0].score").value(8))
    .andExpect(jsonPath("$.attendance.length()").value(2))
    .andExpect(jsonPath("$.attendance[0].status").value("LATE"))
    .andExpect(jsonPath("$.attendance[1].id").value(futureSession.toString()))
    .andExpect(jsonPath("$.attendance[1].status").isEmpty())
    .andExpect(jsonPath("$.academicDetails.attendedSessions").value(1));
  mvc.perform(get(url).with(user(otherManager.email).roles("MANAGER"))).andExpect(status().isNotFound());
  mvc.perform(get("/api/workspace/classes/"+classId+"/students/"+outsider.id).with(user(manager.email).roles("MANAGER")))
    .andExpect(status().isNotFound());
  mvc.perform(get(url).with(user(admin.email).roles("ADMIN"))).andExpect(status().isForbidden());
  jdbc.update("DELETE FROM role_function WHERE role_id=6 AND function_code='StudentProfileDetail'");
  mvc.perform(get(url).with(user(manager.email).roles("MANAGER"))).andExpect(status().isForbidden());
 }

 @Test void publicCourseCatalogueOnlyExposesPublishedContentAndNoInternalAssignment()throws Exception{
  String legacy=createCourse();mvc.perform(get("/api/public/training-courses/"+legacy)).andExpect(status().isNotFound());
  String course="64000000-0000-0000-0000-000000000001";var published=body(mvc.perform(get("/api/public/training-courses/"+course)).andExpect(status().isOk()).andReturn());assertFalse(published.has("managerId"));assertFalse(published.has("version"));
  jdbc.update("UPDATE training_courses SET status='DRAFT' WHERE id=?",UUID.fromString(course));mvc.perform(get("/api/public/training-courses/"+course)).andExpect(status().isNotFound());
 }
 @Test void onlyAdminCanManageCoursesEvenIfAnotherRoleHasAnAccidentalGrant()throws Exception{
  String course=createCourse();read(admin,"CourseDetail",course).andExpect(status().isForbidden());write(admin,"AddCourse",null,courseInput()).andExpect(status().isForbidden());write(admin,"EditCourse",course,courseInput()).andExpect(status().isForbidden());
  for(User actor:actors.values())if(!actor.equals(admin)){
   for(String code:List.of("ListCourse","AddCourse","EditCourse","CourseDetail")){
    read(actor,code,code.equals("EditCourse")||code.equals("CourseDetail")?course:null).andExpect(status().isForbidden());
    jdbc.update("INSERT INTO role_function(role_id,function_code) VALUES (?,?)",actor.getRoleId(),code);
    read(actor,code,code.equals("EditCourse")||code.equals("CourseDetail")?course:null).andExpect(status().isForbidden());
   }
   write(actor,"AddCourse",null,courseInput()).andExpect(status().isForbidden());
   write(actor,"EditCourse",course,courseInput()).andExpect(status().isForbidden());
  }
  mvc.perform(post(path("AddCourse",null)).with(user(admin.email).roles("ADMIN")).contentType("application/json").content("{}")).andExpect(status().isForbidden());
 }
 @Test void schedulesBlockOverlapsForRoomClassAndLecturerAndRejectStaleEdits()throws Exception{
  UUID classId=gradingClass(createCourse());
  enrollForGrading(classId,student);
  String cl=classId.toString();
  jdbc.update("UPDATE training_classes SET plan_fixed=FALSE WHERE id=?",UUID.fromString(cl));jdbc.update("DELETE FROM training_sessions WHERE class_id=?",UUID.fromString(cl));
  var session=values("classId",cl,"title","Thực hành","startsAt","2026-11-15T01:00:00Z","endsAt","2026-11-15T03:00:00Z","classroomId",ROOM,"changeNote","Lập lịch");String id=save(admin,"TimeTable_EditSession",null,session).path("id").asText();
  write(admin,"TimeTable_EditSession",null,session).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TIMETABLE_CONFLICT"));
  jdbc.update("UPDATE m_classroom SET name='Phòng đã đổi tên',name_key='phòng đã đổi tên' WHERE id=?",UUID.fromString(ROOM));
  assertEquals("Phòng đã đổi tên",view(admin,"TimeTable_EditSession",id).path("record").path("room").asText());
  write(admin,"TimeTable_EditSession",null,session).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TIMETABLE_CONFLICT"));
  session.put("version",9);write(admin,"TimeTable_EditSession",id,session).andExpect(status().isConflict());
  write(lecturer,"TimeTable_EditSession",id,session).andExpect(status().isForbidden());
  assertEquals(1,view(student,"TimeTable_Student",null).path("total").asInt());assertEquals(0,view(otherStudent,"TimeTable_Student",null).path("total").asInt());
  jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",UUID.randomUUID(),UUID.fromString(cl),otherStudent.id);
  assertEquals(1,view(student,"TimeTable_Student",id).path("related").path("attendance").size());
  mvc.perform(get(path("TimeTable_Manager",null)).param("from","2026-11-15").param("to","2026-11-15").with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.stats[0].value").value(1));
  mvc.perform(get(path("TimeTable_Manager",null)).param("from","2026-11-16").param("to","2026-11-22").with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.stats[0].value").value(0));
  assertEquals(0,view(admin,"TimeTable_Conflict",null).path("total").asInt());
  jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room) VALUES (?,?,?,? ,?,?)",UUID.randomUUID(),UUID.fromString(cl),"Lịch cũ đang xung đột",OffsetDateTime.parse("2026-11-15T02:00:00Z"),OffsetDateTime.parse("2026-11-15T04:00:00Z"),"P-01");
  assertEquals(2,view(admin,"TimeTable_Conflict",null).path("total").asInt());
 }
 @Test void enrolledStudentAppearsForAttendanceGradingAndClosure()throws Exception{
  String course=createCourse();
  List<String> tests=List.of("Điểm kiểm tra lần 1","Điểm kiểm tra lần 2","Điểm kiểm tra cuối kỳ");
  configureGraduationAssessments(course,tests);
  UUID classId=gradingClass(course);
  String cl=classId.toString();
  String enrollment=enrollForGrading(classId,student).toString();
  UUID firstSession=UUID.randomUUID();
  String session=firstSession.toString();
  OffsetDateTime today=OffsetDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
  OffsetDateTime firstStart=today.minusDays(10);
  jdbc.update("UPDATE training_classes SET total_sessions=5 WHERE id=?",classId);
  jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room) VALUES (?,?,?,?,?,?)",
    firstSession,classId,"Buổi học 1",today,today.plusHours(2),"P-01");
  var additionalSessions=new ArrayList<UUID>();
  for(int index=1;index<=4;index++){
   UUID additional=UUID.randomUUID();
   OffsetDateTime start=firstStart.plusDays(index==4?30:index);
   jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room) VALUES (?,?,?,?,?,?)",additional,classId,"Buổi học "+(index+1),start,start.plusHours(2),"P-01");
   additionalSessions.add(additional);
  }
  var attendance=view(lecturer,"ClassAttendance",session).path("related").path("attendance");
  assertEquals(1,attendance.size());assertEquals(student.id,attendance.get(0).path("studentId").asLong());
  var roster=view(lecturer,"ClassGradebook",cl).path("related").path("students");
  assertEquals(1,roster.size());assertEquals(enrollment,roster.get(0).path("enrollmentId").asText());assertEquals("ACTIVE",roster.get(0).path("status").asText());
  User unrelatedLecturer=create("LECTURER");
  read(unrelatedLecturer,"ClassAttendance",session).andExpect(status().isNotFound());
  read(unrelatedLecturer,"ClassGradebook",cl).andExpect(status().isNotFound());
  act(manager,"ClassAttendance",session,"save",values("version",0,"records",List.of(),"finalize",true)).andExpect(status().isForbidden());
  action(lecturer,"ClassAttendance",session,"save",values("version",0,"records",List.of(values("studentId",student.id,"status","PRESENT","note","")),"finalize",true));
  saveAttendanceAfterFinalization(session);
  jdbc.update("UPDATE training_sessions SET starts_at=?,ends_at=? WHERE id=?",firstStart,firstStart.plusHours(2),UUID.fromString(session));
  List<String> attendanceStatuses=List.of("PRESENT","LATE","EXCUSED");
  for(int index=0;index<attendanceStatuses.size();index++){
   UUID historical=additionalSessions.get(index);
   jdbc.update("UPDATE training_sessions SET attendance_finalized=TRUE WHERE id=?",historical);
   jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,?)",UUID.randomUUID(),historical,student.id,attendanceStatuses.get(index));
  }
  var records=List.of(values("enrollmentId",enrollment,"title",tests.get(0),"score",5),
    values("enrollmentId",enrollment,"title",tests.get(1),"score",5),values("enrollmentId",enrollment,"title",tests.get(2),"score",5.01));
  var grades=values("version",version(lecturer,"ClassGradebook",cl),"records",records);
  act(manager,"ClassGradebook",cl,"save",grades).andExpect(status().isForbidden());
  action(lecturer,"ClassGradebook",cl,"save",grades);
  assertEquals(0,view(student,"StudentResults",null).path("total").asInt());
  for(String title:tests.subList(0,2))publishSavedAssessment(cl,title);
  assertEquals(2,view(student,"StudentResults",null).path("total").asInt());
  assertTrue(closureConditions(enrollment).path("academicDetails").path("finalScore").isNull());
  assertFalse(closureConditions(enrollment).path("academic").asBoolean());
  UUID asset=UUID.randomUUID(),loan=UUID.randomUUID();
  jdbc.update("INSERT INTO equipment_assets(id,code,name,status) VALUES (?,?,?,'ASSIGNED')",asset,"TS-"+asset,"Thiết bị thực hành");
  jdbc.update("INSERT INTO equipment_loans(id,asset_id,student_id,class_id) VALUES (?,?,?,?)",loan,asset,student.id,classId);

  publishSavedAssessment(cl,tests.get(2));
  assertEquals(3,view(student,"StudentResults",null).path("total").asInt());
  assertEquals(0,view(otherStudent,"StudentResults",null).path("total").asInt());

  var conditions=closureConditions(enrollment);
  var details=conditions.path("academicDetails");
  assertEquals(3,details.path("attendedSessions").asInt());
  assertEquals(5,details.path("totalSessions").asInt());
  assertFalse(details.path("attendanceComplete").asBoolean());
  assertTrue(details.path("finalPass").asBoolean());
  assertTrue(details.path("totalPass").asBoolean());
  assertEquals(0,courseCompletion.sweep());
  assertTrue(closureConditions(enrollment).path("academic").asBoolean());

  OffsetDateTime lastStart=firstStart.plusDays(4);
  jdbc.update("UPDATE training_sessions SET starts_at=?,ends_at=?,attendance_finalized=TRUE WHERE id=?",lastStart,lastStart.plusHours(2),additionalSessions.get(3));
  jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'PRESENT')",UUID.randomUUID(),additionalSessions.get(3),student.id);
  conditions=closureConditions(enrollment);
  details=conditions.path("academicDetails");
  assertTrue(details.path("attendanceComplete").asBoolean());
  assertEquals(0,details.path("absentSessions").asInt(),"an excused absence is not counted");
  assertEquals(80.0,details.path("attendancePercent").asDouble());
  assertEquals(5.004,details.path("totalScore").asDouble());
  assertFalse(conditions.path("ready").asBoolean());
  // Closing a learner's dossier is the learner manager's job: IT support no longer opens these screens.
  for(String screen:List.of("ListTrainingClosure","TrainingClosureDetail"))read(it,screen,screen.startsWith("List")?null:enrollment).andExpect(status().isForbidden());

  var confirmed=view(manager,"TrainingClosureDetail",enrollment);
  assertTrue(confirmed.path("related").path("conditions").path("academic").asBoolean());
  assertFalse(confirmed.path("related").path("conditions").path("ready").asBoolean());
  assertFalse(confirmed.path("record").path("academicCompletedAt").asText().isBlank());
  assertEquals("ACTIVE",confirmed.path("record").path("status").asText());
  assertEquals("RETURN_DUE",view(it,"ListAssetDetail",loan.toString()).path("record").path("returnStatus").asText());
  // The result is recorded and the loan moves to collection. Completion still waits for the return.
  assertTrue(view(student,"ListNotification",null).path("items").toString().contains("Bạn đã đạt kết quả học tập"));
  assertFalse(confirmed.path("related").path("completion").path("completed").asBoolean());
  assertFalse(confirmed.path("related").path("completion").path("equipmentReturned").asBoolean());
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE enrollment_id=?",Integer.class,UUID.fromString(enrollment)));
  grades.put("version",version(lecturer,"ClassGradebook",cl));
  act(lecturer,"ClassGradebook",cl,"save",grades).andExpect(status().isBadRequest());
  act(manager,"TrainingClosureDetail_Ready",enrollment,"close",values("version",1)).andExpect(status().isConflict());
  action(it,"ListAssetDetail",loan.toString(),"confirm",values("version",1,"identityChecked",true,"receivedChecked",true,
    "returnedAt",OffsetDateTime.now().toString(),"returnCondition","Hoạt động tốt","returnEvidence","Biên bản thu hồi","hasIncident",false));
  // Returning the last device completes the course: the certificate is issued and the learner is e-mailed.
  var completion=view(manager,"TrainingClosureDetail",enrollment).path("related").path("completion");
  assertTrue(completion.path("completed").asBoolean());
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM training_certificates WHERE enrollment_id=?",Integer.class,UUID.fromString(enrollment)));
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM student_mail_outbox WHERE kind='COURSE_COMPLETED' AND reference_id=?",Integer.class,UUID.fromString(enrollment)));
  assertTrue(view(student,"ListNotification",null).path("items").toString().contains("Chúc mừng bạn đã hoàn thành khóa học"));
  assertTrue(closureConditions(enrollment).path("ready").asBoolean());
  long closingVersion=version(manager,"TrainingClosureDetail_Ready",enrollment);
  act(it,"TrainingClosureDetail_Ready",enrollment,"close",values("version",closingVersion)).andExpect(status().isForbidden());action(manager,"TrainingClosureDetail_Ready",enrollment,"close",values("version",closingVersion));assertEquals("COMPLETED",view(manager,"TrainingClosureDetail",enrollment).path("record").path("closureOutcome").asText());
 }

 @Test void automaticResultsRequireFinalAboveFourAndAcceptAWeightedScoreOfExactlyFive()throws Exception{
  String course=createCourse();
  List<String> tests=List.of("Điểm kiểm tra lần 1","Điểm kiểm tra lần 2","Điểm kiểm tra cuối kỳ");
  configureGraduationAssessments(course,tests);
  UUID classId=gradingClass(course);
  UUID finalAtMinimum=enrollForGrading(classId,student),averageAtMinimum=enrollForGrading(classId,otherStudent);
  User belowMinimum=create("STUDENT");
  UUID averageBelowMinimum=enrollForGrading(classId,belowMinimum);
  UUID sessionId=UUID.randomUUID();
  OffsetDateTime startsAt=OffsetDateTime.now().minusDays(1);
  jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room,attendance_finalized) VALUES (?,?,?,?,?,'P-01',FALSE)",
    sessionId,classId,"Buổi học",startsAt,startsAt.plusHours(2));
  for(User learner:List.of(student,otherStudent,belowMinimum)){
   jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status) VALUES (?,?,?,'PRESENT')",UUID.randomUUID(),sessionId,learner.id);
  }
  for(int i=0;i<tests.size();i++){
   action(lecturer,"ClassGradebook",classId.toString(),"publish",gradePayload(classId.toString(),tests.get(i),List.of(
     gradeRecord(finalAtMinimum,tests.get(i),i==2?4:8),gradeRecord(averageAtMinimum,tests.get(i),5),
     gradeRecord(averageBelowMinimum,tests.get(i),List.of(4.98,5,4.99).get(i)))));
  }
  assertEquals(1,courseCompletion.sweep());
  var finalConditions=closureConditions(finalAtMinimum.toString());
  assertEquals(4.0,finalConditions.path("academicDetails").path("finalScore").asDouble());
  assertFalse(finalConditions.path("academicDetails").path("finalPass").asBoolean());
  assertTrue(finalConditions.path("academicDetails").path("totalPass").asBoolean());
  assertFalse(finalConditions.path("academic").asBoolean());
  assertTrue(finalConditions.path("academicFailed").asBoolean());
  var averageConditions=closureConditions(averageAtMinimum.toString());
  assertEquals(5.0,averageConditions.path("academicDetails").path("totalScore").asDouble());
  assertTrue(averageConditions.path("academicDetails").path("finalPass").asBoolean());
  assertTrue(averageConditions.path("academicDetails").path("totalPass").asBoolean());
  assertTrue(averageConditions.path("academic").asBoolean());
  assertFalse(averageConditions.path("academicFailed").asBoolean());
  var belowConditions=closureConditions(averageBelowMinimum.toString());
  assertEquals(4.99,belowConditions.path("academicDetails").path("totalScore").asDouble());
  assertFalse(belowConditions.path("academicDetails").path("totalPass").asBoolean());
  assertTrue(belowConditions.path("academicFailed").asBoolean());

  String passing=averageAtMinimum.toString();
  act(manager,"TrainingClosureDetail",passing,"academic",values("version",version(manager,"TrainingClosureDetail",passing)))
    .andExpect(status().isForbidden());
  assertTrue(view(manager,"TrainingClosureDetail",passing).path("related").path("completion").path("completed").asBoolean());
  assertEquals("Trung bình",jdbc.queryForObject("SELECT classification FROM training_certificates WHERE enrollment_id=?",
    String.class,averageAtMinimum));
 }

 @Test void gradePublicationIsPerAssessmentRequiresEveryScoreAndLocksPublishedValues()throws Exception{
  String course=createCourse();
  String practical="Thực hành",theory="Lý thuyết";
  jdbc.update("UPDATE course_assessments SET weight=50 WHERE course_id=?",UUID.fromString(course));
  jdbc.update("INSERT INTO course_assessments(id,course_id,title,weight) VALUES (?,?,?,50)",UUID.randomUUID(),UUID.fromString(course),theory);
  UUID classId=gradingClass(course);
  String cl=classId.toString();
  UUID first=enrollForGrading(classId,student),second=enrollForGrading(classId,otherStudent);
  User unrelated=create("STUDENT");
  act(lecturer,"ClassGradebook",cl,"publish",gradePayload(cl,practical,List.of(gradeRecord(first,theory,5))))
    .andExpect(status().isBadRequest());

  action(lecturer,"ClassGradebook",cl,"save",gradePayload(cl,null,List.of(
    gradeRecord(first,practical,0),gradeRecord(second,practical,null),gradeRecord(first,theory,6))));
  act(lecturer,"ClassGradebook",cl,"publish",gradePayload(cl,practical,List.of())).andExpect(status().isConflict());
  assertEquals(0,view(student,"StudentResults",null).path("total").asInt());
  action(lecturer,"ClassGradebook",cl,"publish",gradePayload(cl,practical,List.of(gradeRecord(second,practical,1))));

  // The database clock is fixed within this test transaction, so give the first release a distinct timestamp.
  OffsetDateTime firstPublishedAt=OffsetDateTime.parse("2025-01-01T00:00:00Z");
  jdbc.update("UPDATE training_grades SET published_at=? WHERE enrollment_id=? AND title=?",firstPublishedAt,first,practical);
  var firstResult=view(student,"StudentResults",null).path("items");
  var secondResult=view(otherStudent,"StudentResults",null).path("items");
  assertEquals(1,firstResult.size());assertEquals(practical,firstResult.get(0).path("title").asText());
  assertEquals(0.0,firstResult.get(0).path("score").asDouble(-1));
  assertEquals(1,secondResult.size());assertEquals(practical,secondResult.get(0).path("title").asText());
  assertEquals(1.0,secondResult.get(0).path("score").asDouble(-1));
  assertEquals(0,view(unrelated,"StudentResults",null).path("total").asInt());
  var publishedAt=firstResult.get(0).path("publishedAt");
  assertEquals(firstPublishedAt.toInstant().toString(),publishedAt.asText());
  long publishedVersion=version(lecturer,"ClassGradebook",cl);
  publishSavedAssessment(cl,practical);
  assertEquals(publishedVersion,version(lecturer,"ClassGradebook",cl));

  act(lecturer,"ClassGradebook",cl,"save",gradePayload(cl,null,List.of(gradeRecord(first,practical,2))))
    .andExpect(status().isConflict());
  act(lecturer,"ClassGradebook",cl,"save",gradePayload(cl,null,List.of(gradeRecord(first,practical,null))))
    .andExpect(status().isConflict());
  act(lecturer,"ClassGradebook",cl,"publish",gradePayload(cl,practical,List.of(gradeRecord(second,practical,2))))
    .andExpect(status().isConflict());
  action(lecturer,"ClassGradebook",cl,"save",gradePayload(cl,null,List.of(
    gradeRecord(first,practical,0),gradeRecord(first,theory,7),gradeRecord(second,theory,8))));
  assertEquals(firstResult,view(student,"StudentResults",null).path("items"));
  publishSavedAssessment(cl,theory);
  var results=view(student,"StudentResults",null).path("items");
  assertEquals(2,results.size());
  Map<String,JsonNode> byTitle=new HashMap<>();
  for(JsonNode result:results)byTitle.put(result.path("title").asText(),result);
  assertEquals(publishedAt,byTitle.get(practical).path("publishedAt"));
  assertEquals(0.0,byTitle.get(practical).path("score").asDouble(-1));
  assertEquals(7.0,byTitle.get(theory).path("score").asDouble(-1));
 }

 void configureGraduationAssessments(String course,List<String> tests){
  UUID courseId=UUID.fromString(course);
  jdbc.update("DELETE FROM course_assessments WHERE course_id=?",courseId);
  for(int index=0;index<tests.size();index++){
   jdbc.update("INSERT INTO course_assessments(id,course_id,title,weight) VALUES (?,?,?,?)",
     UUID.randomUUID(),courseId,tests.get(index),index==2?40:30);
  }
 }

 UUID gradingClass(String course){
  UUID id=UUID.randomUUID();
  jdbc.update("INSERT INTO training_classes(id,code,name,course_id,manager_id,lecturer_id,status) VALUES (?,?,?,?,?,?,'ACTIVE')",
    id,"L-"+id,"Lớp kiểm tra điểm",UUID.fromString(course),manager.id,lecturer.id);
  return id;
 }

 UUID enrollForGrading(UUID classId,User learner){
  UUID enrollment=UUID.randomUUID();
  jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",enrollment,classId,learner.id);
  return enrollment;
 }

 Map<String,Object> gradeRecord(UUID enrollment,String title,Object score){
  return values("enrollmentId",enrollment.toString(),"title",title,"score",score);
 }

 Map<String,Object> gradePayload(String cl,String title,List<Map<String,Object>> records)throws Exception{
  var payload=values("version",version(lecturer,"ClassGradebook",cl),"records",records);
  if(title!=null)payload.put("assessmentTitle",title);
  return payload;
 }

 void publishSavedAssessment(String cl,String title)throws Exception{
  action(lecturer,"ClassGradebook",cl,"publish",gradePayload(cl,title,List.of()));
 }
 JsonNode closureConditions(String enrollment)throws Exception{return view(manager,"TrainingClosureDetail",enrollment).path("related").path("conditions");}
 void saveAttendanceAfterFinalization(String session)throws Exception{act(lecturer,"ClassAttendance",session,"save",values("version",1,"records",List.of(values("studentId",student.id,"status","ABSENT","note","")),"finalize",true)).andExpect(status().isConflict());}
 @Test void partialHandoverWithoutContractUpdatesTheRemainingQuantity()throws Exception{
  UUID classId=gradingClass(createCourse());
  enrollForGrading(classId,student);
  String cl=classId.toString();
  LocalDate startsOn=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
  jdbc.update("UPDATE training_classes SET plan_fixed=FALSE,starts_on=?,ends_on=NULL WHERE id=?",startsOn,classId);
  String req=save(lecturer,"AddEquipmentRequest",null,values("classId",cl,"studentId",student.id,"title","Bổ sung bộ thực hành",
    "quantity",2,"requestType","SUPPLEMENT","equipmentGroupId",GROUP,"neededOn",startsOn.plusDays(1).toString(),"description","Thực hành")).path("id").asText();
  String first=handoverAsset(),second=handoverAsset(),spare=handoverAsset();
  action(it,"EquipmentRequestDetail_IT",req,"prepare",values("version",0));
  var page=view(it,"AssetHandover",req);
  var limits=page.path("related").path("handover");
  assertEquals(2,limits.path("remainingQuantity").asInt());
  assertEquals(startsOn.plusMonths(3).toString(),limits.path("courseEndsOn").asText());
  var handover=values("version",1,"assets",List.of(values("id",first)),"equipmentChecked",true,"studentChecked",true,
    "signedBy",student.fullName,"receiptEvidence","Biên bản ký","receivedAt",startsOn+"T08:00:00+07:00",
    "returnDueAt",limits.path("latestReturnDueAt").asText());
  save(it,"AssetHandover",req,handover);
  read(it,"AssetHandover",req).andExpect(status().isOk())
    .andExpect(jsonPath("$.related.handover.remainingQuantity").value(1));
  handover.put("version",2);
  handover.put("assets",List.of(values("id",second),values("id",spare)));
  write(it,"AssetHandover",req,handover).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.assets").exists());
  handover.put("assets",List.of(values("id",second)));
  save(it,"AssetHandover",req,handover);
  read(it,"AssetHandover",req).andExpect(status().isOk()).andExpect(jsonPath("$.record.status").value("DELIVERED"))
    .andExpect(jsonPath("$.related.handover.remainingQuantity").value(0));
  assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM equipment_loans WHERE request_id=? AND contract_id IS NULL",Integer.class,UUID.fromString(req)));
 }
 @Test void notificationsAreScopedAndProposedSendRightsRemainDenied()throws Exception{
  jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,?)",student.id,manager.id);
  save(manager,"SendNotification",null,values("title","Lịch học mới","content","Kiểm tra thời khóa biểu","recipients",List.of(values("id",student.id)),"scheduledAt",OffsetDateTime.now().minusMinutes(1).toString()));
  var rows=view(student,"ListNotification",null).path("items");assertTrue(rows.size()>0);String id=rows.get(0).path("id").asText();read(otherStudent,"ViewNotification",id).andExpect(status().isNotFound());
  action(student,"ViewNotification",id,"read",Map.of());assertEquals("READ",view(student,"ViewNotification",id).path("record").path("status").asText());
  write(lecturer,"SendNotification",null,Map.of()).andExpect(status().isForbidden());saveNotificationToOutsider();
 }
 void saveNotificationToOutsider()throws Exception{write(manager,"SendNotification",null,values("title","Không được gửi","content","Kiểm tra","recipients",List.of(values("id",otherStudent.id)),"scheduledAt","")).andExpect(status().isNotFound());}
 @Test void notificationPreviewListsNewestForTheRecipientAndCountsUnreadAcrossPages()throws Exception{
  OffsetDateTime now=OffsetDateTime.now();
  for(int number=1;number<=26;number++){
   jdbc.update("INSERT INTO user_notifications(id,recipient_id,title,content,scheduled_at) VALUES (?,?,?,?,?)",
     new UUID(0,number),student.id,"Thông báo "+number,"Nội dung",now.minusMinutes(40-number));
  }
  jdbc.update("INSERT INTO user_notifications(id,recipient_id,title,content,scheduled_at) VALUES (?,?,?,?,?)",
    UUID.randomUUID(),student.id,"Chưa đến giờ gửi","Nội dung",now.plusDays(1));
  jdbc.update("INSERT INTO user_notifications(id,recipient_id,title,content,scheduled_at) VALUES (?,?,?,?,?)",
    UUID.randomUUID(),otherStudent.id,"Thông báo riêng","Nội dung",now.minusMinutes(1));
  var latest=view(student,"ListNotification",null);
  assertEquals(26,latest.path("total").asInt());assertEquals(25,latest.path("items").size());
  assertEquals("Thông báo 26",latest.path("items").get(0).path("title").asText());
  action(student,"ViewNotification",new UUID(0,26).toString(),"read",Map.of());
  assertEquals("READ",view(student,"ListNotification",null).path("items").get(0).path("status").asText());
  mvc.perform(get(path("ListNotification",null)).param("status","UNREAD").with(user(student.email).roles("STUDENT")))
    .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(25)).andExpect(jsonPath("$.items[0].title").value("Thông báo 25"));
 }
 @Test void evidenceFilesAreAuthenticatedValidatedAndPrivateUntilLinkedToAScopedRecord()throws Exception{
  MockMultipartFile file=new MockMultipartFile("file","bien-ban.pdf","application/pdf","%PDF-1.4\nTest evidence".getBytes(StandardCharsets.US_ASCII));
  String id=body(mvc.perform(multipart("/api/workspace/files").file(file).param("screen","RecordWithdrawal").with(user(manager.email).roles("MANAGER")).with(csrf())).andExpect(status().isOk()).andReturn()).path("id").asText();
  mvc.perform(get("/api/workspace/files/"+id)).andExpect(status().isUnauthorized());mvc.perform(get("/api/workspace/files/"+id).with(user(student.email).roles("STUDENT"))).andExpect(status().isNotFound());mvc.perform(get("/api/workspace/files/"+id).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk()).andExpect(header().string("X-Content-Type-Options","nosniff"));
  mvc.perform(multipart("/api/workspace/files").file(new MockMultipartFile("file","bad.html","text/html","<script>test</script>".getBytes())).param("screen","RecordWithdrawal").with(user(manager.email).roles("MANAGER")).with(csrf())).andExpect(status().isBadRequest());
 }
 @Test void screenRevocationAppliesToReadsAndWritesAndInvalidIdentifiersFailClearly()throws Exception{
  jdbc.update("DELETE FROM role_function WHERE role_id=1 AND function_code='AddCourse'");write(admin,"AddCourse",null,Map.of()).andExpect(status().isForbidden());read(admin,"AddCourse",null).andExpect(status().isForbidden());read(it,"AssetDetail","not-a-uuid").andExpect(status().isBadRequest());read(it,"UnknownScreen",null).andExpect(status().isNotFound());
 }
 Map<String,String> loanFixture()throws Exception{
  UUID classId=gradingClass(createCourse());
  String cl=classId.toString(),en=enrollForGrading(classId,student).toString();
  LocalDate startsOn=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
  jdbc.update("UPDATE training_classes SET starts_on=? WHERE id=?",startsOn,classId);
  String neededOn=startsOn.plusDays(3).toString();
  String request=save(lecturer,"AddEquipmentRequest",null,values("classId",cl,"studentId",student.id,"title","Thiết bị học tập","quantity",1,"requestType","INITIAL","equipmentGroupId",GROUP,"neededOn",neededOn,"description","Học thực hành")).path("id").asText();
  String asset=handoverAsset();
  action(it,"EquipmentRequestDetail_IT",request,"prepare",values("version",0));
  String loan=save(it,"AssetHandover",request,values("version",1,"assets",List.of(values("id",asset)),"equipmentChecked",true,"studentChecked",true,"signedBy",student.fullName,"receiptEvidence","Biên bản ký","receivedAt",startsOn+"T08:00:00+07:00","returnDueAt",startsOn.plusDays(3)+"T08:00:00+07:00")).path("id").asText();return Map.of("class",cl,"enrollment",en,"asset",asset,"loan",loan);
 }
 String handoverAsset()throws Exception{
  return save(it,"AddAsset",null,values("code","TS-"+UUID.randomUUID().toString().substring(0,8),"name","Bộ thực hành",
    "equipmentGroupId",GROUP,"serialNumber","SN1","purchasedOn","2026-11-01","recordedValue",500,"accessories","Đầy đủ")).path("id").asText();
 }
 @Test void withdrawalIsNotCourseCompletionAndCannotCloseWithOutstandingEquipment()throws Exception{
  var f=loanFixture();String enrollment=f.get("enrollment");save(manager,"RecordWithdrawal",enrollment,values("version",0,"withdrawnOn","2026-11-07","withdrawalReason","Theo hồ sơ xác nhận","withdrawalEvidence","Biên bản nghỉ học"));
  var detail=view(manager,"TrainingClosureDetail_Withdrawal",enrollment);assertEquals("WITHDRAWN",detail.path("record").path("status").asText());assertFalse(detail.path("related").path("conditions").path("ready").asBoolean());assertEquals("RETURN_DUE",view(it,"Recovery_Withdrawal",f.get("loan")).path("record").path("returnStatus").asText());act(manager,"TrainingClosureDetail_Withdrawal",enrollment,"close",values("version",1)).andExpect(status().isConflict());
 }
 @Test void anAssessedIncidentConfirmsTheRecoveryOfADeviceTheLearnerStillHas()throws Exception{
  var f=loanFixture();String loan=f.get("loan"),asset=f.get("asset");
  // Reporting the damage is the technical assessment; the recovery is confirmed right after it.
  String incident=action(it,"ListAssetIncident","new","create",values("assetId",asset,"loanId",loan,"description","Màn hình bị nứt",
    "technicalNote","Nứt góc màn hình, vẫn hoạt động","evidence","Ảnh chụp hiện trạng")).path("id").asText();
  var record=view(it,"AssetIncidentDetail",incident).path("record");
  assertEquals("IN_PROGRESS",record.path("status").asText());assertTrue(record.path("loanReturnedAt").isNull());
  long version=record.path("version").asLong();
  act(lecturer,"AssetIncidentDetail",incident,"confirm-recovery",values("version",version,"assetStatus","AVAILABLE","receivedChecked",true)).andExpect(status().isForbidden());
  act(it,"AssetIncidentDetail",incident,"confirm-recovery",values("version",version,"assetStatus","AVAILABLE")).andExpect(status().isBadRequest());
  act(it,"AssetIncidentDetail",incident,"confirm-recovery",values("version",version,"assetStatus","ASSIGNED","receivedChecked",true)).andExpect(status().isBadRequest());
  act(it,"AssetIncidentDetail",incident,"confirm-recovery",values("version",version+1,"assetStatus","AVAILABLE","receivedChecked",true)).andExpect(status().isConflict());
  assertFalse(closureConditions(f.get("enrollment")).path("assets").asBoolean());
  var result=action(it,"AssetIncidentDetail",incident,"confirm-recovery",values("version",version,"assetStatus","AVAILABLE","receivedChecked",true));
  assertEquals("Đã xác nhận thu hồi thiết bị. Thiết bị đã nhập lại kho, sẵn sàng cấp phát.",result.path("notice").asText());
  var returned=view(it,"ListAssetDetail",loan).path("record");
  assertEquals("RETURNED",returned.path("returnStatus").asText());assertFalse(returned.path("returnedAt").isNull());
  assertEquals("Nứt góc màn hình, vẫn hoạt động",returned.path("returnCondition").asText());assertEquals("Ảnh chụp hiện trạng",returned.path("returnEvidence").asText());
  assertEquals("AVAILABLE",view(it,"AssetDetail",asset).path("record").path("status").asText());
  assertTrue(closureConditions(f.get("enrollment")).path("assets").asBoolean());
  var resolved=view(it,"AssetIncidentDetail",incident).path("record");assertEquals("RESOLVED",resolved.path("status").asText());
  // A resolved incident is final: no second recovery and no further edits of the assessment.
  long resolvedVersion=resolved.path("version").asLong();
  act(it,"AssetIncidentDetail",incident,"confirm-recovery",values("version",resolvedVersion,"assetStatus","MAINTENANCE","receivedChecked",true)).andExpect(status().isConflict());
  act(it,"AssetIncidentDetail",incident,"save",values("version",resolvedVersion,"description","Sửa","technicalNote","Sửa","evidence","Sửa")).andExpect(status().isConflict());
  assertEquals("AVAILABLE",view(it,"AssetDetail",asset).path("record").path("status").asText());
 }
 @Test void aDeviceReturnedDamagedIsAssessedAndThenConfirmedIntoMaintenance()throws Exception{
  var f=loanFixture();String loan=f.get("loan"),asset=f.get("asset");
  var out=view(it,"ListAssetDetail",loan).path("record");
  String returnedAt=OffsetDateTime.parse(out.path("receivedAt").asText()).plusHours(1).toString();
  String incident=action(it,"ListAssetDetail",loan,"confirm",values("version",out.path("version").asLong(),"identityChecked",true,"receivedChecked",true,
    "returnedAt",returnedAt,"returnCondition","Thiếu bộ sạc","returnEvidence","Biên bản thu hồi","hasIncident",true)).path("id").asText();
  var record=view(it,"AssetIncidentDetail",incident).path("record");
  assertEquals("OPEN",record.path("status").asText());assertFalse(record.path("loanReturnedAt").isNull());
  // The recovery waits for the technical assessment.
  act(it,"AssetIncidentDetail",incident,"confirm-recovery",values("version",record.path("version").asLong(),"assetStatus","MAINTENANCE")).andExpect(status().isConflict());
  action(it,"AssetIncidentDetail",incident,"save",values("version",record.path("version").asLong(),"description","Thiếu bộ sạc","technicalNote","Cần thay bộ sạc mới","evidence","Ảnh kiểm tra"));
  long version=view(it,"AssetIncidentDetail",incident).path("record").path("version").asLong();
  // The device is already back with IT, so no receipt confirmation is needed again.
  var result=action(it,"AssetIncidentDetail",incident,"confirm-recovery",values("version",version,"assetStatus","MAINTENANCE"));
  assertEquals("Đã xác nhận thu hồi thiết bị. Thiết bị được chuyển sang bảo trì.",result.path("notice").asText());
  assertEquals("RESOLVED",view(it,"AssetIncidentDetail",incident).path("record").path("status").asText());
  var device=view(it,"AssetDetail",asset).path("record");assertEquals("MAINTENANCE",device.path("status").asText());assertEquals("Cần thay bộ sạc mới",device.path("assetCondition").asText());
  var returned=view(it,"ListAssetDetail",loan).path("record");
  assertEquals("Thiếu bộ sạc",returned.path("returnCondition").asText(),"the return recorded at the counter is kept");
  assertEquals(returnedAt.substring(0,16),OffsetDateTime.parse(returned.path("returnedAt").asText()).withOffsetSameInstant(OffsetDateTime.parse(returnedAt).getOffset()).toString().substring(0,16));
 }
 @Test void theLearnerManagerSeesTheDevicesALearnerBorrowsForTheClass()throws Exception{
  var f=loanFixture();String loan=f.get("loan"),asset=f.get("asset");
  String url="/api/workspace/classes/"+f.get("class")+"/students/"+student.id;
  var code=view(it,"AssetDetail",asset).path("record").path("code").asText();
  mvc.perform(get(url).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk())
    .andExpect(jsonPath("$.equipment.length()").value(1))
    .andExpect(jsonPath("$.equipment[0].id").value(loan))
    .andExpect(jsonPath("$.equipment[0].assetCode").value(code))
    .andExpect(jsonPath("$.equipment[0].assetName").value("Bộ thực hành"))
    .andExpect(jsonPath("$.equipment[0].equipmentGroupName").value("Điện"))
    .andExpect(jsonPath("$.equipment[0].returnedAt").isEmpty())
    .andExpect(jsonPath("$.equipment[0].openIncident").value(false));
  var out=view(it,"ListAssetDetail",loan).path("record");
  action(it,"ListAssetDetail",loan,"confirm",values("version",out.path("version").asLong(),"identityChecked",true,"receivedChecked",true,
    "returnedAt",OffsetDateTime.parse(out.path("receivedAt").asText()).plusHours(1).toString(),"returnCondition","Thiếu bộ sạc","returnEvidence","Biên bản thu hồi","hasIncident",true));
  // A returned device stays in the list as history, flagged while its incident is open.
  mvc.perform(get(url).with(user(manager.email).roles("MANAGER"))).andExpect(status().isOk())
    .andExpect(jsonPath("$.equipment.length()").value(1))
    .andExpect(jsonPath("$.equipment[0].returnedAt").isNotEmpty())
    .andExpect(jsonPath("$.equipment[0].openIncident").value(true));
  mvc.perform(get(url).with(user(otherManager.email).roles("MANAGER"))).andExpect(status().isNotFound());
 }
 @Test void dashboardsApplyTheSameOwnershipAsBusinessScreens()throws Exception{
  enrollForGrading(gradingClass(createCourse()),student);
  for(User u:List.of(otherManager,otherHr)){
   var result=body(mvc.perform(get("/api/dashboard").with(user(u.email).roles(u.getRoleCode()))).andExpect(status().isOk()).andReturn());assertFalse(result.path("panels").toString().contains(student.fullName));
   for(JsonNode metric:result.path("stats"))assertEquals(0,metric.path("value").asDouble(),u.getRoleCode()+":"+metric.path("key").asText());
  }
 }
 String maintenanceAsset()throws Exception{return save(it,"AddAsset",null,values("code","BT-"+UUID.randomUUID().toString().substring(0,8),"name","Thiết bị cần bảo trì","purchasedOn","2026-11-01","recordedValue",500,"assetCondition","Cần kiểm tra","status","AVAILABLE")).path("id").asText();}
 Map<String,Object> maintenanceInput(String asset){return values("assetId",asset,"ownerId",it.id,"source","Kiểm tra định kỳ","maintenanceType","Bảo dưỡng","discoveredOn","2026-11-07","description","Kiểm tra và thay dây kết nối","dueOn","2026-11-14","note","Theo phiếu kỹ thuật");}
 @Test void maintenanceHistoryAndAssetStateCompleteTogetherWithRoleAndVersionChecks()throws Exception{
  String asset=maintenanceAsset();UUID assetId=UUID.fromString(asset);var input=maintenanceInput(asset);
  write(manager,"AssetMaintenance",asset,input).andExpect(status().isForbidden());
  var invalidOwner=new LinkedHashMap<>(input);invalidOwner.put("ownerId",manager.id);write(it,"AssetMaintenance",asset,invalidOwner).andExpect(status().isBadRequest());
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM asset_maintenance WHERE asset_id=?",Integer.class,assetId));
  assertEquals("AVAILABLE",view(it,"AssetDetail",asset).path("record").path("status").asText());
  save(it,"AssetMaintenance",asset,input);
  var detail=view(it,"AssetDetail",asset);assertEquals("MAINTENANCE",detail.path("record").path("status").asText());assertEquals(1,detail.path("record").path("version").asLong());
  var history=detail.path("related").path("maintenance");assertEquals(1,history.size());assertEquals("OPEN",history.get(0).path("status").asText());assertEquals(it.fullName,history.get(0).path("ownerName").asText());assertEquals(input.get("description"),history.get(0).path("description").asText());
  read(student,"AssetMaintenance",asset).andExpect(status().isForbidden());
  act(lecturer,"AssetDetail",asset,"complete-maintenance",values("version",1,"assetCondition","Đã sửa")).andExpect(status().isForbidden());
  act(it,"AssetDetail",asset,"complete-maintenance",values("version",0,"assetCondition","Đã sửa")).andExpect(status().isConflict());
  action(it,"AssetDetail",asset,"complete-maintenance",values("version",1,"assetCondition","Đã kiểm tra, hoạt động tốt"));
  var completed=view(it,"AssetDetail",asset);assertEquals("AVAILABLE",completed.path("record").path("status").asText());assertEquals("Đã kiểm tra, hoạt động tốt",completed.path("record").path("assetCondition").asText());assertEquals(2,completed.path("record").path("version").asLong());
  assertEquals("COMPLETED",completed.path("related").path("maintenance").get(0).path("status").asText());assertEquals(1,completed.path("related").path("maintenance").get(0).path("version").asLong());
  act(it,"AssetDetail",asset,"complete-maintenance",values("version",2,"assetCondition","Lặp lại")).andExpect(status().isConflict());
  assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM asset_maintenance WHERE asset_id=?",Integer.class,assetId));
 }
 @Test void assignedAssetsAndRevokedMaintenanceRightsCannotCreateMaintenanceHistory()throws Exception{
  var fixture=loanFixture();String assigned=fixture.get("asset");
  write(it,"AssetMaintenance",assigned,maintenanceInput(assigned)).andExpect(status().isConflict());
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM asset_maintenance WHERE asset_id=?",Integer.class,UUID.fromString(assigned)));
  assertEquals("ASSIGNED",view(it,"AssetDetail",assigned).path("record").path("status").asText());
  String available=maintenanceAsset();jdbc.update("DELETE FROM role_function WHERE role_id=5 AND function_code='AssetMaintenance'");
  write(it,"AssetMaintenance",available,maintenanceInput(available)).andExpect(status().isForbidden());
  assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM asset_maintenance WHERE asset_id=?",Integer.class,UUID.fromString(available)));
  assertEquals("AVAILABLE",view(it,"AssetDetail",available).path("record").path("status").asText());
 }
}
