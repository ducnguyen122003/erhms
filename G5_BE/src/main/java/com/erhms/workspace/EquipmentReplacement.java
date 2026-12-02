package com.erhms.workspace;

import com.erhms.user.entity.User;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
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
    private final TrainingWorkflows training;

    EquipmentReplacement(WorkflowData data, TrainingWorkflows training) {
        this.data = data;
        this.training = training;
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
                JOIN training_enrollments e ON e.class_id=l.class_id AND e.student_id=l.student_id AND e.contract_id=l.contract_id
                JOIN training_contracts c ON c.id=l.contract_id
                WHERE cl.lecturer_id=? AND cl.status IN ('PLANNED','ACTIVE') AND l.returned_at IS NULL
                  AND a.status='ASSIGNED' AND c.status='ACTIVE' AND e.status='ACTIVE' AND e.closed_at IS NULL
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
                JOIN training_enrollments e ON e.class_id=l.class_id AND e.student_id=l.student_id AND e.contract_id=l.contract_id
                JOIN training_contracts c ON c.id=l.contract_id
                JOIN training_classes cl ON cl.id=l.class_id AND cl.status IN ('PLANNED','ACTIVE')
                WHERE l.id=? AND a.status='ASSIGNED' AND c.status='ACTIVE' AND e.status='ACTIVE' AND e.closed_at IS NULL
                  AND e.academic_completed_at IS NULL AND e.academic_failed_at IS NULL
                """,loanId);
        if (loans.isEmpty()) throw invalid("previousLoanId","Chỉ xử lý thiết bị đang mượn theo hợp đồng còn hiệu lực.");
        if (data.count("SELECT COUNT(*) FROM equipment_incidents WHERE loan_id=?",loanId)>0)
            throw conflict("Thiết bị cũ đã có hồ sơ sự cố. Kiểm tra hồ sơ trước khi xử lý tiếp.");
        return loans.get(0);
    }

    void attachRequest(UUID requestId, UUID loanId) {
        if (data.count("SELECT COUNT(*) FROM equipment_requests WHERE previous_loan_id=? AND status<>'REJECTED'",loanId)>0)
            throw conflict("Thiết bị này đã có yêu cầu cấp lại hoặc đổi.");
        data.jdbc.update("UPDATE equipment_requests SET previous_loan_id=? WHERE id=?",loanId,requestId);
    }

    record Assessment(int percent, String description, String technicalNote, String evidence, BigDecimal amount) {}

    Assessment assess(String type, Map<String,Object> input, Map<String,Object> loan, OffsetDateTime assessedAt) {
        boolean lost = LOST.equals(type);
        int percent = lost && !input.containsKey("damagePercent") ? 100 : (int)number(input,"damagePercent",0,100);
        if (lost && percent != 100) throw invalid("damagePercent","Xác nhận mất thiết bị áp dụng mức thiệt hại 100%.");
        if (percent % 10 != 0) throw invalid("damagePercent","Chọn tỷ lệ từ 0% đến 100%, mỗi mốc cách nhau 10%.");
        String note = text(input,"damageNote",percent==0?900:2000,true);
        if (percent == 0) return new Assessment(0,"Không ghi nhận thiệt hại",note,null,BigDecimal.ZERO);
        if (!flag(input,"oldEquipmentConfirmed"))
            throw invalid("oldEquipmentConfirmed",lost?"Xác nhận đã đối chiếu việc mất thiết bị cũ."
                    :"Xác nhận đã nhận và kiểm tra đúng thiết bị hỏng.");
        if (loan.get("receivedAt")!=null && assessedAt.toInstant().isBefore(Instant.parse(loan.get("receivedAt").toString())))
            throw conflict("Chỉ xác nhận thiệt hại sau thời điểm đã bàn giao thiết bị cũ.");
        String evidence = text(input,"damageEvidence",1000,!lost);
        BigDecimal amount = TrainingWorkflows.FIXED_EQUIPMENT_DEPOSIT.multiply(BigDecimal.valueOf(percent)).movePointLeft(2);
        return new Assessment(percent,lost?"Mất thiết bị đang mượn":"Hư hỏng thiết bị đang mượn",note,
                evidence.isBlank()?null:evidence,amount);
    }

    void finish(UUID requestId, Map<String,Object> loan, String type, OffsetDateTime at,
                Assessment assessment, Map<String,Object> contract, User actor) {
        UUID loanId=uuid(loan.get("id").toString()),asset=uuid(loan.get("assetId").toString());
        boolean lost=LOST.equals(type);
        data.one("SELECT id FROM equipment_assets WHERE id=? FOR UPDATE",asset);
        data.jdbc.update("""
                UPDATE equipment_loans SET returned_at=?,return_status='RETURNED',return_outcome=?,return_condition=?,return_evidence=?,
                version=version+1 WHERE id=?
                """,at,lost?"LOST_EQUIPMENT":"DAMAGED_EQUIPMENT",
                lost?"Đã đóng phiếu mượn vì mất thiết bị.":"Đã nhận thiết bị hỏng để đổi.",assessment.evidence(),loanId);
        data.jdbc.update("UPDATE equipment_assets SET status=?,asset_condition=?,version=version+1 WHERE id=?",
                lost?"RETIRED":"MAINTENANCE",assessment.description(),asset);
        UUID incidentId=UUID.randomUUID();
        data.jdbc.update("""
                INSERT INTO equipment_incidents(id,asset_id,reported_by,description,status,compensation_due,loan_id,
                    technical_note,evidence,replacement_request_id,student_email_status,damage_percent,replacement_payment_required)
                VALUES (?,?,?,?,'IN_PROGRESS',?,?,?,?,?,'PENDING',?,TRUE)
                """,incidentId,asset,actor.id,assessment.description(),assessment.amount(),loanId,
                assessment.technicalNote(),assessment.evidence(),requestId,assessment.percent());

        String message=assessment.description()+" "+loan.get("assetCode")+". Mức thiệt hại: "+assessment.percent()+"%. Số tiền bồi thường cần nộp: "
                +assessment.amount().stripTrailingZeros().toPlainString()+" đ.";
        training.notify(((Number)loan.get("studentId")).longValue(),"Cần nộp tiền bồi thường thiết bị",message
                +" Vào Nộp tiền & thanh toán để chuyển khoản và gửi bill. IT sẽ cấp thiết bị mới sau khi kế toán xác nhận.",
                "TuitionDetail_Student",contract.get("id").toString(),actor);
        List<Long> accountants=data.jdbc.queryForList("""
                SELECT u.user_id FROM m_user u JOIN role_function f
                    ON f.role_id=u.role_id AND f.function_code='AssetIncidentDetail_Accountant'
                WHERE u.role_id=4 AND u.account_enabled=TRUE AND u.account_locked=FALSE
                  AND u.user_id=COALESCE(CAST(? AS BIGINT),u.user_id)
                """,Long.class,contract.get("accountantId"));
        for (long accountant:accountants) training.notify(accountant,"IT đã ghi nhận khoản bồi thường thiết bị",
                message+" Đối chiếu khoản thu khi học viên gửi bill.",
                "AssetIncidentDetail_Accountant",incidentId.toString(),actor);
    }
}
