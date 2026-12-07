package com.erhms.workspace;

import com.erhms.user.validation.GmailAddress;
import com.erhms.role.DashboardRole;
import com.erhms.user.entity.User;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import static com.erhms.workspace.WorkflowData.*;

@Service
public class TrainingWorkflows {
    static final String FIRST_TEST = "Điểm kiểm tra lần 1";
    static final String SECOND_TEST = "Điểm kiểm tra lần 2";
    static final String FINAL_TEST = "Điểm kiểm tra cuối kỳ";
    final WorkflowData d;final AttendanceReminders reminders;
    public TrainingWorkflows(WorkflowData d,AttendanceReminders reminders){this.d=d;this.reminders=reminders;}
    static Map<String,Object> saved(String screen,Object id){return Map.of("screen",screen,"id",String.valueOf(id),"notice","Đã lưu thông tin thành công.");}

    public Map<String,Object> consultation(String id,Map<String,Object> p,User u){
        role(u,"HR");UUID key=uuid(id);d.record("admissions",id,u);
        // Lock the parent even when no follow-up exists yet; two HR staff cannot claim the same registration.
        d.one("SELECT id FROM consultation_registrations WHERE id=? FOR UPDATE",key);
        var admission=d.record("admissions",id,u);
        var rows=d.rows("SELECT * FROM consultation_followups WHERE consultation_id=?",key);
        if("NOT_PROCEEDING".equals(admission.get("status")))throw conflict("Hồ sơ đã Không tiếp tục đăng ký. Hãy tạo hồ sơ mới khi học viên có nhu cầu trở lại.");
        if(AdmissionProfiles.submitted(admission)||admission.get("forwardedAt")!=null)
            throw conflict("Hồ sơ đã gửi, không ghi nhận tư vấn thêm. Hãy dùng chức năng bổ sung hoặc chỉnh sửa hồ sơ.");
        if(d.count("SELECT COUNT(*) FROM training_contracts WHERE consultation_id=? AND status<>'CANCELLED'",key)>0)
            throw conflict("Hồ sơ đã có hợp đồng.");
        if((!rows.isEmpty()||p.containsKey("version"))&&number(p,"version",0,Long.MAX_VALUE)!=((Number)admission.get("version")).longValue())
            throw conflict("Kết quả tư vấn đã được cập nhật. Hãy tải lại.");
        String channel=choice(p,"channel","PHONE","EMAIL","IN_PERSON");
        String status=choice(p,"status","NEEDS_COUNSELING","DOCUMENT_APPOINTMENT","NOT_PROCEEDING");
        boolean cancelled=status.equals("NOT_PROCEEDING");
        if("DOCUMENT_APPOINTMENT".equals(admission.get("status"))&&!cancelled)
            throw conflict("Hồ sơ đã hẹn nộp. Mở chi tiết để tải lên hoặc hủy hồ sơ.");
        String notes=cancelled?"":text(p,"notes",2000,status.equals("NEEDS_COUNSELING"));
        OffsetDateTime appointment=status.equals("NEEDS_COUNSELING")?instant(p,"appointmentAt",false):null;
        LocalDate documentDue=status.equals("DOCUMENT_APPOINTMENT")?date(p,"documentDueOn",true):null;
        String reason=cancelled?text(p,"discontinuationReason",2000,true):null;
        String course=documentDue==null?"":AdmissionProfiles.enrollmentCourse(p,false);
        boolean changedCourse=!course.isEmpty()&&!course.equals(admission.get("enrollmentCourse"));
        boolean updateClass=documentDue!=null&&(p.containsKey("preferredClassId")||changedCourse);
        String requestedClass=updateClass?text(p,"preferredClassId",36,false):"";
        String courseForClass=course.isEmpty()?Objects.toString(admission.get("enrollmentCourse"),""):course;
        if(!requestedClass.isEmpty()&&courseForClass.isEmpty())throw invalid("enrollmentCourse","Chọn khóa học trước khi chọn lớp.");
        var selectedClass=requestedClass.isEmpty()?null:AdmissionProfiles.appointmentClass(d,requestedClass,courseForClass);
        String email=cancelled?"":admissionEmail(p,false,admission.get("email"));
        if(!email.isEmpty()&&!email.equalsIgnoreCase(Objects.toString(admission.get("email"),"").strip()))
            d.jdbc.update("UPDATE consultation_registrations SET email=? WHERE id=?",email,key);
        if(changedCourse)d.jdbc.update("UPDATE consultation_registrations SET enrollment_course=? WHERE id=?",course,key);
        if(updateClass)d.jdbc.update("UPDATE consultation_registrations SET preferred_class_id=? WHERE id=?",selectedClass==null?null:UUID.fromString(selectedClass.get("id").toString()),key);
        if(rows.isEmpty())d.jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,appointment_at,channel,notes,document_due_on,discontinuation_reason) VALUES (?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),key,u.id,status,appointment,channel,notes.isEmpty()?null:notes,documentDue,reason);
        else d.jdbc.update("UPDATE consultation_followups SET assigned_to=?,status=?,appointment_at=?,channel=?,notes=?,document_due_on=?,discontinuation_reason=?,updated_at=CURRENT_TIMESTAMP,version=version+1 WHERE consultation_id=?",u.id,status,appointment,channel,notes.isEmpty()?null:notes,documentDue,reason,key);
        String history=cancelled?reason:notes.isEmpty()?"Hẹn nộp hồ sơ ngày "+documentDue.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))+".":notes;
        if(selectedClass!=null)history+=" Lớp dự kiến "+selectedClass.get("code")+" · "+selectedClass.get("name")+".";
        d.jdbc.update("INSERT INTO consultation_notes(id,consultation_id,actor_id,channel,outcome,content,appointment_at,document_due_on,discontinuation_reason) VALUES (?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),key,u.id,channel,status,history,appointment,documentDue,reason);
        if(changedCourse)AdmissionProfiles.recordCourseChange(d,key,u,channel,admission,course);
        if(cancelled)return Map.of("screen","ListAdmissionApplicationDetail","id",key,"notice","Đã hủy hồ sơ và lưu lý do vào lịch sử tư vấn.");
        return saved("ListAdmissionApplicationDetail",key);
    }

    static boolean canEditAdmissionEmail(Map<String,Object> record){
        return record.get("forwardedAt")==null&&!Set.of("NOT_PROCEEDING","CONTRACTED","PROFILE_CREATED").contains(record.get("status"));
    }

    public Map<String,Object> updateAdmissionEmail(String id,Map<String,Object> input,User actor){
        role(actor,"HR");
        UUID admission=uuid(id);
        d.record("admissions",id,actor);
        d.one("SELECT id FROM consultation_registrations WHERE id=? FOR UPDATE",admission);
        var record=d.record("admissions",id,actor);
        if(!canEditAdmissionEmail(record)||d.count("SELECT COUNT(*) FROM training_contracts WHERE consultation_id=? AND status<>'CANCELLED'",admission)>0)
            throw conflict("Hồ sơ đã chuyển học vụ, lập hợp đồng hoặc ngừng tiếp nhận.");
        if(number(input,"version",0,Long.MAX_VALUE)!=((Number)record.get("version")).longValue())
            throw conflict("Hồ sơ vừa được cập nhật. Hãy tải lại trước khi sửa email.");

        String email=admissionEmail(input,true,record.get("email"));
        if(!email.equalsIgnoreCase(Objects.toString(record.get("email"),"").strip())){
            d.jdbc.update("UPDATE consultation_registrations SET email=? WHERE id=?",email,admission);
            int updated=d.jdbc.update("UPDATE consultation_followups SET assigned_to=COALESCE(assigned_to,?),version=version+1,updated_at=CURRENT_TIMESTAMP WHERE consultation_id=?",actor.id,admission);
            if(updated==0)d.jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,version) VALUES (?,?,?,'NEW',1)",UUID.randomUUID(),admission,actor.id);
        }
        return Map.of("screen","ListAdmissionApplicationDetail","id",id,"notice","Đã lưu email học viên.");
    }

    private static String admissionEmail(Map<String,Object> input,boolean required,Object previous){
        String email=text(input,"email",190,required).toLowerCase(Locale.ROOT);
        if(!email.isEmpty()&&!email.equalsIgnoreCase(Objects.toString(previous,"").strip())&&!GmailAddress.isValid(email))throw invalid("email",GmailAddress.MESSAGE);
        return email;
    }

    public Map<String,Object> student(String id,Map<String,Object> p,User u){
        role(u,"MANAGER");d.record("students",id,u);long key=numericId(id);
        d.one("SELECT user_id FROM m_user WHERE user_id=? FOR UPDATE",key);boolean exists=d.count("SELECT COUNT(*) FROM student_profiles WHERE user_id=?",key)>0;
        if(exists)d.lock("student_profiles",key,p);
        LocalDate birth=date(p,"dateOfBirth",true);if(birth.isAfter(LocalDate.now()))throw invalid("dateOfBirth","Ngày sinh không được ở tương lai");
        String name=StudentProfileDetails.fullName(p),phone=text(p,"phone",20,true),emergency=text(p,"emergencyPhone",20,false);
        if(!phone.matches("(?:0[0-9]{9}|\\+?84[0-9]{9})"))throw invalid("phone","Số điện thoại không hợp lệ");
        if(!emergency.isEmpty()&&!emergency.matches("(?:0[0-9]{9}|\\+?84[0-9]{9})"))throw invalid("emergencyPhone","Số điện thoại khẩn cấp không hợp lệ");
        // Login email is administered through accounts; an administrative student form cannot change credentials.
        String identity=text(p,"identityNumber",40,false),address=text(p,"address",500,true),contact=text(p,"emergencyName",120,false);
        var details=StudentProfileDetails.changes(p);
        d.jdbc.update("UPDATE m_user SET full_name=?,phone=?,admin_version=admin_version+1 WHERE user_id=?",name,phone,key);
        if(!exists)d.jdbc.update("INSERT INTO student_profiles(user_id,date_of_birth,identity_number,address,emergency_name,emergency_phone,manager_id) VALUES (?,?,?,?,?,?,?)",key,birth,identity,address,contact,emergency,u.id);
        else d.jdbc.update("UPDATE student_profiles SET date_of_birth=?,identity_number=?,address=?,emergency_name=?,emergency_phone=?,version=version+1 WHERE user_id=?",birth,identity,address,contact,emergency,key);
        StudentProfileDetails.save(d,key,details);
        return saved("StudentProfileDetail",key);
    }
    public Map<String,Object> attendance(String id,Map<String,Object> p,User u,boolean correction){
        role(u,"LECTURER");
        UUID sessionId=uuid(id);
        if(correction&&!sessionId.equals(uuid(p,"sessionId")))throw invalid("sessionId","Buổi học cần điều chỉnh không khớp với đường dẫn.");
        d.record("sessions",id,u);
        d.lock("training_sessions",sessionId,p);
        var session=d.record("sessions",id,u);
        String restriction=AttendanceDay.restriction(session);
        if(restriction!=null)throw conflict(restriction);
        UUID classId=uuid(session.get("classId").toString());var records=correction?List.of(p):items(p,"records");Set<Long> seen=new HashSet<>();
        for(var r:records){long student=number(r,"studentId",1,Long.MAX_VALUE);if(!seen.add(student))throw invalid("records","Học viên bị trùng");d.requireClassStudent(classId,student);
            String status=choice(r,"status","PRESENT","LATE","EXCUSED","ABSENT"),note=text(r,"note",1000,correction);
            // A face check-in keeps its method until the lecturer changes that learner's status by hand.
            int updated=d.jdbc.update("UPDATE training_attendance SET check_in_method=CASE WHEN status=? THEN check_in_method ELSE 'MANUAL' END,status=?,note=?,version=version+1 WHERE session_id=? AND student_id=?",status,status,note,sessionId,student);
            if(updated==0)d.jdbc.update("INSERT INTO training_attendance(id,session_id,student_id,status,note,check_in_method) VALUES (?,?,?,?,?,'MANUAL')",UUID.randomUUID(),sessionId,student,status,note);
        }
        boolean finalize=!correction&&flag(p,"finalize");
        if(finalize&&d.count("SELECT COUNT(*) FROM training_enrollments e WHERE e.class_id=? AND e.status='ACTIVE' AND NOT EXISTS(SELECT 1 FROM training_attendance a WHERE a.session_id=? AND a.student_id=e.student_id)",classId,sessionId)>0)throw invalid("records","Điểm danh đủ học viên trước khi chốt");
        d.jdbc.update("UPDATE training_sessions SET attendance_finalized=?,version=version+1 WHERE id=?",finalize,sessionId);
        // Learners who keep missing classes get a reminder e-mail (attendance no longer blocks completion).
        if(finalize)reminders.queue(classId,sessionId);
        return saved("ClassAttendance",sessionId);
    }
    private record GradeKey(UUID enrollmentId,String title){}
    private record GradeEntry(UUID id,BigDecimal score,boolean published){}

    public Map<String,Object> grades(String id,Map<String,Object> p,User u,boolean publish){
        role(u,"LECTURER");
        UUID clId=uuid(id);
        d.record("classes",id,u);
        d.lock("training_classes",clId,p);
        var cl=d.record("classes",id,u);
        if(List.of("COMPLETED","CANCELLED").contains(cl.get("status")))throw conflict("Lớp đã kết thúc, không sửa kết quả học tập");
        UUID courseId=cl.get("courseId")==null?null:uuid(cl.get("courseId").toString());
        var assessments=d.rows("SELECT title FROM course_assessments WHERE course_id=?",courseId);
        if(assessments.isEmpty())throw conflict("Khóa học chưa cấu hình đầu điểm và trọng số");
        Set<String> titles=new HashSet<>();
        for(var assessment:assessments)titles.add(assessment.get("title").toString());
        String assessmentTitle=publish?text(p,"assessmentTitle",160,true):null;
        if(publish&&!titles.contains(assessmentTitle))throw invalid("assessmentTitle","Chọn đầu điểm thuộc cấu hình khóa học.");

        Set<UUID> roster=new HashSet<>();
        for(var enrollment:d.rows("""
                SELECT id FROM training_enrollments WHERE class_id=? AND status='ACTIVE' AND closed_at IS NULL
                    AND academic_completed_at IS NULL AND academic_failed_at IS NULL
                """,clId))roster.add(uuid(enrollment.get("id").toString()));
        Map<GradeKey,GradeEntry> stored=new HashMap<>();
        for(var grade:d.rows("""
                SELECT g.* FROM training_grades g JOIN training_enrollments e ON e.id=g.enrollment_id
                WHERE e.class_id=? AND (g.published_at IS NULL OR g.score IS NOT NULL)
                """+GRADEBOOK_GRADE_ORDER,clId)){
            var key=new GradeKey(uuid(grade.get("enrollmentId").toString()),grade.get("title").toString());
            stored.putIfAbsent(key,new GradeEntry(uuid(grade.get("id").toString()),(BigDecimal)grade.get("score"),grade.get("publishedAt")!=null));
        }

        boolean changed=false;
        int recordLimit=FixedCourseCatalog.IDS.contains(courseId)?1500:500;
        Set<GradeKey> submitted=new HashSet<>();
        for(var r:items(p,"records",recordLimit)){
            UUID enrollment=uuid(r,"enrollmentId");
            String title=text(r,"title",160,true);
            var key=new GradeKey(enrollment,title);
            if(!titles.contains(title)||!submitted.add(key))throw invalid("records","Đầu điểm không thuộc cấu hình hoặc bị trùng");
            if(publish&&!title.equals(assessmentTitle))throw invalid("records","Chỉ gửi điểm của thành phần đang công bố.");
            if(!roster.contains(enrollment))throw invalid("records","Học viên không thuộc lớp đang học hoặc đã có kết quả khóa học");
            BigDecimal score=r.get("score")==null||"".equals(r.get("score"))?null:money(r,"score");
            if(score!=null&&score.compareTo(BigDecimal.TEN)>0)throw invalid("records","Điểm phải từ 0 đến 10");
            GradeEntry existing=stored.get(key);
            BigDecimal current=existing==null?null:existing.score();
            if(score==null?current==null:current!=null&&score.compareTo(current)==0)continue;
            if(existing!=null&&existing.published())throw conflict("Điểm đã công bố và đã được khóa.");

            UUID gradeId;
            if(existing==null){
                gradeId=UUID.randomUUID();
                d.jdbc.update("INSERT INTO training_grades(id,enrollment_id,title,score) VALUES (?,?,?,?)",gradeId,enrollment,title,score);
            }else{
                gradeId=existing.id();
                d.jdbc.update("UPDATE training_grades SET score=? WHERE enrollment_id=? AND title=? AND published_at IS NULL",score,enrollment,title);
            }
            stored.put(key,new GradeEntry(gradeId,score,false));
            changed=true;
        }
        if(publish){
            if(roster.isEmpty())throw conflict("Lớp chưa có học viên đang học để công bố điểm.");
            var grades=roster.stream().map(enrollment->stored.get(new GradeKey(enrollment,assessmentTitle))).toList();
            long missing=grades.stream().filter(grade->grade==null||grade.score()==null).count();
            if(missing>0)throw conflict("Còn "+missing+" học viên chưa có điểm ở thành phần này.");
            for(var grade:grades){
                if(grade.published())continue;
                d.jdbc.update("UPDATE training_grades SET published_at=CURRENT_TIMESTAMP WHERE id=? AND published_at IS NULL",grade.id());
                changed=true;
            }
        }
        if(changed)d.jdbc.update("UPDATE training_classes SET version=version+1 WHERE id=?",clId);
        String notice=publish?"Đã công bố điểm cho thành phần “"+assessmentTitle+"”.":"Đã lưu điểm nháp.";
        return Map.of("screen","ClassGradebook","id",id,"notice",notice);
    }
    Map<String,Object> academicDetails(Map<String,Object> enrollment){
        UUID classId=uuid(enrollment.get("classId").toString());
        var attendance=d.one("""
                SELECT COUNT(*) AS total_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND se.ends_at<=CURRENT_TIMESTAMP THEN 1 END) AS finalized_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND se.ends_at<=CURRENT_TIMESTAMP
                                      AND a.status IN ('PRESENT','LATE') THEN 1 END) AS attended_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND a.status='ABSENT' THEN 1 END) AS absent_sessions
                FROM training_sessions se
                LEFT JOIN training_attendance a ON a.session_id=se.id AND a.student_id=?
                WHERE se.class_id=?
                """,enrollment.get("studentId"),classId);
        long totalSessions=((Number)attendance.get("totalSessions")).longValue();
        long finalizedSessions=((Number)attendance.get("finalizedSessions")).longValue();
        long attendedSessions=((Number)attendance.get("attendedSessions")).longValue();
        long absentSessions=((Number)attendance.get("absentSessions")).longValue();

        var gradeRows=d.rows("""
                SELECT title,score FROM training_grades
                WHERE enrollment_id=? AND title IN (?,?,?) AND score IS NOT NULL AND published_at<=CURRENT_TIMESTAMP
                ORDER BY published_at DESC,id DESC
                """,uuid(enrollment.get("id").toString()),FIRST_TEST,SECOND_TEST,FINAL_TEST);
        Map<String,BigDecimal> scores=new HashMap<>();
        for(var grade:gradeRows)scores.putIfAbsent((String)grade.get("title"),(BigDecimal)grade.get("score"));

        BigDecimal finalScore=scores.get(FINAL_TEST);
        BigDecimal totalScore=totalScore(scores);

        Map<String,Object> details=new LinkedHashMap<>();
        details.put("attendedSessions",attendedSessions);
        details.put("totalSessions",totalSessions);
        details.put("attendancePercent",attendancePercent(attendedSessions,totalSessions));
        details.put("absentSessions",absentSessions);
        details.put("attendanceComplete",totalSessions>0&&totalSessions==finalizedSessions);
        details.put("finalScore",finalScore);
        details.put("totalScore",totalScore);
        details.put("finalPass",finalScore!=null&&finalScore.compareTo(BigDecimal.valueOf(4))>0);
        details.put("totalPass",totalScore!=null&&totalScore.compareTo(BigDecimal.valueOf(5))>=0);
        return details;
    }

    /** Weighted 30/30/40 total of the three published tests, or null until all three are published. */
    static BigDecimal totalScore(Map<String,BigDecimal> scores){
        if(scores.get(FIRST_TEST)==null||scores.get(SECOND_TEST)==null||scores.get(FINAL_TEST)==null)return null;
        return scores.get(FIRST_TEST).multiply(BigDecimal.valueOf(30))
                .add(scores.get(SECOND_TEST).multiply(BigDecimal.valueOf(30)))
                .add(scores.get(FINAL_TEST).multiply(BigDecimal.valueOf(40))).movePointLeft(2).stripTrailingZeros();
    }

    static BigDecimal attendancePercent(long attendedSessions,long totalSessions){
        return totalSessions==0?null:BigDecimal.valueOf(attendedSessions*100)
                .divide(BigDecimal.valueOf(totalSessions),2,RoundingMode.HALF_UP);
    }

    /**
     * Adds each learner's attendance summary and published test scores to a class roster, counted the same way as
     * {@link #academicDetails}: attendance only from finalized sessions, scores only once published.
     */
    void attachRosterProgress(UUID classId,List<Map<String,Object>> students){
        if(students.isEmpty())return;
        Map<String,Map<String,Object>> attendance=new HashMap<>();
        for(var row:d.rows("""
                SELECT e.id AS enrollment_id,COUNT(se.id) AS total_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND se.ends_at<=CURRENT_TIMESTAMP THEN 1 END) AS finalized_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND se.ends_at<=CURRENT_TIMESTAMP
                                      AND a.status IN ('PRESENT','LATE') THEN 1 END) AS attended_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND se.ends_at<=CURRENT_TIMESTAMP
                                      AND a.status='LATE' THEN 1 END) AS late_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND a.status='ABSENT' THEN 1 END) AS absent_sessions,
                       COUNT(CASE WHEN se.attendance_finalized=TRUE AND a.status='EXCUSED' THEN 1 END) AS excused_sessions
                FROM training_enrollments e
                LEFT JOIN training_sessions se ON se.class_id=e.class_id
                LEFT JOIN training_attendance a ON a.session_id=se.id AND a.student_id=e.student_id
                WHERE e.class_id=?
                GROUP BY e.id
                """,classId))attendance.put(row.get("enrollmentId").toString(),row);
        Map<String,Map<String,BigDecimal>> scores=new HashMap<>();
        for(var grade:d.rows("""
                SELECT g.enrollment_id,g.title,g.score
                FROM training_grades g JOIN training_enrollments e ON e.id=g.enrollment_id
                WHERE e.class_id=? AND g.title IN (?,?,?) AND g.score IS NOT NULL AND g.published_at<=CURRENT_TIMESTAMP
                ORDER BY g.published_at DESC,g.id DESC
                """,classId,FIRST_TEST,SECOND_TEST,FINAL_TEST))
            scores.computeIfAbsent(grade.get("enrollmentId").toString(),key->new HashMap<>())
                    .putIfAbsent((String)grade.get("title"),(BigDecimal)grade.get("score"));
        for(var student:students){
            String enrollment=String.valueOf(student.get("enrollmentId"));
            var counts=attendance.getOrDefault(enrollment,Map.of());
            long finalized=count(counts.get("finalizedSessions")),attended=count(counts.get("attendedSessions"));
            student.put("totalSessions",count(counts.get("totalSessions")));
            student.put("finalizedSessions",finalized);
            student.put("attendedSessions",attended);
            student.put("lateSessions",count(counts.get("lateSessions")));
            student.put("absentSessions",count(counts.get("absentSessions")));
            student.put("excusedSessions",count(counts.get("excusedSessions")));
            // Share of the sessions held so far, so a class early in its course is not shown as mostly absent.
            student.put("attendanceRate",attendancePercent(attended,finalized));
            var learnerScores=scores.getOrDefault(enrollment,Map.of());
            student.put("firstTestScore",learnerScores.get(FIRST_TEST));
            student.put("secondTestScore",learnerScores.get(SECOND_TEST));
            student.put("finalTestScore",learnerScores.get(FINAL_TEST));
            student.put("totalScore",totalScore(learnerScores));
        }
    }

    private static long count(Object value){return value instanceof Number n?n.longValue():0;}

    /** Completion depends on the scores only; attendance is followed up with reminder e-mails instead. */
    static boolean passesAcademicRequirements(Map<String,Object> details){
        return Boolean.TRUE.equals(details.get("finalPass"))&&Boolean.TRUE.equals(details.get("totalPass"));
    }

    public Map<String,Object> closureConditions(Map<String,Object> enrollment){
        long student=((Number)enrollment.get("studentId")).longValue();Object contract=enrollment.get("contractId");
        boolean academic=enrollment.get("academicCompletedAt")!=null
                ||(enrollment.get("closedAt")!=null&&"COMPLETED".equals(enrollment.get("closureOutcome")));
        boolean failed=enrollment.get("academicFailedAt")!=null;
        boolean assets=d.count("SELECT COUNT(*) FROM equipment_loans WHERE student_id=? AND returned_at IS NULL AND (contract_id=? OR (contract_id IS NULL AND class_id=?))",student,contract==null?null:uuid(contract.toString()),uuid(enrollment.get("classId").toString()))==0;
        boolean withdrawal="WITHDRAWN".equals(enrollment.get("status"));
        // A passed learner's record closes after the course is completed (CourseCompletion), not on the grades alone.
        boolean completed=enrollment.get("courseCompletedAt")!=null
                ||(enrollment.get("closedAt")!=null&&"COMPLETED".equals(enrollment.get("closureOutcome")));
        Map<String,Object> conditions=new LinkedHashMap<>();
        conditions.put("academic",academic);
        conditions.put("academicFailed",failed);
        conditions.put("completed",completed);
        conditions.put("assets",assets);
        conditions.put("withdrawal",withdrawal);
        conditions.put("ready",assets&&(withdrawal||failed||completed));
        return conditions;
    }
    public Map<String,Object> close(String id,Map<String,Object> p,User u,String action){
        role(u,"MANAGER");var e=d.record("closures",id,u);UUID key=uuid(id);
        if(e.get("contractId")!=null)d.one("SELECT id FROM training_contracts WHERE id=? FOR UPDATE",uuid(e.get("contractId").toString()));
        d.one("SELECT id FROM training_classes WHERE id=? FOR UPDATE",uuid(e.get("classId").toString()));d.lock("training_enrollments",key,p);
        e=d.record("closures",id,u);
        if(e.get("closedAt")!=null)throw conflict("Hồ sơ đã đóng");
        if(action.equals("withdraw")){
            if(e.get("academicCompletedAt")!=null||e.get("academicFailedAt")!=null)throw conflict("Hệ thống đã ghi nhận kết quả khóa học");
            LocalDate date=date(p,"withdrawnOn",true);d.jdbc.update("UPDATE training_enrollments SET status='WITHDRAWN',withdrawn_on=?,withdrawal_reason=?,withdrawal_evidence=?,version=version+1 WHERE id=?",date,text(p,"withdrawalReason",1000,true),text(p,"withdrawalEvidence",1000,true),key);
            d.jdbc.update("UPDATE equipment_loans SET return_status='RETURN_DUE',version=version+1 WHERE student_id=? AND class_id=? AND returned_at IS NULL",e.get("studentId"),uuid(e.get("classId").toString()));
        }else{
            if(!Boolean.TRUE.equals(closureConditions(e).get("ready")))throw conflict("Chưa đủ điều kiện về kết quả khóa học và thu hồi thiết bị để đóng hồ sơ");
            boolean withdrawn="WITHDRAWN".equals(e.get("status"));
            String outcome=withdrawn?"WITHDRAWN":e.get("academicFailedAt")!=null?"FAILED":"COMPLETED";
            d.jdbc.update("UPDATE training_enrollments SET status=?,closure_outcome=?,closed_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?",withdrawn?"WITHDRAWN":"COMPLETED",outcome,key);
            d.jdbc.update("UPDATE training_classes SET status='COMPLETED',version=version+1 WHERE id=? AND NOT EXISTS(SELECT 1 FROM training_enrollments en WHERE en.class_id=training_classes.id AND en.closed_at IS NULL)",uuid(e.get("classId").toString()));
        }return saved("TrainingClosureDetail",key);
    }
    public void notifyNewConsultation(UUID id, String fullName, String programName) {
        var recipients = d.jdbc.queryForList("""
                SELECT u.user_id FROM m_user u JOIN m_role r ON r.role_id=u.role_id
                WHERE u.role_id=? AND r.code=? AND u.account_enabled=TRUE AND u.account_locked=FALSE
                  AND EXISTS (SELECT 1 FROM role_function f WHERE f.role_id=u.role_id AND f.function_code='ListNotification')
                  AND EXISTS (SELECT 1 FROM role_function f WHERE f.role_id=u.role_id AND f.function_code='ListAdmissionApplicationDetail')
                """, Long.class, DashboardRole.HR.id(), DashboardRole.HR.name());
        String content = fullName + " vừa đăng ký nhận tư vấn về khóa " + programName + " trên website.";
        for (long recipient : recipients) {
            notify(recipient, "Có học viên muốn nhận tư vấn", content, "ListAdmissionApplicationDetail", id.toString(), null);
        }
    }

    public void notify(long recipient,String title,String content,String target,String id,User sender){d.jdbc.update("INSERT INTO user_notifications(id,recipient_id,sender_id,title,content,target_screen,target_id) VALUES (?,?,?,?,?,?,?)",UUID.randomUUID(),recipient,sender==null?null:sender.id,title,content,target,id);}
    public Map<String,Object> sendNotification(Map<String,Object> p,User u){
        role(u,"MANAGER");String title=text(p,"title",160,true),content=text(p,"content",4000,true);OffsetDateTime when=instant(p,"scheduledAt",false);
        var recipients=items(p,"recipients");if(recipients.isEmpty())throw invalid("recipients","Chọn ít nhất một người nhận");Set<Long> unique=new HashSet<>();
        for(var r:recipients){long id=number(r,"id",1,Long.MAX_VALUE);if(!unique.add(id))throw invalid("recipients","Người nhận bị trùng");d.record("students",Long.toString(id),u);UUID key=UUID.randomUUID();d.jdbc.update("INSERT INTO user_notifications(id,recipient_id,sender_id,title,content,scheduled_at) VALUES (?,?,?,?,?,?)",key,id,u.id,title,content,when==null?OffsetDateTime.now():when);}
        return saved("ListNotification",u.id);
    }
}
