package com.erhms.admin.service;

import com.erhms.user.entity.User;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Component
class AccountDataDeletion {
    private static final String CONTRACTS = "contract_id IN (:contracts)";
    private static final String ENROLLMENTS = "enrollment_id IN (:enrollments)";
    private static final String ADMISSIONS = "consultation_id IN (:admissions)";
    private static final String PAYMENT_SUBMISSIONS = "submitted_by=:user OR " + CONTRACTS
            + " OR incident_id IN (:incidents) OR transaction_id IN (:transactions) OR deposit_transaction_id IN (:transactions)";

    private final NamedParameterJdbcTemplate jdbc;

    AccountDataDeletion(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteRelatedData(User account) {
        var scope = new MapSqlParameterSource()
                .addValue("user", account.id)
                .addValue("email", account.email.strip().toLowerCase(Locale.ROOT))
                .addValue("userTarget", account.id.toString());
        var notificationTargets = new ArrayList<UUID>();

        findIds(scope, notificationTargets, "admissions", """
                SELECT r.id FROM consultation_registrations r
                WHERE NOT EXISTS (SELECT 1 FROM consultation_followups f WHERE f.consultation_id=r.id AND f.profile_student_id<>:user)
                  AND (EXISTS (SELECT 1 FROM consultation_followups f WHERE f.consultation_id=r.id AND f.profile_student_id=:user)
                    OR (NOT EXISTS (SELECT 1 FROM training_contracts c WHERE c.consultation_id=r.id AND c.student_id<>:user)
                      AND (LOWER(TRIM(r.email))=:email
                        OR EXISTS (SELECT 1 FROM training_contracts c WHERE c.consultation_id=r.id AND c.student_id=:user))))
                """);
        findIds(scope, notificationTargets, "contracts", """
                SELECT id FROM training_contracts WHERE student_id=:user
                  OR (student_id IS NULL AND (consultation_id IN (:admissions)
                    OR (consultation_id IS NULL AND LOWER(TRIM(student_email))=:email)))
                """);
        findIds(scope, notificationTargets, "enrollments", "SELECT id FROM training_enrollments WHERE student_id=:user");
        findIds(scope, notificationTargets, "loans", "SELECT id FROM equipment_loans WHERE student_id=:user");
        findIds(scope, notificationTargets, "requests", "SELECT id FROM equipment_requests WHERE student_id=:user");
        findIds(scope, notificationTargets, "incidents", "SELECT id FROM equipment_incidents"
                + " WHERE loan_id IN (:loans) OR replacement_request_id IN (:requests)");
        findIds(scope, notificationTargets, "transactions", "SELECT id FROM financial_transactions WHERE " + CONTRACTS);
        findIds(scope, notificationTargets, "recruitment", "SELECT id FROM recruitment_requests WHERE created_by=:user");
        findIds(scope, notificationTargets, "payments", "SELECT id FROM student_payment_submissions WHERE " + PAYMENT_SUBMISSIONS);
        findIds(scope, notificationTargets, "certificates", "SELECT id FROM training_certificates WHERE student_id=:user OR " + ENROLLMENTS);
        findIds(scope, notificationTargets, "retakes", "SELECT id FROM course_retake_offers WHERE student_id=:user OR " + ENROLLMENTS
                + " OR source_contract_id IN (:contracts) OR new_contract_id IN (:contracts)");
        bind(scope, "targets", notificationTargets.stream().map(UUID::toString).toList());

        var files = filesToCheck(scope);
        deleteOwnedRecords(scope);
        detachStaffReferences(scope);
        files.forEach(this::deleteUnreferencedFile);
    }

    private void deleteOwnedRecords(MapSqlParameterSource scope) {
        execute(scope,
                "DELETE FROM user_notifications WHERE recipient_id=:user OR target_id IN (:targets)"
                        + " OR (target_id=:userTarget AND target_screen IN ('StudentDetail','ClassLearnerDetail','FaceEnrollment'))",
                "DELETE FROM student_mail_outbox WHERE recipient_id=:user OR reference_id IN (:enrollments) OR reference_id IN (:incidents)",
                "DELETE FROM system_audit_log WHERE actor_id=:user OR target_id IN (:targets)"
                        + " OR (target_id=:userTarget AND (action_code LIKE 'ACCOUNT_%'"
                        + " OR action_code IN ('LOGIN','FaceEnrollment','STUDENT_ACCOUNT_CREATE')))",
                "DELETE FROM request_events WHERE actor_id=:user OR request_id IN (:recruitment)",
                "DELETE FROM recruitment_requests WHERE id IN (:recruitment)",
                "DELETE FROM session_check_in_codes WHERE created_by=:user",
                "DELETE FROM self_check_in_attempts WHERE student_id=:user",
                "DELETE FROM face_samples WHERE user_id=:user",
                "DELETE FROM attendance_reminders WHERE student_id=:user",
                "DELETE FROM training_attendance WHERE student_id=:user",
                "DELETE FROM training_grades WHERE " + ENROLLMENTS,
                "DELETE FROM training_certificates WHERE id IN (:certificates)",
                "DELETE FROM course_retake_offers WHERE id IN (:retakes)",
                "DELETE FROM training_enrollments WHERE id IN (:enrollments)",
                "UPDATE training_enrollments SET contract_id=NULL WHERE " + CONTRACTS,
                "DELETE FROM student_payment_submissions WHERE id IN (:payments)",
                "DELETE FROM financial_transactions WHERE id IN (:transactions)",
                "UPDATE financial_transactions SET incident_id=NULL WHERE incident_id IN (:incidents)",
                "DELETE FROM deposit_settlements WHERE " + CONTRACTS,
                "DELETE FROM deposit_refund_requests WHERE " + CONTRACTS,
                "DELETE FROM student_deposit_refund_preferences WHERE " + CONTRACTS,
                "DELETE FROM payment_instructions WHERE " + CONTRACTS,
                "DELETE FROM contract_signing_history WHERE " + CONTRACTS,
                "DELETE FROM equipment_incidents WHERE id IN (:incidents)",
                "UPDATE equipment_requests SET previous_loan_id=NULL WHERE previous_loan_id IN (:loans)",
                // An open loan being deleted does not establish that IT recovered the device.
                """
                UPDATE equipment_assets SET status='MAINTENANCE',version=version+1
                WHERE status='ASSIGNED'
                  AND EXISTS (SELECT 1 FROM equipment_loans l WHERE l.asset_id=equipment_assets.id
                    AND l.id IN (:loans) AND l.return_status IN ('ACTIVE','RETURN_DUE'))
                  AND NOT EXISTS (SELECT 1 FROM equipment_loans l WHERE l.asset_id=equipment_assets.id
                    AND l.id NOT IN (:loans) AND l.return_status IN ('ACTIVE','RETURN_DUE'))
                """,
                "DELETE FROM equipment_loans WHERE id IN (:loans)",
                "UPDATE equipment_loans SET request_id=NULL WHERE request_id IN (:requests)",
                "UPDATE equipment_loans SET contract_id=NULL WHERE " + CONTRACTS,
                "DELETE FROM equipment_requests WHERE id IN (:requests)",
                "DELETE FROM training_contracts WHERE id IN (:contracts)",
                "UPDATE training_contracts SET consultation_id=NULL WHERE " + ADMISSIONS,
                "DELETE FROM admission_profile_documents WHERE " + ADMISSIONS,
                "DELETE FROM consultation_notes WHERE " + ADMISSIONS,
                "DELETE FROM consultation_followups WHERE " + ADMISSIONS,
                "DELETE FROM consultation_registrations WHERE id IN (:admissions)",
                "DELETE FROM student_profiles WHERE user_id=:user",
                "DELETE FROM course_lecturers WHERE lecturer_id=:user");

        jdbc.update("DELETE FROM password_reset_challenges WHERE user_id=:user OR email_key=:emailKey",
                scope.addValue("emailKey", emailKey((String)scope.getValue("email"))));
    }

    private void detachStaffReferences(MapSqlParameterSource scope) {
        execute(scope,
                "UPDATE training_classes SET lecturer_id=NULL,version=version+1 WHERE lecturer_id=:user",
                "UPDATE training_classes SET manager_id=NULL,version=version+1 WHERE manager_id=:user",
                "UPDATE training_courses SET manager_id=NULL WHERE manager_id=:user",
                "UPDATE student_profiles SET manager_id=NULL WHERE manager_id=:user",
                "UPDATE consultation_registrations SET imported_by=NULL WHERE imported_by=:user",
                "UPDATE consultation_followups SET assigned_to=NULL,version=version+1 WHERE assigned_to=:user",
                "UPDATE consultation_followups SET forwarded_by=NULL WHERE forwarded_by=:user",
                "UPDATE consultation_notes SET actor_id=NULL WHERE actor_id=:user",
                "UPDATE admission_profile_documents SET submitted_by=NULL WHERE submitted_by=:user",
                "UPDATE training_contracts SET created_by=NULL WHERE created_by=:user",
                "UPDATE training_contracts SET manager_id=NULL WHERE manager_id=:user",
                "UPDATE training_contracts SET accountant_id=NULL WHERE accountant_id=:user",
                "UPDATE training_contracts SET signature_admissions_id=NULL WHERE signature_admissions_id=:user",
                "UPDATE training_contracts SET signature_submitted_by=NULL WHERE signature_submitted_by=:user",
                "UPDATE training_contracts SET signature_approved_by=NULL WHERE signature_approved_by=:user",
                "UPDATE contract_signing_history SET actor_id=NULL WHERE actor_id=:user",
                "UPDATE student_payment_submissions SET reviewed_by=NULL WHERE reviewed_by=:user",
                "UPDATE financial_transactions SET confirmed_by=NULL WHERE confirmed_by=:user",
                "UPDATE payment_instructions SET created_by=NULL WHERE created_by=:user",
                "UPDATE deposit_settlements SET created_by=NULL WHERE created_by=:user",
                "UPDATE deposit_refund_requests SET requested_by=NULL WHERE requested_by=:user",
                "UPDATE equipment_requests SET requested_by=NULL,version=version+1 WHERE requested_by=:user",
                "UPDATE equipment_loans SET handed_over_by=NULL WHERE handed_over_by=:user",
                "UPDATE equipment_incidents SET reported_by=NULL WHERE reported_by=:user",
                "UPDATE asset_maintenance SET reported_by=NULL WHERE reported_by=:user",
                "UPDATE asset_maintenance SET owner_id=NULL WHERE owner_id=:user",
                "UPDATE face_samples SET created_by=NULL WHERE created_by=:user",
                "UPDATE user_notifications SET sender_id=NULL WHERE sender_id=:user",
                "UPDATE workflow_files SET uploaded_by=NULL WHERE uploaded_by=:user");
    }

    private HashSet<UUID> filesToCheck(MapSqlParameterSource scope) {
        String references = """
                SELECT CAST(id AS VARCHAR) FROM workflow_files WHERE uploaded_by=:user
                UNION ALL SELECT CAST(file_id AS VARCHAR) FROM admission_profile_documents WHERE consultation_id IN (:admissions)
                UNION ALL SELECT CAST(scan_file_id AS VARCHAR) FROM consultation_followups WHERE consultation_id IN (:admissions)
                UNION ALL SELECT CAST(print_file_id AS VARCHAR) FROM training_contracts WHERE id IN (:contracts)
                UNION ALL SELECT CAST(signed_scan_file_id AS VARCHAR) FROM training_contracts WHERE id IN (:contracts)
                UNION ALL SELECT signature_evidence FROM training_contracts WHERE id IN (:contracts)
                UNION ALL SELECT CAST(file_id AS VARCHAR) FROM contract_signing_history WHERE contract_id IN (:contracts)
                UNION ALL SELECT CAST(receipt_file_id AS VARCHAR) FROM student_payment_submissions WHERE id IN (:payments)
                UNION ALL SELECT withdrawal_evidence FROM training_enrollments WHERE id IN (:enrollments)
                UNION ALL SELECT receipt_evidence FROM equipment_loans WHERE id IN (:loans)
                UNION ALL SELECT return_evidence FROM equipment_loans WHERE id IN (:loans)
                UNION ALL SELECT evidence FROM equipment_incidents WHERE id IN (:incidents)
                UNION ALL SELECT evidence FROM financial_transactions WHERE id IN (:transactions)
                UNION ALL SELECT evidence FROM deposit_settlements WHERE contract_id IN (:contracts)
                """;
        var files = new HashSet<UUID>();
        for (String reference : jdbc.queryForList(references, scope, String.class)) {
            if (reference == null) continue;
            String fileId = reference;
            if (reference.startsWith("file:")) {
                int separator = reference.indexOf(':', 5);
                if (separator < 0) continue;
                fileId = reference.substring(5, separator);
            }
            if (fileId.length() != 36) continue;
            try {
                files.add(UUID.fromString(fileId));
            } catch (IllegalArgumentException ignored) {
                // Legacy evidence can be a free-form reference instead of an uploaded file.
            }
        }
        return files;
    }

    private void deleteUnreferencedFile(UUID file) {
        jdbc.update("""
                DELETE FROM workflow_files WHERE id=:file
                  AND NOT EXISTS (SELECT 1 FROM admission_profile_documents WHERE file_id=:file)
                  AND NOT EXISTS (SELECT 1 FROM consultation_followups WHERE scan_file_id=:file)
                  AND NOT EXISTS (SELECT 1 FROM training_contracts WHERE print_file_id=:file OR signed_scan_file_id=:file OR signature_evidence LIKE :ref)
                  AND NOT EXISTS (SELECT 1 FROM contract_signing_history WHERE file_id=:file)
                  AND NOT EXISTS (SELECT 1 FROM student_payment_submissions WHERE receipt_file_id=:file)
                  AND NOT EXISTS (SELECT 1 FROM training_enrollments WHERE withdrawal_evidence LIKE :ref)
                  AND NOT EXISTS (SELECT 1 FROM equipment_loans WHERE receipt_evidence LIKE :ref OR return_evidence LIKE :ref)
                  AND NOT EXISTS (SELECT 1 FROM equipment_incidents WHERE evidence LIKE :ref)
                  AND NOT EXISTS (SELECT 1 FROM financial_transactions WHERE evidence LIKE :ref)
                  AND NOT EXISTS (SELECT 1 FROM deposit_settlements WHERE evidence LIKE :ref)
                """, new MapSqlParameterSource("file", file).addValue("ref", "file:" + file + ":%"));
    }

    private void findIds(MapSqlParameterSource scope, List<UUID> targets, String key, String sql) {
        var ids = jdbc.queryForList(sql, scope, UUID.class);
        bind(scope, key, ids);
        targets.addAll(ids);
    }

    private static void bind(MapSqlParameterSource scope, String key, List<?> values) {
        // IN (NULL) matches no rows, including on databases that reject an empty IN list.
        scope.addValue(key, values.isEmpty() ? Collections.singletonList(null) : values);
    }

    private void execute(MapSqlParameterSource scope, String... statements) {
        for (String statement : statements) jdbc.update(statement, scope);
    }

    private static String emailKey(String email) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(email.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
