package com.erhms.workspace;

import com.erhms.user.entity.User;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.*;

@Service
class EquipmentReplacement {
    static final String LOST = "LOST_REPLACEMENT";
    static final String DAMAGED = "DAMAGED_EXCHANGE";
    static final String PENDING_ASSESSMENT = """
            r.status IN ('NEW','PREPARING','READY') AND r.request_type IN ('LOST_REPLACEMENT','DAMAGED_EXCHANGE') AND NOT EXISTS (
                SELECT 1 FROM equipment_incidents i WHERE i.replacement_request_id=r.id AND i.loan_id=r.previous_loan_id)
            """;
    private static final String CONFIRMED_PAYMENT = """
            FROM financial_transactions ft JOIN equipment_loans old_loan ON old_loan.id=i.loan_id
            WHERE ft.incident_id=i.id AND ft.contract_id=old_loan.contract_id AND ft.kind='COMPENSATION'
              AND ft.status='CONFIRMED' AND ft.amount=i.compensation_due
            """;
    static final String UNPAID_COMPENSATION =
            "i.replacement_payment_required=TRUE AND NOT EXISTS (SELECT 1 " + CONFIRMED_PAYMENT + ")";
    static final String PENDING_PAYMENT = """
            r.status IN ('NEW','PREPARING','READY') AND EXISTS (
                SELECT 1 FROM equipment_incidents i
                JOIN equipment_loans borrowed ON borrowed.id=i.loan_id
                JOIN equipment_assets affected_asset ON affected_asset.id=i.asset_id
                WHERE %s AND (
                    (i.replacement_request_id=r.id AND i.loan_id=r.previous_loan_id)
                    OR (r.request_type IN ('REPLACEMENT','SUPPLEMENT') AND borrowed.student_id=r.student_id
                        AND borrowed.class_id=r.class_id AND affected_asset.equipment_group_id=r.equipment_group_id)))
            """.formatted(UNPAID_COMPENSATION);

    private final WorkflowData data;

    EquipmentReplacement(WorkflowData data) {
        this.data = data;
    }

    static boolean linked(String type) {
        return LOST.equals(type) || DAMAGED.equals(type);
    }

    OffsetDateTime paymentConfirmedAt(UUID requestId) {
        var results=data.jdbc.query("""
                SELECT (SELECT MAX(ft.confirmed_at) %s) FROM equipment_incidents i
                JOIN equipment_requests r ON r.id=i.replacement_request_id AND r.previous_loan_id=i.loan_id
                WHERE r.id=? AND i.replacement_payment_required=TRUE
                """.formatted(CONFIRMED_PAYMENT),(rs,row)->rs.getObject(1,OffsetDateTime.class),requestId);
        return results.isEmpty()?null:results.get(0);
    }

    List<Map<String,Object>> loanChoices(User lecturer) {
        return data.rows("""
                SELECT l.id,l.class_id,l.student_id,a.code,a.name,a.equipment_group_id,g.name AS equipment_group_name
                FROM equipment_loans l JOIN equipment_assets a ON a.id=l.asset_id
                LEFT JOIN m_equipment_group g ON g.id=a.equipment_group_id
                JOIN training_classes cl ON cl.id=l.class_id
                JOIN training_enrollments e ON e.class_id=l.class_id AND e.student_id=l.student_id
                  AND e.contract_id IS NOT DISTINCT FROM l.contract_id
                WHERE cl.lecturer_id=? AND cl.status IN ('PLANNED','ACTIVE') AND l.returned_at IS NULL
                  AND a.status='ASSIGNED' AND e.status='ACTIVE' AND e.closed_at IS NULL
                  AND e.academic_completed_at IS NULL AND e.academic_failed_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM equipment_requests r WHERE r.previous_loan_id=l.id AND r.status<>'REJECTED')
                  AND NOT EXISTS (SELECT 1 FROM equipment_incidents i WHERE i.loan_id=l.id)
                ORDER BY a.code,l.id
                """,lecturer.id);
    }

    Map<String,Object> previousLoan(UUID loanId) {
        return data.one("""
                SELECT l.id,a.code AS asset_code,a.name AS asset_name,l.received_at,l.returned_at,l.return_outcome
                FROM equipment_loans l JOIN equipment_assets a ON a.id=l.asset_id WHERE l.id=?
                """,loanId);
    }

    Map<String,Object> lockOutstandingLoan(UUID loanId, UUID classId, long student) {
        if (data.rows("SELECT id FROM equipment_loans WHERE id=? AND class_id=? AND student_id=? AND returned_at IS NULL FOR UPDATE",
                loanId,classId,student).isEmpty())
            throw invalid("previousLoanId","Chọn thiết bị học viên đang mượn trong lớp này.");
        var loans = data.rows("""
                SELECT l.*,a.equipment_group_id,a.code AS asset_code
                FROM equipment_loans l JOIN equipment_assets a ON a.id=l.asset_id
                JOIN training_enrollments e ON e.class_id=l.class_id AND e.student_id=l.student_id
                  AND e.contract_id IS NOT DISTINCT FROM l.contract_id
                JOIN training_classes cl ON cl.id=l.class_id AND cl.status IN ('PLANNED','ACTIVE')
                WHERE l.id=? AND a.status='ASSIGNED' AND e.status='ACTIVE' AND e.closed_at IS NULL
                  AND e.academic_completed_at IS NULL AND e.academic_failed_at IS NULL
                """,loanId);
        if (loans.isEmpty()) throw invalid("previousLoanId","Chỉ xử lý thiết bị của học viên đang học trong lớp.");
        if (data.count("SELECT COUNT(*) FROM equipment_incidents WHERE loan_id=?",loanId)>0)
            throw conflict("Thiết bị cũ đã có hồ sơ sự cố. Kiểm tra hồ sơ trước khi xử lý tiếp.");
        return loans.get(0);
    }

    void attachRequest(UUID requestId, UUID loanId) {
        if (data.count("SELECT COUNT(*) FROM equipment_requests WHERE previous_loan_id=? AND status<>'REJECTED'",loanId)>0)
            throw conflict("Thiết bị này đã có yêu cầu cấp lại hoặc đổi.");
        data.jdbc.update("UPDATE equipment_requests SET previous_loan_id=? WHERE id=?",loanId,requestId);
    }

}
