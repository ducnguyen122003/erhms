package com.erhms.workspace;

import com.erhms.user.entity.User;
import java.time.LocalDate;
import java.util.*;

/**
 * Places a learner in the class chosen at the document appointment ("lớp đã chọn") as soon as the learner has both an
 * account and a registered face. A full or closed class never blocks the face registration: the notice says the
 * class still has to be chosen by hand.
 */
final class PreferredClassEnrollment {
    private PreferredClassEnrollment() {}

    /** The class chosen on the learner's most recent admission dossier, while the learner is not yet in it. */
    static Map<String,Object> planned(WorkflowData d,long student){
        var rows=d.rows("""
                SELECT r.id AS admission_id,cl.id,cl.code,cl.name
                FROM consultation_followups f
                JOIN consultation_registrations r ON r.id=f.consultation_id
                JOIN training_classes cl ON cl.id=r.preferred_class_id
                WHERE f.profile_student_id=? AND f.status='PROFILE_CREATED'
                    AND NOT EXISTS (SELECT 1 FROM training_enrollments e WHERE e.class_id=cl.id AND e.student_id=f.profile_student_id)
                ORDER BY f.profile_created_at DESC NULLS LAST,r.id LIMIT 1
                """,student);
        return rows.isEmpty()?null:rows.get(0);
    }

    /** Enrolls the learner and returns a sentence for the notice, or "" when no class was chosen. */
    static String enroll(WorkflowData d,long student,User actor){
        var planned=planned(d,student);
        if(planned==null)return "";
        UUID classId=UUID.fromString(planned.get("id").toString()),admission=UUID.fromString(planned.get("admissionId").toString());
        String label=planned.get("code")+" · "+planned.get("name");
        LocalDate today=LocalDate.now(FaceRecognitionService.ZONE);
        // Lock the class so two registrations cannot take its last seat.
        var cl=d.one("SELECT capacity,(status IN ('PLANNED','ACTIVE') AND (ends_on IS NULL OR ends_on>=?)) AS is_open FROM training_classes WHERE id=? FOR UPDATE",today,classId);
        var current=d.rows("""
                SELECT cl.code FROM training_enrollments e JOIN training_classes cl ON cl.id=e.class_id
                WHERE e.student_id=? AND e.status IN ('PENDING','ACTIVE') ORDER BY e.created_at DESC LIMIT 1
                """,student);
        if(!current.isEmpty())return " Học viên đang học lớp "+current.get(0).get("code")+" nên chưa xếp thêm vào lớp "+label+".";
        if(!Boolean.TRUE.equals(cl.get("isOpen")))return " Chưa xếp được vào lớp "+label+" vì lớp đã kết thúc hoặc bị hủy. Hãy chọn lớp khác cho học viên.";
        if(ClassReservations.occupied(d,classId,null)>=((Number)cl.get("capacity")).longValue())
            return " Chưa xếp được vào lớp "+label+" vì lớp đã đủ chỗ. Hãy chọn lớp khác cho học viên.";
        d.jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status,assignment_status,created_at) VALUES (?,?,?,'ACTIVE','CONFIRMED',CURRENT_TIMESTAMP)",
                UUID.randomUUID(),classId,student);
        d.jdbc.update("INSERT INTO consultation_notes(id,consultation_id,actor_id,channel,outcome,content) VALUES (?,?,?,'IN_PERSON','CLASS_ASSIGNED',?)",
                UUID.randomUUID(),admission,actor.id,"Đã đăng ký khuôn mặt và tự động xếp học viên vào lớp "+label+".");
        return " Đã tự động xếp học viên vào lớp "+label+".";
    }
}
