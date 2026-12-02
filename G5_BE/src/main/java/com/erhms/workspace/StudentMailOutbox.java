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

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * E-mails to learners about their equipment settlement and their course completion. The text is written when the
 * event happens and stored in an outbox; a background job sends it and retries failures every 5 minutes, so a broken
 * or unconfigured SMTP server never blocks the accountant or the manager.
 */
@Service
public class StudentMailOutbox {
    static final String EQUIPMENT_SETTLED = "EQUIPMENT_SETTLED";
    static final String COURSE_COMPLETED = "COURSE_COMPLETED";
    private static final String DUE = "status IN ('PENDING','FAILED') AND (attempted_at IS NULL OR attempted_at<?)";

    private final WorkflowData data;
    private final TransactionTemplate transactions;
    private final JavaMailSender sender;
    private final String from;

    public StudentMailOutbox(WorkflowData data, PlatformTransactionManager manager, JavaMailSender sender,
                             @Value("${app.mail.from:}") String from) {
        this.data = data;
        this.transactions = new TransactionTemplate(manager);
        this.sender = sender;
        this.from = from.strip();
    }

    /** Queues the e-mail of one event; returns false when that event already has one. */
    boolean queue(long recipient, String kind, UUID reference, String subject, String body) {
        return data.jdbc.update("""
                INSERT INTO student_mail_outbox(id,recipient_id,kind,reference_id,subject,body)
                SELECT ?,?,?,?,?,? WHERE NOT EXISTS (SELECT 1 FROM student_mail_outbox WHERE kind=? AND reference_id=?)
                """, UUID.randomUUID(), recipient, kind, reference, cut(subject, 200), cut(body, 4000), kind, reference) > 0;
    }

    /** Delivery state of an event's e-mail ({status, attemptedAt, sentAt}), or null when none was queued. */
    Map<String, Object> status(String kind, UUID reference) {
        var found = data.rows("SELECT status,attempted_at,sent_at,created_at FROM student_mail_outbox WHERE kind=? AND reference_id=?", kind, reference);
        return found.isEmpty() ? null : new LinkedHashMap<>(found.get(0));
    }

    public void deliverPending() {
        OffsetDateTime retryBefore = OffsetDateTime.now().minusMinutes(5);
        for (UUID id : data.jdbc.queryForList("SELECT id FROM student_mail_outbox WHERE " + DUE + " ORDER BY created_at,id LIMIT 20",
                UUID.class, retryBefore))
            transactions.executeWithoutResult(transaction -> deliver(id, retryBefore));
    }

    private void deliver(UUID id, OffsetDateTime retryBefore) {
        if (data.rows("SELECT id FROM student_mail_outbox WHERE id=? AND " + DUE + " FOR UPDATE", id, retryBefore).isEmpty()) return;
        var item = data.one("""
                SELECT o.subject,o.body,u.email FROM student_mail_outbox o JOIN m_user u ON u.user_id=o.recipient_id WHERE o.id=?
                """, id);
        boolean sent = false;
        String email = Objects.toString(item.get("email"), "").strip();
        if (!from.isBlank() && !email.isBlank()) {
            var message = new StudentMessage();
            message.setFrom(from);
            message.setTo(email);
            message.setSubject(item.get("subject").toString());
            message.setText(item.get("body").toString());
            try {
                sender.send(message);
                sent = true;
            } catch (MailException ignored) { /* Do not log messages containing learner data. */ }
        }
        data.jdbc.update("UPDATE student_mail_outbox SET status=?,attempted_at=CURRENT_TIMESTAMP,sent_at=? WHERE id=?",
                sent ? "SENT" : "FAILED", sent ? OffsetDateTime.now() : null, id);
    }

    private static String cut(String value, int length) {
        return value.length() <= length ? value : value.substring(0, length - 1) + "…";
    }

    private static final class StudentMessage extends SimpleMailMessage {
        @Override public String toString() { return "StudentEmail[REDACTED]"; }
    }

    @Configuration
    @EnableScheduling
    @Profile("!test & !import")
    static class Schedule {
        private final StudentMailOutbox outbox;
        Schedule(StudentMailOutbox outbox) { this.outbox = outbox; }

        @Scheduled(initialDelay = 15_000, fixedDelay = 30_000)
        void sendQueuedEmails() { outbox.deliverPending(); }
    }
}
