package com.erhms.workspace;

import com.erhms.user.validation.GmailAddress;
import com.erhms.admin.service.ScreenPermissionsService;
import com.erhms.role.DashboardRole;
import com.erhms.role.entity.Role;
import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.StudentCode;
import com.erhms.user.onboarding.StudentAccountMailer;
import com.erhms.user.repository.UserRepository;
import com.erhms.user.service.CurrentUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.erhms.workspace.WorkflowData.*;

@Service
public class StudentAccountsService {
    private static final String SCREEN = "ListStudentAccount";
    private static final String ADMISSION_DETAIL = "ListAdmissionApplicationDetail";
    private static final String ADMISSION_CONSULTATION = "AdmissionConsultation";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%".toCharArray();
    private static final String QUEUE_SEARCH = " AND LOWER(r.full_name||' '||COALESCE(r.email,'')||' '||r.phone||' '||r.program_name||' '||COALESCE(r.enrollment_course,'')) LIKE ? ESCAPE '!'";
    private static final String READY_FOR_ACCOUNT = "(f.status IN ('PROFILE_PENDING','PROFILE_CREATED') OR (r.intake_source='EXCEL' AND f.status='CONTACTED'))";
    private static final String QUEUE = """
            FROM consultation_registrations r
            JOIN consultation_followups f ON f.consultation_id=r.id
            WHERE (r.intake_source='EXCEL' OR f.forwarded_at IS NOT NULL) AND (f.status='CONTRACTED' OR %s)
            """.formatted(READY_FOR_ACCOUNT)+QUEUE_SEARCH;
    private static final String PENDING_ACCOUNTS = QUEUE + """
             AND f.status<>'PROFILE_CREATED' AND f.profile_student_id IS NULL AND f.profile_created_at IS NULL
            """;
    private static final String PENDING_ADMISSIONS = """
            FROM consultation_registrations r
            JOIN consultation_followups f ON f.consultation_id=r.id
            WHERE r.intake_source='ADMISSION' AND (f.assigned_to=? OR f.assigned_to IS NULL) AND f.status='PROFILE_PENDING'
                AND f.profile_student_id IS NULL AND f.profile_created_at IS NULL
                AND (%s)='DOCUMENTS_COMPLETE'
            """.formatted(AdmissionProfiles.DOCUMENT_STATUS_SQL)+QUEUE_SEARCH;
    private final WorkflowData data;
    private final CurrentUser current;
    private final ScreenCatalog catalog;
    private final ScreenPermissionsService permissions;
    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder passwords;
    private final EntityManager entities;
    private final Validator validator;
    private final StudentAccountMailer mailer;
    private final AdmissionProfiles profiles;

    public StudentAccountsService(WorkflowData data, CurrentUser current, ScreenCatalog catalog,
                                  ScreenPermissionsService permissions, UserRepository users,
                                  RoleRepository roles, PasswordEncoder passwords, EntityManager entities,
                                  Validator validator, StudentAccountMailer mailer, AdmissionProfiles profiles) {
        this.data=data;this.current=current;this.catalog=catalog;this.permissions=permissions;
        this.users=users;this.roles=roles;this.passwords=passwords;this.entities=entities;
        this.validator=validator;this.mailer=mailer;this.profiles=profiles;
    }

    private void requireAccess(User actor) {
        role(actor,"MANAGER");
        catalog.requireRole(catalog.get(SCREEN),actor.getRoleCode());
        permissions.require(actor,SCREEN);
    }

    void requireCreateAccess() {
        requireAccess(current.get());
    }

    private void requireAdmissionCreateAccess(User actor) {
        role(actor,"HR");
        requireScreenAccess(actor,ADMISSION_DETAIL);
        requireScreenAccess(actor,ADMISSION_CONSULTATION);
    }

    private void requireScreenAccess(User actor,String screenCode) {
        var screen=catalog.get(screenCode);
        catalog.requireRole(screen,actor.getRoleCode());
        permissions.require(actor,screen.functionCode());
    }

    static boolean canCreateAdmissionAccount(Map<String,Object> registration,User actor) {
        return canHandleAdmission(registration,actor)
                &&"PROFILE_PENDING".equals(registration.get("status"))
                &&"DOCUMENTS_COMPLETE".equals(registration.get("documentStatus"))
                &&!profileAlreadyCreated(registration);
    }

    private static boolean canHandleAdmission(Map<String,Object> registration,User actor) {
        Object owner=registration.get("assignedTo");
        return actor.hasRole("HR")&&"ADMISSION".equals(registration.get("intakeSource"))
                &&(owner==null||Objects.equals(owner,actor.id));
    }

    @Transactional(readOnly=true)
    public Map<String,Object> list(String query,int page,int size) {
        User actor=current.get();requireAccess(actor);
        String search=queueSearch(query,page,size);
        long total=data.count("SELECT COUNT(*) "+PENDING_ACCOUNTS,search);
        var rows=data.rows("SELECT r.id,r.full_name,r.email,r.phone,r.program_name,r.enrollment_course,r.created_date,r.contact_time,r.intake_source AS source,f.status AS profile_status,"+AdmissionProfiles.DOCUMENT_STATUS_SQL+" AS document_status,f.version,f.profile_submitted_at,f.profile_created_at,(SELECT CONCAT('file:',w.id,':',w.filename) FROM workflow_files w WHERE w.id=f.scan_file_id) AS profile_evidence "+PENDING_ACCOUNTS
                +" ORDER BY r.created_date DESC,r.id LIMIT ? OFFSET ?",search,size,page*size);
        for(var row:rows) {
            row.put("profileDocuments",profiles.documents(uuid(row.get("id").toString())));
            String email=normalizedEmail(row.get("email"));
            row.put("email",email);
            var accounts=matchingAccounts(email);
            Map<String,Object> account=accounts.isEmpty()?null:accounts.get(0);
            String status=accountStatus(email,account);
            boolean pending=!"PROFILE_CREATED".equals(row.get("profileStatus"));
            boolean reuse=pending&&status.equals("STUDENT")&&canUseExistingProfile(((Number)account.get("id")).longValue(),actor);
            String reason=reuse?"":blockedReason(status);
            if(status.equals("STUDENT")&&pending&&!reuse)reason="Hồ sơ học viên đã thuộc quản lý khác. Vui lòng liên hệ quản lý phụ trách.";
            if(!pending)reason="Đã tạo hồ sơ học viên.";
            if(reason.isEmpty())reason=profileIssue(row);
            row.put("accountId",account==null?null:account.get("id"));
            row.put("studentCode",account!=null&&"STUDENT".equals(account.get("roleCode"))&&((Number)account.get("roleId")).longValue()==3 ? StudentCode.of((String)account.get("studentCode"),((Number)account.get("id")).longValue()) : null);
            row.put("accountStatus",status);
            row.put("canCreate",pending&&(status.equals("NONE")||reuse)&&reason.isEmpty());
            row.put("blockedReason",reason);
        }
        return Map.of("items",rows,"total",total,"totalPages",(total+size-1)/size,"page",page,"size",size);
    }

    @Transactional(readOnly=true)
    public Map<String,Object> listForAdmissions(String query,int page,int size) {
        User actor=current.get();
        requireAdmissionCreateAccess(actor);
        String search=queueSearch(query,page,size);
        long total=data.count("SELECT COUNT(*) "+PENDING_ADMISSIONS,actor.id,search);
        var rows=data.rows("""
                SELECT r.id,r.full_name,r.email,r.phone,r.enrollment_course,f.version,f.profile_submitted_at,
                    EXISTS (SELECT 1 FROM m_user u WHERE LOWER(TRIM(u.email))=LOWER(TRIM(r.email))) AS email_has_account
                """+PENDING_ADMISSIONS+" ORDER BY f.profile_submitted_at DESC NULLS LAST,r.created_date DESC,r.id LIMIT ? OFFSET ?",
                actor.id,search,size,page*size);
        for(var row:rows) {
            String email=normalizedEmail(row.get("email"));
            row.put("email",email);
            String reason;
            if(!validEmail(email))reason=blockedReason("INVALID_EMAIL");
            else if(Boolean.TRUE.equals(row.get("emailHasAccount")))reason="Email này đã có tài khoản. Hãy kiểm tra lại email trên hồ sơ.";
            else reason=profileIssue(row);
            row.put("canCreate",reason.isEmpty());
            row.put("blockedReason",reason);
        }
        return Map.of("items",rows,"total",total,"totalPages",(total+size-1)/size,"page",page,"size",size);
    }

    private static String queueSearch(String query,int page,int size) {
        String term=Objects.toString(query,"").strip().toLowerCase(Locale.ROOT);
        if(page<0||page>100000||size<1||size>100||term.length()>200)
            throw invalid("filter","Trang hoặc từ khóa tìm kiếm không hợp lệ");
        return "%"+term.replace("!","!!").replace("%","!%").replace("_","!_")+"%";
    }

    @Transactional
    public Map<String,Object> create(String admissionId,Map<String,Object> input) {
        requireCreateAccess();
        return provision(admissionId,input,false);
    }

    @Transactional
    public Map<String,Object> createForAdmission(String admissionId,Map<String,Object> input) {
        requireAdmissionCreateAccess(current.get());
        return provision(admissionId,input,true);
    }

    private Map<String,Object> provision(String admissionId,Map<String,Object> input,boolean admissions) {
        if(!input.keySet().equals(Set.of("expectedEmail","version")))throw invalid("request","Chỉ gửi email và phiên bản hồ sơ đã chọn");
        String expectedEmail=normalizedEmail(text(input,"expectedEmail",190,true));
        long version=number(input,"version",0,Long.MAX_VALUE);
        UUID admission=uuid(admissionId);
        // Use the same lock order as AdminAccountsService for case-insensitive email uniqueness.
        entities.find(Role.class,DashboardRole.ADMIN.id(),LockModeType.PESSIMISTIC_WRITE);
        entities.clear();
        User actor=current.getForUpdate();
        if(admissions)requireAdmissionCreateAccess(actor);
        else requireAccess(actor);
        // Admissions updates lock the same registration.
        data.one("SELECT id FROM consultation_registrations WHERE id=? FOR UPDATE",admission);
        var registration=data.one("""
                SELECT r.id,r.full_name,r.email,r.phone,r.enrollment_course,r.preferred_class_id,r.intake_source,
                       f.assigned_to,f.forwarded_at,f.profile_student_id,f.profile_created_at,
                       COALESCE(f.status,'NEW') AS status,COALESCE(f.version,0) AS version,%s AS document_status
                FROM consultation_registrations r LEFT JOIN consultation_followups f ON f.consultation_id=r.id WHERE r.id=?
                """.formatted(AdmissionProfiles.DOCUMENT_STATUS_SQL),admission);
        if(admissions)requireAdmissionProvisionable(registration,actor);
        else requireManagerProvisionable(registration,actor);
        String email=normalizedEmail(registration.get("email"));
        if(((Number)registration.get("version")).longValue()!=version||!email.equals(expectedEmail))
            throw conflict("Hồ sơ hoặc email vừa được cập nhật. Hãy tải lại và kiểm tra trước khi tạo tài khoản.");
        if(!validEmail(email))throw invalid("email","Hồ sơ cần địa chỉ @gmail.com hợp lệ trước khi tạo tài khoản.");
        String profileIssue=profileIssue(registration);
        if(!profileIssue.isEmpty())throw invalid("admission",profileIssue);
        var matches=matchingAccounts(email);
        if(!matches.isEmpty()) {
            if(admissions)throw conflict("Email này đã có tài khoản. Hãy kiểm tra lại email trên hồ sơ.");
            var existing=matches.get(0);long accountId=((Number)existing.get("id")).longValue();
            data.one("SELECT user_id FROM m_user WHERE user_id=? FOR UPDATE",accountId);
            matches=matchingAccounts(email);
            if(matches.size()!=1||!"STUDENT".equals(accountStatus(email,matches.get(0)))||!canUseExistingProfile(accountId,actor))
                throw conflict("Email đã có tài khoản không thể dùng để tạo hồ sơ này. Vui lòng kiểm tra quản lý phụ trách và trạng thái tài khoản.");
            if(data.count("SELECT COUNT(*) FROM student_profiles WHERE user_id=?",accountId)==0)
                data.jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,?)",accountId,actor.id);
            else data.jdbc.update("UPDATE student_profiles SET manager_id=?,version=version+1 WHERE user_id=?",actor.id,accountId);
            completeProfile(admission,accountId,registration,actor);
            return Map.of("accountId",accountId,"studentCode",StudentCodes.display(data.jdbc,accountId),"email",email,"created",false,"notice","Đã liên kết hồ sơ với tài khoản học viên hiện có. Trạng thái: Đã tạo hồ sơ.");
        }
        Role studentRole=roles.findById(DashboardRole.STUDENT.id())
                .filter(r->DashboardRole.resolve(r.id,r.code).orElse(null)==DashboardRole.STUDENT)
                .orElseThrow(()->conflict("Vai trò học viên chưa được cấu hình hợp lệ"));
        try {
            mailer.requireConfigured();
        } catch(WorkflowException failure) {
            throw failure;
        } catch(RuntimeException failure) {
            throw new WorkflowException(HttpStatus.SERVICE_UNAVAILABLE,"MAIL_NOT_CONFIGURED",
                    "Chưa cấu hình email gửi tài khoản. Vui lòng liên hệ quản trị viên.",Map.of());
        }
        String password=initialPassword();
        var account=new User();
        account.email=email;account.fullName=registration.get("fullName").toString().strip();
        account.phone=Objects.toString(registration.get("phone"),"").strip();
        account.role=studentRole;account.passwordHash=passwords.encode(password);account.adminVersion=1;
        users.saveAndFlush(account);
        data.jdbc.update("INSERT INTO student_profiles(user_id,manager_id) VALUES (?,?)",account.id,admissions?null:actor.id);
        completeProfile(admission,account.id,registration,actor);
        // The student code is written with SQL; reload it so this transaction does not keep a stale account.
        entities.refresh(account);
        try {
            mailer.sendCredentials(email,account.fullName,password);
        } catch(WorkflowException failure) {
            throw failure;
        } catch(RuntimeException failure) {
            // Never attach the SMTP exception: providers can include message bodies or credentials.
            throw new WorkflowException(HttpStatus.BAD_GATEWAY,"MAIL_DELIVERY_FAILED",
                    "Chưa gửi được email tài khoản. Tài khoản chưa được lưu; vui lòng thử lại sau.",Map.of());
        }
        return Map.of("accountId",account.id,"studentCode",StudentCodes.display(data.jdbc,account.id),"email",email,"created",true,"notice","Đã tạo tài khoản và gửi thông tin đăng nhập. Trạng thái: Đã tạo hồ sơ.");
    }

    private void requireAdmissionProvisionable(Map<String,Object> registration,User actor) {
        requireAdmissionCreateAccess(actor);
        if(!canHandleAdmission(registration,actor))throw missing();
        if(profileAlreadyCreated(registration))throw conflict("Hồ sơ đã hoàn tất cấp tài khoản. Hãy tải lại hồ sơ.");
        if(!canCreateAdmissionAccount(registration,actor))
            throw conflict("Chỉ cấp tài khoản khi hồ sơ đã được lưu đủ 6 loại giấy tờ.");
    }

    private void requireManagerProvisionable(Map<String,Object> registration,User actor) {
        requireAccess(actor);
        if("ADMISSION".equals(registration.get("intakeSource"))&&registration.get("forwardedAt")==null)
            throw conflict("Chờ tuyển sinh chuyển hồ sơ sang quản lý học vụ trước khi cấp tài khoản.");
        if(profileAlreadyCreated(registration))throw conflict("Hồ sơ đã hoàn tất cấp tài khoản. Hãy tải lại danh sách.");
        String status=Objects.toString(registration.get("status"),"");
        if(!Set.of("PROFILE_PENDING","CONTRACTED").contains(status)
                &&!("EXCEL".equals(registration.get("intakeSource"))&&"CONTACTED".equals(status)))
            throw conflict("Hồ sơ chưa đến bước cấp tài khoản học viên.");
    }

    private static boolean profileAlreadyCreated(Map<String,Object> registration) {
        return "PROFILE_CREATED".equals(registration.get("status"))
                ||registration.get("profileStudentId")!=null||registration.get("profileCreatedAt")!=null;
    }

    private boolean canUseExistingProfile(long student,User actor) {
        return data.count("SELECT COUNT(*) FROM student_profiles WHERE user_id=? AND manager_id IS NOT NULL AND manager_id<>?",student,actor.id)==0;
    }

    private void completeProfile(UUID admission,long student,Map<String,Object> registration,User actor) {
        data.jdbc.update("""
                UPDATE consultation_followups SET status='PROFILE_CREATED',profile_student_id=?,profile_created_at=CURRENT_TIMESTAMP,
                  assigned_to=COALESCE(assigned_to,?),version=version+1,updated_at=CURRENT_TIMESTAMP WHERE consultation_id=?
                """,student,actor.hasRole("HR")?actor.id:null,admission);
        var planned=registration.get("preferredClassId")==null?List.<Map<String,Object>>of():data.rows(
                "SELECT starts_on FROM training_classes WHERE id=?",uuid(registration.get("preferredClassId").toString()));
        Object starts=planned.isEmpty()?null:planned.get(0).get("startsOn");
        int year=starts==null?java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).getYear():java.time.LocalDate.parse(starts.toString()).getYear();
        StudentCodes.assign(data.jdbc,student,StudentCodes.prefix(Objects.toString(registration.get("enrollmentCourse"),"")),year);
        String note=actor.hasRole("HR")?"Tuyển sinh đã hoàn tất cấp tài khoản học viên.":"Quản lý đã hoàn tất cấp tài khoản học viên.";
        data.jdbc.update("INSERT INTO consultation_notes(id,consultation_id,actor_id,channel,outcome,content) VALUES (?,?,?,'IN_PERSON','PROFILE_CREATED',?)",UUID.randomUUID(),admission,actor.id,note);
    }

    private List<Map<String,Object>> matchingAccounts(String email) {
        if(email.isEmpty())return List.of();
        return data.rows("""
                SELECT u.user_id AS id,u.role_id,r.code AS role_code,u.account_enabled,u.account_locked,u.student_code
                FROM m_user u LEFT JOIN m_role r ON r.role_id=u.role_id
                WHERE LOWER(TRIM(u.email))=? ORDER BY u.user_id
                """,email);
    }

    private String accountStatus(String email,Map<String,Object> account) {
        if(!validEmail(email))return "INVALID_EMAIL";
        if(account==null)return "NONE";
        if(!Objects.equals(3L,((Number)account.get("roleId")).longValue())||!"STUDENT".equals(account.get("roleCode")))return "OTHER_ROLE";
        if(!Boolean.TRUE.equals(account.get("accountEnabled")))return "DISABLED";
        if(Boolean.TRUE.equals(account.get("accountLocked")))return "LOCKED";
        return "STUDENT";
    }

    private static String blockedReason(String status) {
        return switch(status) {
            case "INVALID_EMAIL"->"Hồ sơ cần địa chỉ @gmail.com hợp lệ.";
            case "OTHER_ROLE"->"Email đã thuộc tài khoản có vai trò khác. Liên hệ quản trị viên để kiểm tra.";
            case "DISABLED"->"Tài khoản học viên đã bị vô hiệu hóa. Liên hệ quản trị viên.";
            case "LOCKED"->"Tài khoản học viên đang bị khóa. Liên hệ quản trị viên.";
            case "STUDENT"->"Học viên đã có tài khoản; không gửi lại hoặc thay đổi mật khẩu.";
            default->"";
        };
    }

    private static String profileIssue(Map<String,Object> row) {
        String name=Objects.toString(row.get("fullName"),"").strip(),phone=Objects.toString(row.get("phone"),"").strip();
        if(name.isEmpty()||name.length()>120)return "Họ tên trong hồ sơ không hợp lệ; cần cập nhật qua bộ phận tuyển sinh.";
        if(phone.length()>20)return "Số điện thoại trong hồ sơ vượt quá 20 ký tự; cần cập nhật qua bộ phận tuyển sinh.";
        return "";
    }

    private record EmailValue(@NotBlank @Email(regexp=GmailAddress.REGEXP) @Size(max=190) String value) {}
    private boolean validEmail(String email) {return validator.validate(new EmailValue(email)).isEmpty()&&!email.chars().anyMatch(Character::isWhitespace);}
    private static String normalizedEmail(Object value) {return Objects.toString(value,"").strip().toLowerCase(Locale.ROOT);}
    private static String initialPassword() {
        char[] chars=new char[24];
        for(int index=0;index<chars.length;index++)chars[index]=PASSWORD_CHARS[RANDOM.nextInt(PASSWORD_CHARS.length)];
        return new String(chars);
    }
}
