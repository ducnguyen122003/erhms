package com.erhms.workspace;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@Service
public class EquipmentCompensationMail {
    private static final String DUE = """
            student_email_status IN ('PENDING','FAILED')
            AND (student_email_attempted_at IS NULL OR student_email_attempted_at<?)
            """;
    private final WorkflowData data;
    private final TransactionTemplate transactions;
    private final JavaMailSender sender;
    private final String from;

    public EquipmentCompensationMail(WorkflowData data, PlatformTransactionManager manager, JavaMailSender sender,
                                     @Value("${app.mail.from:}") String from) {
        this.data = data;
        this.transactions = new TransactionTemplate(manager);
        this.sender = sender;
        this.from = from.strip();
    }

    public void deliverPending() {
        OffsetDateTime retryBefore=OffsetDateTime.now().minusMinutes(5);
        for (UUID id : data.jdbc.queryForList("SELECT id FROM equipment_incidents WHERE "+DUE+" ORDER BY created_at,id LIMIT 10",
                UUID.class,retryBefore))
            transactions.executeWithoutResult(transaction -> deliver(id,retryBefore));
    }

    private void deliver(UUID id, OffsetDateTime retryBefore) {
        if (data.rows("SELECT id FROM equipment_incidents WHERE id=? AND "+DUE+" FOR UPDATE",id,retryBefore).isEmpty()) return;
        var item=data.one("""
                SELECT i.description,i.compensation_due,i.damage_percent,i.replacement_payment_required,i.settled_at,
                       a.code,u.email,u.full_name,c.code AS contract_code
                FROM equipment_incidents i JOIN equipment_loans l ON l.id=i.loan_id
                JOIN equipment_assets a ON a.id=i.asset_id JOIN m_user u ON u.user_id=l.student_id
                JOIN training_contracts c ON c.id=l.contract_id WHERE i.id=?
                """,id);
        boolean sent=false;
        if (!from.isBlank()) {
            var message=new CompensationMessage();
            message.setFrom(from);
            message.setTo(item.get("email").toString());
            message.setSubject("BK-VTCMS - Thông báo thiệt hại thiết bị");
            String amount=new BigDecimal(item.get("compensationDue").toString()).stripTrailingZeros().toPlainString()+" đ.";
            String instruction;
            if(Boolean.TRUE.equals(item.get("replacementPaymentRequired"))){
                instruction=item.get("settledAt")!=null?"Kế toán đã xác nhận nhận đủ tiền bồi thường: "+amount
                        :"Số tiền bồi thường cần nộp: "+amount+"\n"
                        +"Vui lòng vào Nộp tiền & thanh toán trên BK-VTCMS để chuyển khoản và gửi bill. "
                        +"IT sẽ cấp thiết bị mới sau khi kế toán xác nhận.";
            }else{
                instruction="Số tiền đề xuất khấu trừ cọc: "+amount+"\n"
                        +"Khoản khấu trừ cọc sẽ được kế toán xác nhận. Vui lòng xem hồ sơ học phí trên BK-VTCMS.";
            }
            message.setText("Xin chào "+item.get("fullName")+",\n\n"
                    +"IT đã xác nhận: "+item.get("description")+" ("+item.get("code")+").\n"
                    +"Hợp đồng: "+item.get("contractCode")+"\n"
                    +(item.get("damagePercent")==null?"":"Mức thiệt hại: "+item.get("damagePercent")+"%.\n")
                    +instruction);
            try { sender.send(message); sent=true; }
            catch (MailException ignored) { /* Do not log messages containing learner data. */ }
        }
        data.jdbc.update("UPDATE equipment_incidents SET student_email_status=?,student_email_attempted_at=CURRENT_TIMESTAMP WHERE id=?",
                sent?"SENT":"FAILED",id);
    }

    private static final class CompensationMessage extends SimpleMailMessage {
        @Override public String toString() { return "EquipmentCompensationEmail[REDACTED]"; }
    }

    @Configuration
    @EnableScheduling
    @Profile("!test & !import")
    static class Schedule {
        private final EquipmentCompensationMail mail;
        Schedule(EquipmentCompensationMail mail) { this.mail=mail; }

        @Scheduled(initialDelay = 10_000, fixedDelay = 30_000)
        void sendQueuedEmails() { mail.deliverPending(); }
    }
}
