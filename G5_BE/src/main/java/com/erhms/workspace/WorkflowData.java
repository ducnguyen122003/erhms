package com.erhms.workspace;

import com.erhms.user.entity.User;
import com.erhms.user.StudentCode;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;

/** All table names and SQL fragments are application constants; request values are bound parameters. */
@Component
public class WorkflowData {
    static final String GRADEBOOK_GRADE_ORDER="""
            ORDER BY g.published_at DESC NULLS LAST,
                CASE WHEN g.published_at IS NULL AND g.score IS NULL THEN 1 ELSE 0 END,g.id DESC
            """;
    static final String ASSET_HAS_OPEN_LOAN="""
            EXISTS (SELECT 1 FROM equipment_loans l WHERE l.asset_id=a.id AND l.returned_at IS NULL)
            """;
    static final String AVAILABLE_ASSET="a.status='AVAILABLE' AND NOT "+ASSET_HAS_OPEN_LOAN;
    static final String EQUIPMENT_REQUEST_HOLDS_STOCK="r.status IN ('PREPARING','READY')";
    static final String REMAINING_EQUIPMENT_REQUEST_QUANTITY="""
            GREATEST(0,r.quantity-(SELECT COUNT(*) FROM equipment_loans l WHERE l.request_id=r.id))
            """;
    private static final ZoneId CLASS_ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    final JdbcTemplate jdbc;
    public WorkflowData(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    public List<Map<String,Object>> rows(String sql,Object...args) {
        return jdbc.query(sql,(rs,n)->{
            Map<String,Object> row=new LinkedHashMap<>();var meta=rs.getMetaData();
            for(int i=1;i<=meta.getColumnCount();i++) {
                String label=meta.getColumnLabel(i).toLowerCase(Locale.ROOT);StringBuilder key=new StringBuilder();boolean upper=false;
                for(char ch:label.toCharArray()){if(ch=='_'){upper=true;continue;}key.append(upper?Character.toUpperCase(ch):ch);upper=false;}
                Object value=rs.getObject(i);
                if(value instanceof Timestamp stamp)value=stamp.toInstant().toString();
                else if(value instanceof OffsetDateTime date)value=date.toInstant().toString();
                else if(value instanceof java.sql.Date date)value=date.toLocalDate().toString();
                else if(value instanceof java.sql.Time time)value=time.toLocalTime().toString();
                else if(value instanceof UUID uuid)value=uuid.toString();
                if(label.equals("weekdays")&&value instanceof String days)value=days.isBlank()?List.of():Arrays.stream(days.split(",")).map(Integer::valueOf).toList();
                row.put(key.toString(),value);
            }
            for(String label:List.of("profession","category","location","groupName","room","bankName")){
                Object currentLabel=row.remove(label+"Label");if(currentLabel!=null)row.put(label,currentLabel);
            }return row;
        },args);
    }
    public Map<String,Object> one(String sql,Object...args){var found=rows(sql,args);if(found.isEmpty())throw missing();return found.get(0);}
    public long count(String sql,Object...args){return jdbc.queryForObject(sql,Long.class,args);}
    public static WorkflowException missing(){return new WorkflowException(HttpStatus.NOT_FOUND,"NOT_FOUND","Không tìm thấy dữ liệu trong phạm vi được giao",Map.of());}
    public static WorkflowException conflict(String message){return new WorkflowException(HttpStatus.CONFLICT,"CONFLICT",message,Map.of());}
    public static WorkflowException invalid(String field,String message){return new WorkflowException(HttpStatus.BAD_REQUEST,"VALIDATION",message,Map.of(field,message));}
    public static UUID uuid(String value){try{return UUID.fromString(value);}catch(Exception e){throw invalid("id","Mã bản ghi không hợp lệ");}}
    public static UUID uuid(Map<String,Object> values,String key){return uuid(text(values,key,100,true));}
    public static String text(Map<String,Object> values,String key,int max,boolean required){
        Object raw=values.get(key);if(raw!=null && !(raw instanceof String))throw invalid(key,"Thông tin phải là văn bản");
        String value=raw==null?"":((String)raw).strip();if(required&&value.isEmpty())throw invalid(key,"Vui lòng nhập thông tin bắt buộc");
        if(value.length()>max)throw invalid(key,"Thông tin vượt quá "+max+" ký tự");return value;
    }
    public static long number(Map<String,Object> values,String key,long min,long max){
        try{long result=new BigDecimal(String.valueOf(values.get(key))).longValueExact();if(result<min||result>max)throw new ArithmeticException();return result;}
        catch(Exception e){throw invalid(key,"Nhập số nguyên từ "+min+" đến "+max);}
    }
    public static BigDecimal money(Map<String,Object> values,String key){
        try{BigDecimal value=new BigDecimal(String.valueOf(values.get(key)));if(value.signum()<0||value.scale()>2||value.compareTo(new BigDecimal("9999999999999999.99"))>0)throw new ArithmeticException();return value;}
        catch(Exception e){throw invalid(key,"Nhập số tiền hợp lệ, không âm, tối đa 2 chữ số thập phân");}
    }
    public static LocalDate date(Map<String,Object> values,String key,boolean required){String raw=text(values,key,40,required);try{return raw.isEmpty()?null:LocalDate.parse(raw);}catch(Exception e){throw invalid(key,"Ngày không hợp lệ");}}
    public static OffsetDateTime instant(Map<String,Object> values,String key,boolean required){String raw=text(values,key,60,required);try{return raw.isEmpty()?null:OffsetDateTime.parse(raw);}catch(Exception e){throw invalid(key,"Thời gian cần có múi giờ hợp lệ");}}
    public static String choice(Map<String,Object> values,String key,String...allowed){String value=text(values,key,80,true);if(!Arrays.asList(allowed).contains(value))throw invalid(key,"Lựa chọn không hợp lệ");return value;}
    public static boolean flag(Map<String,Object> values,String key){Object value=values.get(key);if(!(value instanceof Boolean))throw invalid(key,"Lựa chọn không hợp lệ");return (boolean)value;}
    public static List<Map<String,Object>> items(Map<String,Object> values,String key){return items(values,key,500);}
    @SuppressWarnings("unchecked") static List<Map<String,Object>> items(Map<String,Object> values,String key,int limit){
        Object raw=values.get(key);if(!(raw instanceof List<?> list)||list.size()>limit)throw invalid(key,"Danh sách không hợp lệ (tối đa "+limit+" mục)");
        for(Object item:list)if(!(item instanceof Map<?,?>))throw invalid(key,"Danh sách không hợp lệ");return (List<Map<String,Object>>)raw;
    }
    public void lock(String table,Object id,Map<String,Object> input){
        String pk=table.equals("student_profiles")?"user_id":table.equals("payment_instructions")?"contract_id":"id";
        var found=rows("SELECT version FROM "+table+" WHERE "+pk+"=? FOR UPDATE",id);if(found.isEmpty())throw missing();
        if(number(input,"version",0,Long.MAX_VALUE)!=((Number)found.get(0).get("version")).longValue())throw conflict("Dữ liệu vừa được cập nhật. Hãy tải lại trước khi lưu.");
    }
    public static void role(User user,String...allowed){if(!Arrays.asList(allowed).contains(user.getRoleCode()))throw new AccessDeniedException("Bạn chỉ được xem, không có quyền thực hiện thao tác này");}
    public static String courseScope(User u,String alias){return switch(u.getRoleCode()){
        case "ADMIN"->"1=1";
        case "MANAGER"->"("+alias+".fixed_catalog=TRUE OR "+alias+".manager_id="+u.id+")";
        case "LECTURER"->"EXISTS(SELECT 1 FROM training_classes scope_cl WHERE scope_cl.course_id="+alias+".id AND scope_cl.lecturer_id="+u.id+")";
        case "HR"->alias+".status IN ('OPEN','ACTIVE')";
        default->"1=0";};}
    public static String classScope(User u,String alias){return switch(u.getRoleCode()){
        case "ADMIN"->"1=1";
        case "MANAGER"->"("+alias+".manager_id="+u.id+" OR ("+alias+".manager_id IS NULL AND EXISTS(SELECT 1 FROM training_courses scope_co WHERE scope_co.id="+alias+".course_id AND scope_co.fixed_catalog=FALSE AND scope_co.manager_id="+u.id+")))";
        case "LECTURER"->alias+".lecturer_id="+u.id;
        case "STUDENT"->"EXISTS(SELECT 1 FROM training_enrollments scope_e WHERE scope_e.class_id="+alias+".id AND scope_e.student_id="+u.id+")";
        default->"1=0";};}
    private static String sharedClassPlan(String alias){
        return alias+".plan_fixed=TRUE AND "+alias+".course_id IN ("+FixedCourseCatalog.ID_SQL+")";
    }
    public static String classScheduleScope(User u,String alias){
        String scope=classScope(u,alias);
        return u.hasRole("MANAGER")?"("+scope+" OR ("+sharedClassPlan(alias)+"))":scope;
    }
    public static String learnerClassScope(User u,String classAlias,String studentId,String contractId){
        String scope=classScope(u,classAlias);
        if(!u.hasRole("MANAGER"))return scope;

        // Sharing a schedule must not share contracts, learner records or attendance.
        return "(CASE WHEN "+sharedClassPlan(classAlias)+" THEN ("
                +"EXISTS(SELECT 1 FROM training_contracts learner_contract WHERE learner_contract.id="+contractId+" AND learner_contract.manager_id="+u.id+")"
                +" OR ("+contractId+" IS NULL AND EXISTS(SELECT 1 FROM student_profiles learner_profile WHERE learner_profile.user_id="+studentId+" AND learner_profile.manager_id="+u.id+")))"
                +" ELSE "+scope+" END)";
    }
    public static String contractScope(User u,String alias){return switch(u.getRoleCode()){
        case "HR"->alias+".handed_over_at IS NOT NULL AND EXISTS(SELECT 1 FROM consultation_followups scope_f WHERE scope_f.consultation_id="+alias+".consultation_id AND scope_f.assigned_to="+u.id+")";
        case "ACCOUNTANT"->"("+alias+".accountant_id="+u.id+" OR "+alias+".accountant_id IS NULL) AND "+alias+".handed_over_at IS NOT NULL";
        case "MANAGER"->alias+".manager_id="+u.id;
        case "STUDENT"->alias+".student_id="+u.id;
        default->"1=0";};}
    public static String classStatusSql(String alias,LocalDate today){
        // Compare instants against the end of the local calendar day to include today's first session.
        var midnight=today.plusDays(1).atStartOfDay(CLASS_ZONE);
        String nextDay="TIMESTAMP WITH TIME ZONE '"+midnight.toLocalDate()+" 00:00:00"+midnight.getOffset()+"'";
        return "CASE WHEN "+alias+".status='PLANNED' AND COALESCE("+
                "(SELECT MIN(first_session.starts_at) FROM training_sessions first_session WHERE first_session.class_id="+alias+".id)<"+nextDay+
                ", "+alias+".starts_on<=DATE '"+today+"') THEN 'ACTIVE' ELSE "+alias+".status END";
    }

    public String base(String resource,User u){
        long uid=u.id;
        return switch(resource){
            case "admissions"->"SELECT r.*,COALESCE(f.status,'NEW') AS status,"+AdmissionProfiles.DOCUMENT_STATUS_SQL+" AS document_status,f.assigned_to,COALESCE(f.version,0) AS version,f.channel,f.notes,f.appointment_at,f.document_due_on,f.discontinuation_reason,f.scan_file_id,f.profile_submitted_at,f.forwarded_at,f.forwarded_by,(SELECT forward_actor.full_name FROM m_user forward_actor WHERE forward_actor.user_id=f.forwarded_by) AS forwarded_by_name,f.profile_created_at,f.profile_student_id,CASE WHEN w.id IS NOT NULL THEN CONCAT('file:',w.id,':',w.filename) END AS profile_evidence FROM consultation_registrations r LEFT JOIN consultation_followups f ON f.consultation_id=r.id LEFT JOIN workflow_files w ON w.id=f.scan_file_id WHERE r.intake_source='ADMISSION' AND (f.assigned_to IS NULL OR f.assigned_to="+uid+")";
            case "students"->"SELECT u.user_id AS id,"+StudentCode.sql("u.user_id")+" AS student_code,u.full_name AS name,u.full_name,u.email,u.phone,p.date_of_birth,p.identity_number,p.address,p.emergency_name,p.emergency_phone,COALESCE(p.version,0) AS version,COALESCE((SELECT en.status FROM training_enrollments en JOIN training_classes sc ON sc.id=en.class_id WHERE en.student_id=u.user_id AND "+learnerClassScope(u,"sc","en.student_id","en.contract_id")+" ORDER BY en.created_at DESC FETCH FIRST 1 ROW ONLY),'PENDING') AS status FROM m_user u LEFT JOIN student_profiles p ON p.user_id=u.user_id WHERE u.role_id=3 AND "+(u.getRoleCode().equals("STUDENT")?"u.user_id="+uid:"(p.manager_id="+uid+" OR EXISTS(SELECT 1 FROM training_contracts scope_c WHERE scope_c.student_id=u.user_id AND scope_c.manager_id="+uid+" AND scope_c.handed_over_at IS NOT NULL) OR EXISTS(SELECT 1 FROM training_enrollments scope_e JOIN training_classes scope_cl ON scope_cl.id=scope_e.class_id WHERE scope_e.student_id=u.user_id AND "+learnerClassScope(u,"scope_cl","scope_e.student_id","scope_e.contract_id")+"))");
            case "courses"->"SELECT c.*,(SELECT p.name FROM m_profession p WHERE p.id=c.profession_id) AS profession_label,(SELECT m.full_name FROM m_user m WHERE m.user_id=c.manager_id) AS manager_name FROM training_courses c WHERE "+courseScope(u,"c");
            case "classes"->"""
                    SELECT cl.id,cl.code,cl.name,cl.lecturer_id,cl.starts_on,cl.ends_on,cl.total_sessions,cl.course_id,
                           cl.manager_id,cl.capacity,cl.version,cl.plan_year,cl.weekdays,cl.start_time,cl.end_time,
                           cl.classroom_id,cl.plan_fixed,
                    """+classStatusSql("cl",LocalDate.now(CLASS_ZONE))+" AS status,co.name AS course_name,co.code AS course_code,lect.full_name AS lecturer_name,plan_manager.full_name AS manager_name,room.name AS classroom_name,(SELECT COUNT(*) FROM training_sessions session WHERE session.class_id=cl.id) AS session_count,"+AdminClassPlanningService.occupiedSlotsSql("cl")+" AS reserved_count,GREATEST(0,cl.capacity-"+AdminClassPlanningService.occupiedSlotsSql("cl")+") AS remaining_slots,(SELECT COUNT(*) FROM training_enrollments e WHERE e.class_id=cl.id AND e.status IN ('ACTIVE','PENDING')) AS student_count FROM training_classes cl LEFT JOIN training_courses co ON co.id=cl.course_id LEFT JOIN m_user lect ON lect.user_id=cl.lecturer_id LEFT JOIN m_user plan_manager ON plan_manager.user_id=cl.manager_id LEFT JOIN m_classroom room ON room.id=cl.classroom_id WHERE "+classScheduleScope(u,"cl");
            case "assignments","closures"->"SELECT e.*,"+StudentCode.sql("e.student_id")+" AS student_code,u.full_name AS student_name,cl.code AS class_code,cl.name AS class_name,co.name AS course_name,ct.code AS contract_code,"+(resource.equals("assignments")?"e.assignment_status":"CASE WHEN e.academic_failed_at IS NOT NULL THEN 'FAILED' ELSE COALESCE(e.closure_outcome,e.status) END")+" AS state FROM training_enrollments e JOIN training_classes cl ON cl.id=e.class_id JOIN m_user u ON u.user_id=e.student_id LEFT JOIN training_courses co ON co.id=cl.course_id LEFT JOIN training_contracts ct ON ct.id=e.contract_id WHERE "+(List.of("ACCOUNTANT","IT_SUPPORT").contains(u.getRoleCode())?"ct.handed_over_at IS NOT NULL"+(u.getRoleCode().equals("ACCOUNTANT")?" AND "+contractScope(u,"ct"):""):learnerClassScope(u,"cl","e.student_id","e.contract_id"));
            case "sessions"->"SELECT s.*,(SELECT m.name FROM m_classroom m WHERE m.id=s.classroom_id) AS room_label,cl.code AS class_code,cl.name AS class_name,cl.plan_year,cl.plan_fixed,cl.lecturer_id,l.full_name AS lecturer_name FROM training_sessions s JOIN training_classes cl ON cl.id=s.class_id LEFT JOIN m_user l ON l.user_id=cl.lecturer_id WHERE "+classScheduleScope(u,"cl");
            case "grades"->"SELECT g.*,e.student_id,e.class_id,"+StudentCode.sql("e.student_id")+" AS student_code,u.full_name AS student_name,cl.code AS class_code FROM training_grades g JOIN training_enrollments e ON e.id=g.enrollment_id JOIN training_classes cl ON cl.id=e.class_id JOIN m_user u ON u.user_id=e.student_id WHERE "+(u.getRoleCode().equals("STUDENT")?"e.student_id="+uid+" AND g.score IS NOT NULL AND g.published_at IS NOT NULL":learnerClassScope(u,"cl","e.student_id","e.contract_id"));
            case "student-attendance"->"SELECT a.*,s.title,s.starts_at,cl.code AS class_code FROM training_attendance a JOIN training_sessions s ON s.id=a.session_id JOIN training_classes cl ON cl.id=s.class_id WHERE a.student_id="+uid;
            case "contracts","tuition","deposits"->"SELECT c.*,planned_class.code AS class_code,planned_class.name AS class_name,planned_class.starts_on AS class_starts_on,planned_class.ends_on AS class_ends_on,planned_class.plan_fixed AS class_plan_fixed,planned_class.plan_year AS class_plan_year,(SELECT teacher.full_name FROM m_user teacher WHERE teacher.user_id=planned_class.lecturer_id) AS class_lecturer_name,"+StudentCode.sql("c.student_id")+" AS student_code,u.full_name AS account_student_name,COALESCE(c.applicant_name,u.full_name) AS student_name,COALESCE(c.registered_course_name,co.name) AS course_name,COALESCE(c.registered_duration_months,co.duration_months) AS duration_months,(SELECT r.enrollment_course FROM consultation_registrations r WHERE r.id=c.consultation_id) AS enrollment_course,"+
                    "COALESCE((SELECT SUM(t.amount) FROM financial_transactions t WHERE t.contract_id=c.id AND t.kind='TUITION' AND t.status='CONFIRMED'),0) AS tuition_paid,"+
                    "COALESCE((SELECT SUM(t.amount) FROM financial_transactions t WHERE t.contract_id=c.id AND t.kind='DEPOSIT' AND t.status='CONFIRMED'),0) AS deposit_paid,"+
                    "COALESCE((SELECT SUM(t.amount) FROM financial_transactions t WHERE t.contract_id=c.id AND t.kind='REFUND' AND t.status='CONFIRMED'),0) AS refund_paid "+
                    (resource.equals("contracts")&&u.getRoleCode().equals("MANAGER")
                            ?", (SELECT COALESCE(f.forwarded_by,f.assigned_to) FROM consultation_followups f WHERE f.consultation_id=c.consultation_id) AS default_admissions_id ":"")+
                    (resource.equals("deposits")?"""
                            , CASE WHEN EXISTS (SELECT 1 FROM deposit_settlements s WHERE s.contract_id=c.id)
                                      OR EXISTS (SELECT 1 FROM financial_transactions t WHERE t.contract_id=c.id AND t.kind='REFUND' AND t.status='CONFIRMED') THEN 'SETTLED'
                                   WHEN EXISTS (SELECT 1 FROM student_deposit_refund_preferences p WHERE p.contract_id=c.id)
                                      OR EXISTS (SELECT 1 FROM deposit_refund_requests r WHERE r.contract_id=c.id AND (r.recipient_name IS NOT NULL OR r.refund_amount=0)) THEN 'PENDING'
                                   WHEN EXISTS (SELECT 1 FROM financial_transactions t WHERE t.contract_id=c.id AND t.kind='DEPOSIT' AND t.status='CONFIRMED' AND t.amount>0)
                                   THEN CASE WHEN NOT EXISTS (SELECT 1 FROM deposit_refund_requests r WHERE r.contract_id=c.id)
                                             AND (SELECT COALESCE(SUM(i.approved_amount),0) FROM equipment_incidents i
                                                  JOIN equipment_loans l ON l.id=i.loan_id WHERE l.contract_id=c.id
                                                    AND i.settled_at IS NULL AND i.replacement_payment_required=FALSE)
                                                 = (SELECT SUM(t.amount) FROM financial_transactions t WHERE t.contract_id=c.id AND t.kind='DEPOSIT' AND t.status='CONFIRMED')
                                             THEN 'PENDING' ELSE 'WAIT_STUDENT' END END AS refund_stage
                            """:"")+
                    "FROM training_contracts c LEFT JOIN m_user u ON u.user_id=c.student_id LEFT JOIN training_courses co ON co.id=c.course_id LEFT JOIN training_classes planned_class ON planned_class.id=c.class_id WHERE "+contractScope(u,"c");
            case "payments"->"SELECT t.id,t.contract_id,t.kind,t.amount,t.status,t.created_at,t.payer_name,t.bank_name,t.memo,t.evidence,t.confirmed_by,t.confirmed_at,t.version,t.incident_id,t.bank_id,t.bank_reference AS raw_bank_reference,"+
                    "COALESCE(t.bank_reference,(SELECT s.statement_bank_reference FROM student_payment_submissions s WHERE s.deposit_transaction_id=t.id AND s.status='CONFIRMED')) AS bank_reference,"+
                    "(SELECT m.name FROM m_bank m WHERE m.id=t.bank_id) AS bank_name_label,c.code AS contract_code,c.student_id,c.tuition_due,c.deposit_due,c.status AS contract_status,"+StudentCode.sql("c.student_id")+" AS student_code,u.full_name AS student_name FROM financial_transactions t JOIN training_contracts c ON c.id=t.contract_id JOIN m_user u ON u.user_id=c.student_id WHERE "+contractScope(u,"c");
            case "requests"->"SELECT r.*,CASE WHEN "+EquipmentReplacement.PENDING_ASSESSMENT+" THEN TRUE ELSE FALSE END AS damage_assessment_pending,"+
                    "CASE WHEN "+EquipmentReplacement.PENDING_PAYMENT+" THEN TRUE ELSE FALSE END AS compensation_payment_pending,"+
                    "(SELECT m.name FROM m_equipment_group m WHERE m.id=r.equipment_group_id) AS group_name_label,cl.code AS class_code,u.full_name AS lecturer_name,"+StudentCode.sql("r.student_id")+" AS student_code,s.full_name AS student_name FROM equipment_requests r LEFT JOIN training_classes cl ON cl.id=r.class_id JOIN m_user u ON u.user_id=r.requested_by LEFT JOIN m_user s ON s.user_id=r.student_id WHERE "+(u.getRoleCode().equals("LECTURER")?"r.requested_by="+uid+" AND "+classScope(u,"cl"):"1=1");
            case "assets"->"SELECT a.*,(SELECT m.name FROM m_equipment_group m WHERE m.id=a.equipment_group_id) AS category_label,(SELECT m.name FROM m_storage_location m WHERE m.id=a.storage_location_id) AS location_label FROM equipment_assets a WHERE 1=1";
            case "loans"->"SELECT l.*,a.code AS asset_code,a.name AS asset_name,"+StudentCode.sql("l.student_id")+" AS student_code,u.full_name AS student_name,cl.code AS class_code,c.code AS contract_code FROM equipment_loans l JOIN equipment_assets a ON a.id=l.asset_id JOIN m_user u ON u.user_id=l.student_id LEFT JOIN training_classes cl ON cl.id=l.class_id LEFT JOIN training_contracts c ON c.id=l.contract_id WHERE "+switch(u.getRoleCode()){
                case "STUDENT"->"l.student_id="+uid;case "MANAGER"->"("+learnerClassScope(u,"cl","l.student_id","l.contract_id")+" OR c.manager_id="+uid+")";case "ACCOUNTANT"->contractScope(u,"c");default->"1=1";};
            case "recovery-loans"->"SELECT loan.* FROM ("+base("loans",u)+") loan WHERE NOT EXISTS "
                    +"(SELECT 1 FROM equipment_incidents i WHERE i.loan_id=loan.id)";
            case "incidents"->"SELECT i.*,a.code AS asset_code,a.name AS asset_name,l.student_id,l.contract_id,l.return_outcome,"+StudentCode.sql("l.student_id")+" AS student_code,u.full_name AS student_name,c.code AS contract_code FROM equipment_incidents i JOIN equipment_assets a ON a.id=i.asset_id LEFT JOIN equipment_loans l ON l.id=i.loan_id LEFT JOIN m_user u ON u.user_id=l.student_id LEFT JOIN training_contracts c ON c.id=l.contract_id WHERE "+(u.getRoleCode().equals("ACCOUNTANT")?contractScope(u,"c"):"1=1");
            case "notifications"->"SELECT n.*,CASE WHEN n.read_at IS NULL THEN 'UNREAD' ELSE 'READ' END AS status,s.full_name AS sender_name FROM user_notifications n LEFT JOIN m_user s ON s.user_id=n.sender_id WHERE n.recipient_id="+uid+" AND n.scheduled_at<=CURRENT_TIMESTAMP";
            default->throw missing();
        };
    }
    public Map<String,Object> record(String resource,String id,User u){
        Object key=resource.equals("students")?numericId(id):uuid(id);
        return one("SELECT scoped.* FROM ("+base(resource,u)+") scoped WHERE scoped.id=?",key);
    }
    public static long numericId(String id){try{long n=Long.parseLong(id);if(n<=0)throw new NumberFormatException();return n;}catch(Exception e){throw invalid("id","Mã tài khoản không hợp lệ");}}
    public List<Map<String,Object>> page(String resource,User u,String q,String status,int page){
        String sql=filtered(resource,u,q,status);List<Object> args=filters(q,status);args.add(25);args.add(page*25);
        String order=switch(resource){
            case "admissions"->"created_date DESC, id";
            case "notifications"->"scheduled_at DESC, id";
            case "requests"->"created_at DESC, id";
            case "recovery-loans"->"received_at DESC NULLS LAST, id";
            case "deposits"->"CASE WHEN refund_stage='PENDING' THEN 0 ELSE 1 END, created_at DESC, id";
            default->"id";
        };
        return rows(sql+" ORDER BY "+order+" LIMIT ? OFFSET ?",args.toArray());
    }
    public long total(String resource,User u,String q,String status){return count("SELECT COUNT(*) FROM ("+filtered(resource,u,q,status)+") results",filters(q,status).toArray());}
    Map<String,Object> trainingContracts(User actor,String q,String status,int page,boolean active) {
        if(active&&status.isEmpty())status="ACTIVE";
        String statuses=active?"('ACTIVE','COMPLETED')":status.equals("CANCELLED")?"('CANCELLED')":"('DRAFT','SENT_FOR_SIGNATURE','SIGNATURE_REVIEW','SIGNED')";
        String sql=filtered("contracts",actor,q,status)+" AND status IN "+statuses;
        var args=filters(q,status);
        long total=count("SELECT COUNT(*) FROM ("+sql+") results",args.toArray());
        args.add(25);args.add(page*25);
        var items=rows(sql+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?",args.toArray());
        return Map.of("resource","contracts","items",items,"total",total,"page",page,"totalPages",(total+24)/25);
    }
    public List<Map<String,Object>> statistics(String resource,User user,String q,String status){
        if(resource.equals("assets"))return equipmentStatistics(user,q,status);
        if(resource.equals("deposits"))return List.of(
                Map.of("label","Tổng hợp đồng","value",total(resource,user,q,status)),
                Map.of("label","Chờ học viên gửi thông tin","value",depositStageCount(user,q,status,"WAIT_STUDENT")),
                Map.of("label","Chờ quyết toán","value",depositStageCount(user,q,status,"PENDING")),
                Map.of("label","Đã quyết toán","value",depositStageCount(user,q,status,"SETTLED")));
        String state=switch(resource){case "closures","assignments"->"state";case "loans","recovery-loans"->"return_status";case "grades"->"CASE WHEN published_at IS NULL THEN 'PENDING' ELSE 'CONFIRMED' END";case "sessions"->"CASE WHEN attendance_finalized=TRUE THEN 'COMPLETED' ELSE 'PLANNED' END";default->"status";};
        var groups=rows("SELECT "+state+" AS metric_state,COUNT(*) AS count FROM ("+filtered(resource,user,q,status)+") metrics GROUP BY "+state,filters(q,status).toArray());
        long total=0,pending=0,active=0,closed=0;
        for(var group:groups){long n=((Number)group.get("count")).longValue();String code=Objects.toString(group.get("metricState"),"");total+=n;
            if(Set.of("NEW","DRAFT","SENT_FOR_SIGNATURE","SIGNATURE_REVIEW","PENDING","PLANNED","PREPARING","READY","MISMATCH","RETURN_DUE","UNREAD","IN_PROGRESS","APPOINTMENT").contains(code))pending+=n;
            else if(Set.of("COMPLETED","FAILED","WITHDRAWN","RETURNED","RESOLVED","RETIRED","CLOSED","REJECTED","CANCELLED").contains(code))closed+=n;else active+=n;
        }
        return List.of(Map.of("label","Tổng bản ghi","value",total),Map.of("label","Chờ xử lý","value",pending),Map.of("label","Đang hoạt động / đã xác nhận","value",active),Map.of("label","Đã kết thúc","value",closed));
    }
    private long depositStageCount(User user,String q,String filter,String stage){
        return filter.isEmpty()||filter.equals(stage)?total("deposits",user,q,stage):0;
    }
    private List<Map<String,Object>> equipmentStatistics(User user,String q,String status){
        // Holds are for quantities of a type. A filter can use matching stock up to that type's free balance.
        var groups=rows("""
                SELECT scoped_stock.*,COALESCE(warehouse.available,scoped_stock.available) AS warehouse_available,
                       COALESCE(holds.reserved,0) AS reserved
                FROM (
                    SELECT equipment_group_id,%s AS total,
                           COUNT(CASE WHEN status='AVAILABLE' THEN 1 END) AS available,
                           COUNT(CASE WHEN status='MAINTENANCE' THEN 1 END) AS maintenance,
                           COUNT(CASE WHEN status='ASSIGNED' THEN 1 END) AS delivered
                    FROM (
                        SELECT a.equipment_group_id,CASE WHEN %s THEN 'ASSIGNED' ELSE a.status END AS status
                        FROM (%s) a
                    ) scoped_assets GROUP BY equipment_group_id
                ) scoped_stock
                LEFT JOIN (
                    SELECT a.equipment_group_id,COUNT(*) AS available
                    FROM equipment_assets a
                    WHERE a.equipment_group_id IS NOT NULL AND %s GROUP BY a.equipment_group_id
                ) warehouse ON warehouse.equipment_group_id=scoped_stock.equipment_group_id
                LEFT JOIN (
                    SELECT r.equipment_group_id,SUM(%s) AS reserved
                    FROM equipment_requests r
                    WHERE r.equipment_group_id IS NOT NULL AND %s GROUP BY r.equipment_group_id
                ) holds ON holds.equipment_group_id=scoped_stock.equipment_group_id
                """.formatted(status.equals("RETIRED")?"COUNT(*)":"COUNT(CASE WHEN status<>'RETIRED' THEN 1 END)",
                ASSET_HAS_OPEN_LOAN,filtered("assets",user,q,status),AVAILABLE_ASSET,
                REMAINING_EQUIPMENT_REQUEST_QUANTITY,EQUIPMENT_REQUEST_HOLDS_STOCK),filters(q,status).toArray());
        long total=0,ready=0,pending=0,delivered=0;
        for(var group:groups){
            long available=((Number)group.get("available")).longValue();
            long freeStock=((Number)group.get("warehouseAvailable")).longValue()-((Number)group.get("reserved")).longValue();
            long readyInScope=Math.min(available,Math.max(0,freeStock));
            total+=((Number)group.get("total")).longValue();
            ready+=readyInScope;
            pending+=available-readyInScope+((Number)group.get("maintenance")).longValue();
            delivered+=((Number)group.get("delivered")).longValue();
        }
        return List.of(Map.of("label","Tổng số lượng","value",total),
                Map.of("label","Sẵn sàng bàn giao","value",ready),
                Map.of("label","Pending","value",pending),
                Map.of("label","Đã bàn giao","value",delivered));
    }
    private List<Object> filters(String q,String status){var args=new ArrayList<Object>();if(!q.isEmpty())args.add("%"+q.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");if(!status.isEmpty())args.add(status);return args;}
    private String filtered(String resource,User u,String q,String status){
        String searchable=switch(resource){case "admissions"->"COALESCE(full_name,'')||' '||COALESCE(phone,'')||' '||COALESCE(email,'')";case "students"->"COALESCE(student_code,'')||' '||COALESCE(full_name,'')||' '||COALESCE(email,'')";case "contracts","tuition","deposits"->"COALESCE(student_code,'')||' '||COALESCE(code,'')||' '||COALESCE(student_name,'')||' '||COALESCE(student_email,'')";case "assignments","closures","payments","grades"->"COALESCE(student_code,'')||' '||COALESCE(student_name,'')||' '||COALESCE(CAST(id AS VARCHAR),'')";case "notifications","sessions","requests","student-attendance"->"COALESCE(title,'')";
            case "loans","recovery-loans"->"COALESCE(asset_code,'')||' '||COALESCE(asset_name,'')||' '||COALESCE(student_code,'')||' '||COALESCE(student_name,'')||' '||CAST(id AS VARCHAR)";
            case "incidents"->"COALESCE(description,'')||' '||COALESCE(asset_code,'')||' '||COALESCE(student_code,'')||' '||COALESCE(student_name,'')";
            default->"COALESCE(name,'')||' '||COALESCE(code,'')";};
        boolean outcomeFilter=Set.of("LOST_EQUIPMENT","DAMAGED_EQUIPMENT").contains(status);
        String statusKey=switch(resource){
            case "closures","assignments"->"state";
            case "recovery-loans"->"return_status";
            case "deposits"->Set.of("PENDING","WAIT_STUDENT","SETTLED").contains(status)?"refund_stage":"status";
            case "loans"->outcomeFilter?"return_outcome":"return_status";
            case "incidents"->outcomeFilter?"return_outcome":"status";
            case "grades"->null;
            default->"status";
        };
        if(resource.equals("admissions")&&Set.of("DOCUMENTS_COMPLETE","DOCUMENTS_INCOMPLETE").contains(status))statusKey="document_status";
        if(!status.isEmpty()&&statusKey==null)throw invalid("status","Bộ lọc không được hỗ trợ");
        return "SELECT scoped.* FROM ("+base(resource,u)+") scoped WHERE 1=1"+(!q.isEmpty()?" AND LOWER("+searchable+") LIKE ? ESCAPE '!'":"")+(!status.isEmpty()?" AND "+statusKey+"=?":"");
    }
    public void requireClassStudent(UUID classId,long studentId){if(count("SELECT COUNT(*) FROM training_enrollments WHERE class_id=? AND student_id=? AND status IN ('ACTIVE','PENDING')",classId,studentId)==0)throw invalid("studentId","Học viên không thuộc lớp này");}
    public void requireRoleId(long id,int role){if(count("SELECT COUNT(*) FROM m_user WHERE user_id=? AND role_id=? AND account_enabled=TRUE AND account_locked=FALSE",id,role)==0)throw invalid("userId","Tài khoản không có vai trò phù hợp hoặc đã bị khóa");}
}
