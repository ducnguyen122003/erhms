package com.erhms.workspace;

import com.erhms.user.entity.User;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.erhms.workspace.WorkflowData.*;

/**
 * Permanently removes cancelled admission dossiers ("Không tiếp tục đăng ký") with everything recorded for them:
 * consultation notes and follow-up, document list, uploaded files and the notifications that point to them.
 */
@Service
public class AdmissionDeletion {
    static final String CANCELLED="NOT_PROCEEDING";
    private final WorkflowData data;
    public AdmissionDeletion(WorkflowData data){this.data=data;}

    /** A cancelled dossier that never reached the training office and never got a learner account. */
    static boolean deletable(Map<String,Object> record){
        return CANCELLED.equals(record.get("status"))&&record.get("forwardedAt")==null&&record.get("profileStudentId")==null;
    }

    public Map<String,Object> delete(Map<String,Object> input,User actor){
        role(actor,"HR");
        var items=items(input,"admissions");
        if(items.isEmpty()||items.size()>100)throw invalid("admissions","Chọn từ 1 đến 100 hồ sơ hủy cần xóa.");
        var selected=new TreeMap<UUID,Long>();
        for(var item:items){
            UUID id=uuid(item,"id");long version=number(item,"version",0,Long.MAX_VALUE);
            if(selected.putIfAbsent(id,version)!=null)throw invalid("admissions","Một hồ sơ chỉ được chọn một lần.");
        }
        // Lock and validate the whole selection before deleting anything.
        for(var entry:selected.entrySet()){
            String id=entry.getKey().toString();data.record("admissions",id,actor);
            data.one("SELECT id FROM consultation_registrations WHERE id=? FOR UPDATE",entry.getKey());
            var record=data.record("admissions",id,actor);
            if(((Number)record.get("version")).longValue()!=entry.getValue())throw conflict("Hồ sơ vừa thay đổi. Hãy cập nhật danh sách và chọn lại trước khi xóa.");
            if(!deletable(record))throw conflict("Chỉ xóa được hồ sơ đã hủy, chưa chuyển học vụ và chưa có tài khoản học viên.");
            if(data.count("SELECT COUNT(*) FROM training_contracts WHERE consultation_id=?",entry.getKey())>0)
                throw conflict("Hồ sơ “"+record.get("fullName")+"” đã có hợp đồng đào tạo nên không thể xóa.");
        }
        for(UUID id:selected.keySet()){
            var files=data.jdbc.queryForList("""
                    SELECT file_id FROM admission_profile_documents WHERE consultation_id=? AND file_id IS NOT NULL
                    UNION SELECT scan_file_id FROM consultation_followups WHERE consultation_id=? AND scan_file_id IS NOT NULL
                    """,UUID.class,id,id);
            data.jdbc.update("DELETE FROM admission_profile_documents WHERE consultation_id=?",id);
            data.jdbc.update("DELETE FROM consultation_notes WHERE consultation_id=?",id);
            data.jdbc.update("DELETE FROM consultation_followups WHERE consultation_id=?",id);
            data.jdbc.update("DELETE FROM user_notifications WHERE target_id=? AND target_screen IN ('ListAdmissionApplicationDetail','AdmissionConsultation')",id.toString());
            data.jdbc.update("DELETE FROM consultation_registrations WHERE id=?",id);
            for(UUID file:files)data.jdbc.update("""
                    DELETE FROM workflow_files WHERE id=?
                      AND NOT EXISTS (SELECT 1 FROM admission_profile_documents d WHERE d.file_id=workflow_files.id)
                      AND NOT EXISTS (SELECT 1 FROM consultation_followups f WHERE f.scan_file_id=workflow_files.id)
                      AND NOT EXISTS (SELECT 1 FROM contract_signing_history h WHERE h.file_id=workflow_files.id)
                      AND NOT EXISTS (SELECT 1 FROM student_payment_submissions s WHERE s.receipt_file_id=workflow_files.id)
                      AND NOT EXISTS (SELECT 1 FROM training_contracts c WHERE c.print_file_id=workflow_files.id OR c.signed_scan_file_id=workflow_files.id)
                    """,file);
        }
        return Map.of("deletedCount",selected.size(),"notice","Đã xóa vĩnh viễn "+selected.size()+" hồ sơ hủy.");
    }
}
