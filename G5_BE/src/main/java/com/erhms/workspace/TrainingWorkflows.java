package com.erhms.workspace;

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
    static final BigDecimal FIXED_EQUIPMENT_DEPOSIT = BigDecimal.valueOf(5_000_000);
    private static final String FIRST_TEST = "Điểm kiểm tra lần 1";
    private static final String SECOND_TEST = "Điểm kiểm tra lần 2";
    private static final String FINAL_TEST = "Điểm kiểm tra cuối kỳ";
    private static final String PAID_UNASSIGNED_CONTRACT="c.status='ACTIVE' AND COALESCE((SELECT SUM(t.amount) FROM financial_transactions t WHERE t.contract_id=c.id AND t.kind='TUITION' AND t.status='CONFIRMED'),0)>=c.tuition_due AND NOT EXISTS(SELECT 1 FROM training_enrollments linked WHERE linked.contract_id=c.id)";
    private static final String MATCH_CONTRACT_COURSE="(c.course_id=? OR (c.course_id IS NULL AND c.registered_course_name IN (?,?)))";
    private static final String MATCH_SELECTED_CLASS="(c.class_id IS NULL OR c.class_id=?)";
    final WorkflowData d;final ContractTemplateData contractTemplate;final AttendanceReminders reminders;
    public TrainingWorkflows(WorkflowData d,ContractTemplateData contractTemplate,AttendanceReminders reminders){this.d=d;this.contractTemplate=contractTemplate;this.reminders=reminders;}
    static Map<String,Object> saved(String screen,Object id){return Map.of("screen",screen,"id",String.valueOf(id),"notice","Đã lưu thông tin thành công.");}

    public List<Map<String,Object>> unassignedStudents(String classId,User u){
        role(u,"MANAGER");var cl=d.record("classes",classId,u);
        if(cl.get("courseId")==null||!List.of("PLANNED","ACTIVE").contains(cl.get("status")))return List.of();
        var registered=EnrollmentCourses.find(cl.get("courseName"));
        String registeredName=registered==null?null:registered.name();
        return d.rows("SELECT scoped.id,scoped.student_code,scoped.full_name,scoped.email,scoped.phone FROM ("+d.base("students",u)+") scoped JOIN m_user account ON account.user_id=scoped.id WHERE account.account_enabled=TRUE AND account.account_locked=FALSE AND NOT EXISTS(SELECT 1 FROM training_enrollments e WHERE e.student_id=scoped.id AND ((e.status IN ('ACTIVE','PENDING') AND e.academic_failed_at IS NULL) OR e.class_id=?)) AND EXISTS(SELECT 1 FROM training_contracts c WHERE c.student_id=scoped.id AND "+MATCH_CONTRACT_COURSE+" AND c.manager_id=? AND "+MATCH_SELECTED_CLASS+" AND "+PAID_UNASSIGNED_CONTRACT+") ORDER BY scoped.full_name,scoped.id",uuid(classId),uuid(cl.get("courseId").toString()),registeredName,EnrollmentCourses.formerName(registeredName),u.id,uuid(classId));
    }

    public Map<String,Object> addClassStudents(String id,Map<String,Object> p,User u){
        role(u,"MANAGER");UUID key=uuid(id);var cl=d.record("classes",id,u);
        if(!List.of("PLANNED","ACTIVE").contains(cl.get("status")))throw conflict("Chỉ thêm học viên vào lớp đang chuẩn bị hoặc đang học");
        if(cl.get("courseId")==null)throw invalid("students","Lớp cần liên kết khóa học trước khi xếp học viên");
        UUID courseId=uuid(cl.get("courseId").toString());
        var registered=EnrollmentCourses.find(cl.get("courseName"));
        String registeredName=registered==null?null:registered.name();
        var selected=items(p,"students");if(selected.isEmpty())throw invalid("students","Chọn ít nhất một học viên chưa được xếp lớp");
        SortedSet<Long> students=new TreeSet<>();
        for(var item:selected)if(!students.add(number(item,"id",1,Long.MAX_VALUE)))throw invalid("students","Danh sách học viên bị trùng");
        Map<Long,UUID> contracts=new LinkedHashMap<>();
        for(long student:students){
            d.record("students",Long.toString(student),u);
            var eligible=d.rows("SELECT c.id FROM training_contracts c WHERE c.student_id=? AND "+MATCH_CONTRACT_COURSE+" AND c.manager_id=? AND "+MATCH_SELECTED_CLASS+" AND "+PAID_UNASSIGNED_CONTRACT+" ORDER BY c.class_id NULLS LAST,c.id",student,courseId,registeredName,EnrollmentCourses.formerName(registeredName),u.id,key);
            if(eligible.isEmpty())throw invalid("students","Chỉ xếp lớp cho học viên đã được kế toán xác nhận đủ học phí của khóa học này và chưa được xếp lớp");
            contracts.put(student,uuid(eligible.get(0).get("id").toString()));
        }
        // Finance and closure workflows lock the contract first. Keep the same order:
        // contracts (sorted) -> course -> students (sorted) -> class.
        for(UUID contract:new TreeSet<>(contracts.values()))d.one("SELECT id FROM training_contracts WHERE id=? FOR UPDATE",contract);
        d.one("SELECT id FROM training_courses WHERE id=? FOR UPDATE",courseId);
        var latestCourse=d.record("courses",courseId.toString(),u);
        registered=EnrollmentCourses.find(latestCourse.get("name"));registeredName=registered==null?null:registered.name();
        for(long student:students){
            d.one("SELECT user_id FROM m_user WHERE user_id=? FOR UPDATE",student);d.record("students",Long.toString(student),u);d.requireRoleId(student,3);
            if(d.count("SELECT COUNT(*) FROM training_enrollments WHERE student_id=? AND ((status IN ('ACTIVE','PENDING') AND academic_failed_at IS NULL) OR class_id=?)",student,key)>0)throw conflict("Học viên đã được xếp lớp hoặc đã có hồ sơ tại lớp này. Hãy tải lại danh sách.");
            if(d.count("SELECT COUNT(*) FROM training_contracts c WHERE c.id=? AND c.student_id=? AND "+MATCH_CONTRACT_COURSE+" AND c.manager_id=? AND "+MATCH_SELECTED_CLASS+" AND "+PAID_UNASSIGNED_CONTRACT,contracts.get(student),student,courseId,registeredName,EnrollmentCourses.formerName(registeredName),u.id,key)==0)throw conflict("Thông tin học phí hoặc xếp lớp đã thay đổi. Hãy tải lại danh sách học viên.");
        }
        d.lock("training_classes",key,p);cl=d.record("classes",id,u);
        if(!List.of("PLANNED","ACTIVE").contains(cl.get("status")))throw conflict("Chỉ thêm học viên vào lớp đang chuẩn bị hoặc đang học");
        long additional=0;
        for(UUID contract:contracts.values())if(d.count("SELECT COUNT(*) FROM training_contracts WHERE id=? AND class_id=?",contract,key)==0)additional++;
        if(ClassReservations.occupied(d,key,null)+additional>((Number)cl.get("capacity")).longValue())throw invalid("students","Số học viên được chọn vượt quá chỗ trống đã trừ các hợp đồng giữ chỗ của lớp");
        for(long student:students){
            d.jdbc.update("UPDATE training_contracts SET course_id=COALESCE(course_id,?),class_id=COALESCE(class_id,?),version=version+1 WHERE id=? AND (course_id IS NULL OR class_id IS NULL)",courseId,key,contracts.get(student));
            insertEnrollment(key,student,contracts.get(student),cl.get("lecturerId")!=null);
        }
        d.jdbc.update("UPDATE training_classes SET version=version+1 WHERE id=?",key);
        return saved("ClassDetail",key);
    }

    private void insertEnrollment(UUID classId,long studentId,UUID contractId,boolean hasLecturer){
        d.jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status,assignment_status,contract_id) VALUES (?,?,?,'ACTIVE',?,?)",
                UUID.randomUUID(),classId,studentId,hasLecturer?"CONFIRMED":"PENDING",contractId);
    }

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
        String notes=cancelled?"":text(p,"notes",2000,status.equals("NEEDS_COUNSELING"));
        OffsetDateTime appointment=status.equals("NEEDS_COUNSELING")?instant(p,"appointmentAt",false):null;
        LocalDate documentDue=status.equals("DOCUMENT_APPOINTMENT")?date(p,"documentDueOn",true):null;
        String reason=cancelled?text(p,"discontinuationReason",2000,true):null;
        String course=cancelled?"":AdmissionProfiles.enrollmentCourse(p,false);
        String email=cancelled?"":admissionEmail(p,false);
        if(!email.isEmpty()&&!email.equalsIgnoreCase(Objects.toString(admission.get("email"),"").strip()))
            d.jdbc.update("UPDATE consultation_registrations SET email=? WHERE id=?",email,key);
        boolean changedCourse=!course.isEmpty()&&!course.equals(admission.get("enrollmentCourse"));
        if(changedCourse)d.jdbc.update("UPDATE consultation_registrations SET enrollment_course=? WHERE id=?",course,key);
        if(rows.isEmpty())d.jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,appointment_at,channel,notes,document_due_on,discontinuation_reason) VALUES (?,?,?,?,?,?,?,?,?)",UUID.randomUUID(),key,u.id,status,appointment,channel,notes.isEmpty()?null:notes,documentDue,reason);
        else d.jdbc.update("UPDATE consultation_followups SET assigned_to=?,status=?,appointment_at=?,channel=?,notes=?,document_due_on=?,discontinuation_reason=?,updated_at=CURRENT_TIMESTAMP,version=version+1 WHERE consultation_id=?",u.id,status,appointment,channel,notes.isEmpty()?null:notes,documentDue,reason,key);
        String history=cancelled?reason:notes.isEmpty()?"Hẹn nộp hồ sơ ngày "+documentDue.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))+".":notes;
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

        String email=admissionEmail(input,true);
        if(!email.equalsIgnoreCase(Objects.toString(record.get("email"),"").strip())){
            d.jdbc.update("UPDATE consultation_registrations SET email=? WHERE id=?",email,admission);
            int updated=d.jdbc.update("UPDATE consultation_followups SET assigned_to=COALESCE(assigned_to,?),version=version+1,updated_at=CURRENT_TIMESTAMP WHERE consultation_id=?",actor.id,admission);
            if(updated==0)d.jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,version) VALUES (?,?,?,'NEW',1)",UUID.randomUUID(),admission,actor.id);
        }
        return Map.of("screen","ListAdmissionApplicationDetail","id",id,"notice","Đã lưu email học viên.");
    }

    private static String admissionEmail(Map<String,Object> input,boolean required){
        String email=text(input,"email",190,required).toLowerCase(Locale.ROOT);
        if(!email.isEmpty()&&!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))throw invalid("email","Email không hợp lệ");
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
    public Map<String,Object> contract(String id,Map<String,Object> p,User u){
        role(u,"MANAGER");UUID key=id==null?UUID.randomUUID():uuid(id);Map<String,Object> existing=null;
        if(id!=null){existing=d.record("contracts",id,u);if(!isUnsentDraft(existing))throw conflict("Chỉ được sửa hợp đồng bản nháp chưa gửi ký.");}
        UUID admission=uuid(p,"consultationId");
        // Consultation updates take the same parent lock; recheck the latest status before creating a contract.
        UUID previousAdmission=existing==null||existing.get("consultationId")==null?null:uuid(existing.get("consultationId").toString());
        var admissionLocks=new TreeSet<UUID>();admissionLocks.add(admission);if(previousAdmission!=null)admissionLocks.add(previousAdmission);
        for(UUID locked:admissionLocks)d.one("SELECT id FROM consultation_registrations WHERE id=? FOR UPDATE",locked);
        if(id!=null){
            d.lock("training_contracts",key,p);existing=d.record("contracts",id,u);
            if(!Objects.equals(previousAdmission,existing.get("consultationId")==null?null:uuid(existing.get("consultationId").toString())))throw conflict("Hồ sơ liên kết hợp đồng vừa thay đổi. Hãy tải lại.");
            if(!isUnsentDraft(existing))throw conflict("Chỉ được sửa hợp đồng bản nháp chưa gửi ký.");
        }
        var application=d.one("SELECT r.*,f.forwarded_at,COALESCE(f.status,'NEW') AS status FROM consultation_registrations r LEFT JOIN consultation_followups f ON f.consultation_id=r.id WHERE r.id=?",admission);
        if("ADMISSION".equals(application.get("intakeSource"))&&application.get("forwardedAt")==null)throw invalid("consultationId","Chờ tuyển sinh chuyển hồ sơ sang quản lý học vụ trước khi lập hợp đồng.");
        boolean keepExisting=existing!=null&&admission.toString().equals(Objects.toString(existing.get("consultationId"),""))&&List.of("CONTRACTED","PROFILE_CREATED").contains(application.get("status"));
        boolean ready=List.of("PROFILE_PENDING","PROFILE_CREATED").contains(application.get("status"))||("EXCEL".equals(application.get("intakeSource"))&&"CONTACTED".equals(application.get("status")));
        if(!ready&&!keepExisting)throw invalid("consultationId","Chỉ lập hợp đồng sau khi đã nhận bản scan hồ sơ hoặc nhập học viên từ Excel");
        var registeredCourse=EnrollmentCourses.find(application.get("enrollmentCourse"));
        boolean sameAdmission=existing!=null&&admission.toString().equals(Objects.toString(existing.get("consultationId"),""));
        Object savedCourseId=sameAdmission?existing.get("courseId"):null;
        UUID savedCourse=savedCourseId==null?null:uuid(savedCourseId.toString());
        String requestedClass=text(p,"classId",100,false);
        UUID selectedClass=!requestedClass.isEmpty()?uuid(requestedClass):existing!=null&&existing.get("classId")!=null?uuid(existing.get("classId").toString()):null;
        if(selectedClass==null)throw invalid("classId","Chọn lớp học theo kế hoạch trước khi lập hợp đồng.");
        boolean sameClass=existing!=null&&selectedClass.toString().equals(existing.get("classId"));
        var targetClass=d.record("classes",selectedClass.toString(),u);
        if(targetClass.get("courseId")==null)throw invalid("classId","Lớp cần liên kết khóa đào tạo trước khi lập hợp đồng.");
        String requestedCourse=text(p,"courseId",100,false);
        UUID course=uuid(targetClass.get("courseId").toString());
        if(!requestedCourse.isEmpty())course=uuid(requestedCourse);
        else if(savedCourse!=null)course=savedCourse;
        boolean sameCourse=course.equals(savedCourse);
        if(registeredCourse!=null&&savedCourse!=null&&!sameCourse)
            throw invalid("courseId","Khóa học đã đăng ký trên hợp đồng chỉ nhận lớp thuộc khóa đó.");
        d.one("SELECT id FROM training_courses WHERE id=? FOR UPDATE",course);
        var co=d.record("courses",course.toString(),u);
        if(!List.of("OPEN","ACTIVE").contains(co.get("status")))throw invalid("courseId","Chọn khóa học đang mở tuyển sinh hoặc đang hoạt động");
        if(registeredCourse!=null&&!(sameCourse&&sameClass)
                &&!EnrollmentCourses.normalized(registeredCourse.name()).equals(EnrollmentCourses.normalized(co.get("name").toString())))
            throw invalid("courseId","Khóa học trên hợp đồng phải khớp khóa học đã đăng ký trong hồ sơ.");
        var classLocks=new TreeSet<UUID>();classLocks.add(selectedClass);
        if(existing!=null&&existing.get("classId")!=null)classLocks.add(uuid(existing.get("classId").toString()));
        for(UUID locked:classLocks)d.one("SELECT id FROM training_classes WHERE id=? FOR UPDATE",locked);
        targetClass=d.record("classes",selectedClass.toString(),u);
        if(!Boolean.TRUE.equals(targetClass.get("planFixed"))||targetClass.get("startsOn")==null||targetClass.get("endsOn")==null||targetClass.get("lecturerId")==null)
            throw invalid("classId","Chọn lớp có lịch cố định và giảng viên đã được admin xác nhận.");
        if(!course.toString().equals(targetClass.get("courseId")))throw invalid("classId","Lớp phải thuộc đúng khóa học trên hợp đồng.");
        if(!List.of("PLANNED","ACTIVE").contains(targetClass.get("status")))throw invalid("classId","Chọn lớp đang chuẩn bị khai giảng hoặc đang hoạt động.");
        if(!sameClass&&LocalDate.parse(targetClass.get("endsOn").toString()).isBefore(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))))
            throw invalid("classId","Lớp đã kết thúc thời gian đào tạo; chọn lớp trong kế hoạch hiện tại.");
        d.requireRoleId(((Number)targetClass.get("lecturerId")).longValue(),2);
        if(ClassReservations.occupied(d,selectedClass,id==null?null:key)>=((Number)targetClass.get("capacity")).longValue())
            throw invalid("classId","Lớp đã đủ sĩ số, bao gồm các hợp đồng đang giữ chỗ. Chọn lớp còn chỗ trống.");
        String courseName=sameCourse&&existing.get("registeredCourseName")!=null?existing.get("registeredCourseName").toString():registeredCourse!=null?registeredCourse.name():co.get("name").toString();
        int courseMonths=sameCourse&&existing.get("registeredDurationMonths")!=null?((Number)existing.get("registeredDurationMonths")).intValue():registeredCourse!=null?registeredCourse.durationMonths():((Number)co.get("durationMonths")).intValue();
        long managerId=u.id;
        if(d.count("SELECT COUNT(*) FROM training_contracts WHERE consultation_id=? AND (registered_course_name IN (?,?) OR course_id=?) AND id<>? AND status<>'CANCELLED'",admission,courseName,EnrollmentCourses.formerName(courseName),course,key)>0)throw invalid("consultationId","Hồ sơ này đã có hợp đồng cho khóa học được chọn");
        String email=text(application,"email",190,true).toLowerCase(Locale.ROOT);
        if(!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))throw invalid("email","Cần cập nhật email hợp lệ của học viên trước khi lập hợp đồng");
        String applicant=text(application,"fullName",160,true),phone=text(application,"phone",30,false);
        var accounts=d.rows("SELECT user_id AS id,role_id,account_enabled,account_locked FROM m_user WHERE LOWER(TRIM(email))=?",email);
        if(accounts.size()>1)throw invalid("email","Email có nhiều tài khoản; cần quản trị viên kiểm tra trước khi lập hợp đồng");
        Long student=null;
        if(!accounts.isEmpty()){
            var account=accounts.get(0);
            if(((Number)account.get("roleId")).longValue()!=3||!Boolean.TRUE.equals(account.get("accountEnabled"))||Boolean.TRUE.equals(account.get("accountLocked")))throw invalid("email","Email thuộc tài khoản không phải học viên đang hoạt động");
            student=((Number)account.get("id")).longValue();
        }
        if(p.get("studentId")!=null&&!Objects.equals(student,number(p,"studentId",1,Long.MAX_VALUE)))throw invalid("studentId","Tài khoản phải khớp email học viên trong hồ sơ; không chọn tài khoản khác");
        if(existing!=null&&existing.get("studentId")!=null&&!Objects.equals(((Number)existing.get("studentId")).longValue(),student))throw invalid("consultationId","Hợp đồng đã gắn tài khoản; không chuyển sang học viên khác");
        LocalDate start=LocalDate.parse(targetClass.get("startsOn").toString()),due=date(p,"paymentDueOn",true);
        if(p.get("startsOn")!=null&&!p.get("startsOn").toString().isBlank()&&!start.equals(date(p,"startsOn",true)))
            throw invalid("startsOn","Ngày bắt đầu hợp đồng phải trùng ngày khai giảng cố định của lớp đã chọn.");
        BigDecimal tuition=p.containsKey("tuitionDue")?money(p,"tuitionDue"):sameCourse?new BigDecimal(existing.get("tuitionDue").toString()):registeredCourse!=null?registeredCourse.tuitionFee():money(p,"tuitionDue");
        BigDecimal deposit=FIXED_EQUIPMENT_DEPOSIT;
        String terms=text(p,"terms",4000,false),schedule=existing==null?"":Objects.toString(existing.get("paymentSchedule"),"");
        if(id==null)d.jdbc.update("INSERT INTO training_contracts(id,code,student_id,student_email,applicant_name,applicant_phone,consultation_id,course_id,class_id,registered_course_name,registered_duration_months,tuition_due,deposit_due,status,created_by,manager_id,starts_on,payment_due_on,payment_schedule,terms) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'DRAFT',?,?,?,?,?,?)",key,"HD-"+key.toString().substring(0,8).toUpperCase(Locale.ROOT),student,email,applicant,phone,admission,course,selectedClass,courseName,courseMonths,tuition,deposit,u.id,managerId,start,due,schedule,terms);
        else d.jdbc.update("UPDATE training_contracts SET student_id=?,student_email=?,applicant_name=?,applicant_phone=?,consultation_id=?,course_id=?,class_id=?,registered_course_name=?,registered_duration_months=?,tuition_due=?,deposit_due=?,manager_id=?,starts_on=?,payment_due_on=?,payment_schedule=?,terms=?,version=version+1 WHERE id=?",student,email,applicant,phone,admission,course,selectedClass,courseName,courseMonths,tuition,deposit,managerId,start,due,schedule,terms,key);
        d.jdbc.update("UPDATE consultation_followups SET status=CASE WHEN profile_student_id IS NOT NULL THEN 'PROFILE_CREATED' ELSE 'CONTRACTED' END,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE consultation_id=?",admission);
        if(previousAdmission!=null&&!previousAdmission.equals(admission))restoreAdmissionAfterContractRemoval(previousAdmission);
        if(previousAdmission!=null&&!previousAdmission.equals(admission))d.jdbc.update("UPDATE training_contracts SET template_data='{}' WHERE id=?",key);
        contractTemplate.save(key,p,u);
        return saved("TrainingContractDetail",key);
    }

    public Map<String,Object> deleteDraft(String id, Map<String,Object> input, User actor) {
        role(actor,"MANAGER");
        UUID key=uuid(id);
        var draft=d.record("contracts",id,actor);
        requireUnsentDraft(draft);
        Object admissionId=draft.get("consultationId");
        UUID admission=admissionId==null?null:uuid(admissionId.toString());
        // Follow the same admission-before-contract lock order as editing a draft.
        if(admission!=null)d.one("SELECT id FROM consultation_registrations WHERE id=? FOR UPDATE",admission);
        d.lock("training_contracts",key,input);
        draft=d.record("contracts",id,actor);
        requireUnsentDraft(draft);
        if(!Objects.equals(admissionId,draft.get("consultationId")))throw conflict("Hồ sơ liên kết hợp đồng vừa thay đổi. Hãy tải lại.");

        try {
            d.jdbc.update("DELETE FROM training_contracts WHERE id=? AND status='DRAFT'",key);
        } catch(DataIntegrityViolationException failure) {
            throw conflict("Bản nháp đã có hồ sơ xử lý liên quan nên cần được giữ lại.");
        }
        if(admission!=null)restoreAdmissionAfterContractRemoval(admission);
        return Map.of("screen","ListTrainingContract","id",id,"notice","Đã xóa hợp đồng bản nháp.");
    }

    private static void requireUnsentDraft(Map<String,Object> contract) {
        if(!isUnsentDraft(contract))throw conflict("Chỉ được xóa hợp đồng bản nháp chưa gửi ký.");
    }

    static boolean isUnsentDraft(Map<String,Object> contract) {
        boolean issued=List.of("signatureSentAt","signatureSubmittedAt","signatureApprovedAt","printFileId",
                "signedScanFileId","signedOn","handedOverAt").stream().anyMatch(field->contract.get(field)!=null);
        return "DRAFT".equals(contract.get("status"))&&!issued&&Objects.toString(contract.get("signatureEvidence"),"").isBlank();
    }

    private void restoreAdmissionAfterContractRemoval(UUID admission) {
        d.jdbc.update("""
                UPDATE consultation_followups
                SET status=CASE WHEN profile_student_id IS NOT NULL THEN 'PROFILE_CREATED'
                    WHEN (SELECT intake_source FROM consultation_registrations WHERE id=?)='EXCEL' THEN 'CONTACTED'
                    ELSE 'PROFILE_PENDING' END,
                    version=version+1,updated_at=CURRENT_TIMESTAMP
                WHERE consultation_id=? AND status='CONTRACTED' AND NOT EXISTS(
                    SELECT 1 FROM training_contracts WHERE consultation_id=? AND status<>'CANCELLED')
                """,admission,admission,admission);
    }

    public Map<String,Object> assignment(String id,Map<String,Object> p,User u){
        role(u,"MANAGER");var enrollment=d.record("assignments",id,u);UUID key=uuid(id);
        d.one("SELECT id FROM training_classes WHERE id=? FOR UPDATE",uuid(enrollment.get("classId").toString()));d.lock("training_enrollments",key,p);
        if(enrollment.get("closedAt")!=null||enrollment.get("academicFailedAt")!=null||!List.of("ACTIVE","PENDING").contains(enrollment.get("status")))throw conflict("Ghi danh đã kết thúc, không thay đổi xếp lớp");
        var cl=d.record("classes",enrollment.get("classId").toString(),u);
        if(cl.get("lecturerId")==null)throw conflict("Cần phân công giảng viên cho lớp trước khi xác nhận");
        if(d.count("SELECT COUNT(*) FROM training_enrollments WHERE class_id=? AND status IN ('ACTIVE','PENDING')",uuid(cl.get("id").toString()))>((Number)cl.get("capacity")).longValue())throw conflict("Lớp vượt sức chứa");
        d.jdbc.update("UPDATE training_enrollments SET assignment_status='CONFIRMED',version=version+1 WHERE id=?",key);
        return saved("AutoAssignmentDetail",key);
    }
    public Map<String,Object> attendance(String id,Map<String,Object> p,User u,boolean correction){
        role(u,"LECTURER");UUID sessionId=correction?uuid(p,"sessionId"):uuid(id);var session=d.record("sessions",sessionId.toString(),u);d.lock("training_sessions",sessionId,p);
        if(Boolean.TRUE.equals(session.get("attendanceFinalized")))throw conflict("Điểm danh đã chốt. Không được chỉnh sửa ngoài thời hạn/quyền được cấp");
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
            if(!roster.contains(enrollment))throw invalid("records","Học viên không thuộc lớp đang học hoặc kết quả học tập đã được xác nhận");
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
    // Finance holds the contract lock. Keep the student -> class order used by manual placement.
    String enrollAfterTuition(UUID contractId){
        var contract=d.one("SELECT * FROM training_contracts WHERE id=?",contractId);
        if(d.count("SELECT COUNT(*) FROM training_enrollments WHERE contract_id=?",contractId)>0)return "";

        String paid="Học phí đã được xác nhận đủ cho hợp đồng "+contract.get("code")+". ";
        Number manager=(Number)contract.get("managerId");
        Object selectedClass=contract.get("classId");
        if(selectedClass==null){
            if(manager!=null)notify(manager.longValue(),"Học viên đã đủ học phí, chờ xếp lớp",paid+"Hợp đồng chưa liên kết lớp. Chọn lớp thuộc khóa học và thêm học viên.","ListClass",null,null);
            return "Hợp đồng chưa liên kết lớp. Quản lý học viên cần xếp lớp.";
        }

        UUID classId=uuid(selectedClass.toString());
        long studentId=((Number)contract.get("studentId")).longValue();
        var student=d.one("SELECT role_id,account_enabled,account_locked FROM m_user WHERE user_id=? FOR UPDATE",studentId);
        var classroom=d.one("SELECT * FROM training_classes WHERE id=? FOR UPDATE",classId);
        if(canEnrollAfterTuition(contract,student,classroom,classId,studentId)){
            insertEnrollment(classId,studentId,contractId,classroom.get("lecturerId")!=null);
            d.jdbc.update("UPDATE training_classes SET version=version+1 WHERE id=?",classId);
            String enrolled="Học viên đã được xếp vào lớp "+classroom.get("code")+" · "+classroom.get("name")+".";
            if(manager!=null)notify(manager.longValue(),"Học viên đã được xếp lớp",paid+enrolled,"ClassDetail",classId.toString(),null);
            return enrolled;
        }

        String pending="Cần kiểm tra điều kiện xếp lớp cho hợp đồng.";
        if(manager!=null)notify(manager.longValue(),"Cần kiểm tra xếp lớp",paid+pending,"TrainingContractDetail",contractId.toString(),null);
        return pending;
    }

    private boolean canEnrollAfterTuition(Map<String,Object> contract,Map<String,Object> student,Map<String,Object> classroom,UUID classId,long studentId){
        if(((Number)student.get("roleId")).intValue()!=3||!Boolean.TRUE.equals(student.get("accountEnabled"))||Boolean.TRUE.equals(student.get("accountLocked")))return false;
        if(!List.of("PLANNED","ACTIVE").contains(classroom.get("status"))||classroom.get("courseId")==null)return false;

        Object contractCourse=contract.get("courseId");
        if(contractCourse!=null&&!contractCourse.equals(classroom.get("courseId")))return false;
        if(contractCourse==null){
            var course=d.one("SELECT name FROM training_courses WHERE id=?",uuid(classroom.get("courseId").toString()));
            var registered=EnrollmentCourses.find(course.get("name"));
            if(registered==null||!registered.equals(EnrollmentCourses.find(contract.get("registeredCourseName"))))return false;
        }

        // The signed contract already holds a seat in this class.
        if(ClassReservations.occupied(d,classId,null)>((Number)classroom.get("capacity")).longValue())return false;
        return d.count("SELECT COUNT(*) FROM training_enrollments WHERE student_id=? AND (class_id=? OR (status IN ('ACTIVE','PENDING') AND academic_failed_at IS NULL))",studentId,classId)==0;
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
        BigDecimal totalScore=null;
        if(scores.size()==3){
            totalScore=scores.get(FIRST_TEST).multiply(BigDecimal.valueOf(30))
                    .add(scores.get(SECOND_TEST).multiply(BigDecimal.valueOf(30)))
                    .add(finalScore.multiply(BigDecimal.valueOf(40))).movePointLeft(2).stripTrailingZeros();
        }

        Map<String,Object> details=new LinkedHashMap<>();
        details.put("attendedSessions",attendedSessions);
        details.put("totalSessions",totalSessions);
        details.put("attendancePercent",totalSessions==0?null:BigDecimal.valueOf(attendedSessions*100)
                .divide(BigDecimal.valueOf(totalSessions),2,RoundingMode.HALF_UP));
        details.put("absentSessions",absentSessions);
        details.put("attendanceComplete",totalSessions>0&&totalSessions==finalizedSessions);
        details.put("finalScore",finalScore);
        details.put("totalScore",totalScore);
        details.put("finalPass",finalScore!=null&&finalScore.compareTo(BigDecimal.valueOf(4))>0);
        details.put("totalPass",totalScore!=null&&totalScore.compareTo(BigDecimal.valueOf(5))>0);
        return details;
    }

    private boolean academicReviewReady(Map<String,Object> enrollment,Map<String,Object> details){
        return "ACTIVE".equals(enrollment.get("status"))&&enrollment.get("closedAt")==null
                &&enrollment.get("academicCompletedAt")==null&&enrollment.get("academicFailedAt")==null
                &&Boolean.TRUE.equals(details.get("attendanceComplete"))&&details.get("totalScore")!=null;
    }

    /** Completion depends on the scores only; attendance is followed up with reminder e-mails instead. */
    private boolean passesAcademicRequirements(Map<String,Object> details){
        return Boolean.TRUE.equals(details.get("finalPass"))&&Boolean.TRUE.equals(details.get("totalPass"));
    }

    public Map<String,Object> closureConditions(Map<String,Object> enrollment,User viewer){
        long student=((Number)enrollment.get("studentId")).longValue();Object contract=enrollment.get("contractId");
        boolean academic=enrollment.get("academicCompletedAt")!=null
                ||(enrollment.get("closedAt")!=null&&"COMPLETED".equals(enrollment.get("closureOutcome")));
        boolean failed=enrollment.get("academicFailedAt")!=null;
        boolean assets=d.count("SELECT COUNT(*) FROM equipment_loans WHERE student_id=? AND returned_at IS NULL AND (contract_id=? OR (contract_id IS NULL AND class_id=?))",student,contract==null?null:uuid(contract.toString()),uuid(enrollment.get("classId").toString()))==0;
        boolean finance=false;
        if(contract!=null){UUID ct=uuid(contract.toString());var c=d.one("SELECT tuition_due FROM training_contracts WHERE id=?",ct);BigDecimal paid=amount("SELECT COALESCE(SUM(amount),0) FROM financial_transactions WHERE contract_id=? AND kind='TUITION' AND status='CONFIRMED'",ct);
            BigDecimal deposits=amount("SELECT COALESCE(SUM(amount),0) FROM financial_transactions WHERE contract_id=? AND kind='DEPOSIT' AND status='CONFIRMED'",ct);
            long unresolved=d.count("SELECT COUNT(*) FROM equipment_incidents i JOIN equipment_loans l ON l.id=i.loan_id WHERE l.contract_id=? AND i.settled_at IS NULL",ct);
            BigDecimal requiredDeposit=amount("SELECT deposit_due FROM training_contracts WHERE id=?",ct);
            finance=paid.compareTo(new BigDecimal(c.get("tuitionDue").toString()))>=0&&deposits.compareTo(requiredDeposit)>=0&&unresolved==0&&(deposits.signum()==0||d.count("SELECT COUNT(*) FROM deposit_settlements WHERE contract_id=?",ct)>0);
        }
        boolean withdrawal="WITHDRAWN".equals(enrollment.get("status"));
        Map<String,Object> conditions=new LinkedHashMap<>();
        conditions.put("academic",academic);
        conditions.put("academicFailed",failed);
        conditions.put("assets",assets);
        conditions.put("finance",finance);
        conditions.put("withdrawal",withdrawal);
        conditions.put("ready",assets&&finance&&(withdrawal||academic||failed));
        if(viewer!=null&&"MANAGER".equals(viewer.getRoleCode())){
            var details=academicDetails(enrollment);
            boolean reviewReady=academicReviewReady(enrollment,details),passes=passesAcademicRequirements(details);
            conditions.put("academicDetails",details);
            conditions.put("academicEligible",reviewReady&&passes);
            conditions.put("academicFailureEligible",reviewReady&&!passes);
        }
        return conditions;
    }
    BigDecimal amount(String sql,Object...args){return d.jdbc.queryForObject(sql,BigDecimal.class,args);}
    public Map<String,Object> close(String id,Map<String,Object> p,User u,String action){
        role(u,"MANAGER");var e=d.record("closures",id,u);UUID key=uuid(id);
        if(e.get("contractId")!=null)d.one("SELECT id FROM training_contracts WHERE id=? FOR UPDATE",uuid(e.get("contractId").toString()));
        d.one("SELECT id FROM training_classes WHERE id=? FOR UPDATE",uuid(e.get("classId").toString()));d.lock("training_enrollments",key,p);
        e=d.record("closures",id,u);
        if(e.get("closedAt")!=null)throw conflict("Hồ sơ đã đóng");
        if(action.equals("withdraw")){
            if(e.get("academicCompletedAt")!=null||e.get("academicFailedAt")!=null)throw conflict("Kết quả khóa học đã được xác nhận");
            LocalDate date=date(p,"withdrawnOn",true);d.jdbc.update("UPDATE training_enrollments SET status='WITHDRAWN',withdrawn_on=?,withdrawal_reason=?,withdrawal_evidence=?,version=version+1 WHERE id=?",date,text(p,"withdrawalReason",1000,true),text(p,"withdrawalEvidence",1000,true),key);
            d.jdbc.update("UPDATE equipment_loans SET return_status='RETURN_DUE',version=version+1 WHERE student_id=? AND class_id=? AND returned_at IS NULL",e.get("studentId"),uuid(e.get("classId").toString()));
        }else if(Set.of("academic","academic-fail").contains(action)){
            boolean passed=action.equals("academic");
            if(e.get("academicCompletedAt")!=null||e.get("academicFailedAt")!=null)throw conflict("Kết quả khóa học đã được xác nhận");
            var details=academicDetails(e);
            if(!academicReviewReady(e,details))throw conflict("Cần chốt điểm danh toàn bộ lịch học và công bố đủ điểm trước khi xác nhận kết quả.");
            if(passesAcademicRequirements(details)!=passed)throw conflict(passed
                    ?"Học viên cần đạt điểm cuối kỳ trên 4 và tổng điểm trên 5."
                    :"Học viên đã đủ điều kiện hoàn thành khóa học.");
            text(p,"changeNote",1000,true);
            String outcomeColumn=passed?"academic_completed_at":"academic_failed_at";
            d.jdbc.update("UPDATE training_enrollments SET records_complete=TRUE,"+outcomeColumn+"=CURRENT_TIMESTAMP,version=version+1 WHERE id=?",key);
            Object contract=e.get("contractId");
            int due=d.jdbc.update("""
                    UPDATE equipment_loans SET return_status='RETURN_DUE',version=version+1
                    WHERE student_id=? AND returned_at IS NULL AND (contract_id=? OR (contract_id IS NULL AND class_id=?))
                    """,e.get("studentId"),contract==null?null:uuid(contract.toString()),uuid(e.get("classId").toString()));
            notify(((Number)e.get("studentId")).longValue(),passed?"Đã hoàn thành khóa học":"Kết quả chưa đạt điều kiện hoàn thành khóa học",
                    (passed?"Bạn đã được xác nhận hoàn thành lớp ":"Bạn chưa đủ điều kiện hoàn thành lớp ")+e.get("className")+"."
                            +(due>0?" Vui lòng liên hệ bộ phận thiết bị để trả thiết bị đã mượn.":""),
                    due>0?"StudentAssets":"StudentResults",null,u);
            // Only a passed course earns a certificate; failed learners never get one.
            UUID certificate=passed?TrainingCertificates.issue(d,key,details):null;
            if(certificate!=null)notify(((Number)e.get("studentId")).longValue(),"Bạn đã được cấp chứng chỉ",
                    "Chứng chỉ hoàn thành khóa học của lớp "+e.get("className")+" đã được cấp. Bạn có thể xem, in hoặc lưu PDF trong mục Chứng chỉ.",
                    TrainingCertificates.SCREEN,certificate.toString(),u);
        }else{
            if(!Boolean.TRUE.equals(closureConditions(e,null).get("ready")))throw conflict("Chưa đủ xác nhận học tập, thiết bị và tài chính để đóng hồ sơ");
            boolean withdrawn="WITHDRAWN".equals(e.get("status"));
            String outcome=withdrawn?"WITHDRAWN":e.get("academicFailedAt")!=null?"FAILED":"COMPLETED";
            d.jdbc.update("UPDATE training_enrollments SET status=?,closure_outcome=?,closed_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=?",withdrawn?"WITHDRAWN":"COMPLETED",outcome,key);
            if(e.get("contractId")!=null)d.jdbc.update("UPDATE training_contracts SET status=?,version=version+1 WHERE id=?",withdrawn?"CANCELLED":"COMPLETED",uuid(e.get("contractId").toString()));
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
