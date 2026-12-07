package com.erhms;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FreshDatabaseMigrationTest {
    private static final String PASSWORD = "Demo@123456";
    private static final int LATEST_MIGRATION = 62;

    @Test
    void compensationPaymentUpgradeMovesOnlyUnapprovedOpenReplacementsToDirectPayment() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").target("49").load().migrate();
        UUID waiting, ready, delivered, approved, rejected, settled;
        try (Connection connection = connection(url)) {
            long student = migrationUser(connection, "compensation-student", 3);
            long lecturer = migrationUser(connection, "compensation-lecturer", 2);
            long manager = migrationUser(connection, "compensation-manager", 6);
            long it = migrationUser(connection, "compensation-it", 5);
            UUID course = UUID.fromString("64000000-0000-0000-0000-000000000001");
            UUID clazz = migrationClass(connection, "COMPENSATION-CLASS", course, lecturer, "ACTIVE", 20);
            UUID contract = migrationContract(connection, "COMPENSATION-CONTRACT", student, manager, course, clazz, 1000);
            waiting = migrationReplacement(connection, student, lecturer, it, clazz, contract, "NEW", false, false);
            ready = migrationReplacement(connection, student, lecturer, it, clazz, contract, "READY", false, false);
            delivered = migrationReplacement(connection, student, lecturer, it, clazz, contract, "DELIVERED", false, false);
            approved = migrationReplacement(connection, student, lecturer, it, clazz, contract, "PREPARING", true, false);
            rejected = migrationReplacement(connection, student, lecturer, it, clazz, contract, "REJECTED", false, false);
            settled = migrationReplacement(connection, student, lecturer, it, clazz, contract, "PREPARING", true, true);
        }
        assertEquals(LATEST_MIGRATION - 49, flyway(url).migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertTrue(columnNames(connection, "student_payment_submissions").contains("incident_id"));
            assertEquals(2, scalarLong(connection, "SELECT COUNT(*) FROM equipment_incidents WHERE replacement_payment_required=TRUE"));
            for (UUID incident : List.of(waiting, ready)) {
                assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM equipment_incidents WHERE replacement_payment_required=TRUE AND id='"+incident+"' AND compensation_due=5000000"));
            }
            for (UUID incident : List.of(delivered, approved, rejected, settled)) {
                assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM equipment_incidents WHERE replacement_payment_required=FALSE AND id='"+incident+"' AND compensation_due=5000000"));
            }
            for (UUID incident : List.of(approved, settled)) {
                assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM equipment_incidents WHERE id='"+incident+"' AND approval_reference='Historical deposit approval' AND approved_amount=5000000"));
            }
            assertEquals(0, scalarLong(connection, "SELECT COUNT(*) FROM student_payment_submissions"));
            assertEquals(0, scalarLong(connection, "SELECT COUNT(*) FROM financial_transactions"));
        }
        assertEquals(0, flyway(url).migrate().migrationsExecuted);
    }

    private static UUID migrationReplacement(Connection connection, long student, long lecturer, long it,
                                              UUID clazz, UUID contract, String requestStatus,
                                              boolean approved, boolean settled) throws SQLException {
        UUID asset = UUID.randomUUID(), loan = UUID.randomUUID(), request = UUID.randomUUID(), incident = UUID.randomUUID();
        execute(connection, "INSERT INTO equipment_assets(id,code,name,status) VALUES (?,?,'Historical device','RETIRED')",
                asset, asset.toString());
        execute(connection, """
                INSERT INTO equipment_loans(id,asset_id,student_id,class_id,contract_id,return_status,return_outcome,returned_at)
                VALUES (?,?,?,?,?,'RETURNED','LOST_EQUIPMENT',CURRENT_TIMESTAMP)
                """, loan, asset, student, clazz, contract);
        execute(connection, """
                INSERT INTO equipment_requests(id,requested_by,class_id,student_id,title,quantity,status,request_type,previous_loan_id)
                VALUES (?,?,?,?,'Historical loss report',1,?,'LOST_REPLACEMENT',?)
                """, request, lecturer, clazz, student, requestStatus, loan);
        execute(connection, """
                INSERT INTO equipment_incidents(id,asset_id,reported_by,description,status,compensation_due,loan_id,
                    replacement_request_id,damage_percent,approval_reference,approved_amount,settled_at)
                VALUES (?,?,?,'Historical loss assessment',?,5000000,?,?,100,?,?,?)
                """, incident, asset, it, settled ? "RESOLVED" : "IN_PROGRESS", loan, request,
                approved ? "Historical deposit approval" : null, approved ? 5000000 : null,
                settled ? OffsetDateTime.parse("2026-11-15T10:00:00+07:00") : null);
        return incident;
    }

    @Test
    void courseCompletionUpgradeKeepsLearnersWhoAlreadyCompletedAndLetsTheOthersFinishUnderTheNewRule() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").target("53").load().migrate();
        UUID certified = UUID.randomUUID(), closed = UUID.randomUUID(), passedOnly = UUID.randomUUID(), failed = UUID.randomUUID();
        OffsetDateTime passedAt = OffsetDateTime.parse("2026-11-20T03:00:00Z"), closedAt = OffsetDateTime.parse("2026-10-05T03:00:00Z");
        try (Connection connection = connection(url)) {
            long lecturer = migrationUser(connection, "completion-lecturer", 2);
            UUID clazz = migrationClass(connection, "COMPLETION-CLASS", UUID.fromString("64000000-0000-0000-0000-000000000001"), lecturer, "ACTIVE", 20);
            long first = migrationUser(connection, "completion-certified", 3), second = migrationUser(connection, "completion-closed", 3);
            long third = migrationUser(connection, "completion-passed", 3), fourth = migrationUser(connection, "completion-failed", 3);
            execute(connection, "INSERT INTO training_enrollments(id,class_id,student_id,status,academic_completed_at) VALUES (?,?,?,'ACTIVE',?)", certified, clazz, first, passedAt);
            execute(connection, "INSERT INTO training_certificates(id,enrollment_id,student_id,certificate_number,verification_code,student_name,course_name,signer_title,center_name,completed_on) VALUES (?,?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(), certified, first, "BKV-2026-00001", "ABCDEFGHJKMN", "Học viên đã có chứng chỉ", "Khóa học", "Quản lý đào tạo", "Trung tâm", java.sql.Date.valueOf("2026-11-20"));
            execute(connection, "INSERT INTO training_enrollments(id,class_id,student_id,status,closure_outcome,closed_at) VALUES (?,?,?,'COMPLETED','COMPLETED',?)", closed, clazz, second, closedAt);
            execute(connection, "INSERT INTO training_enrollments(id,class_id,student_id,status,academic_completed_at) VALUES (?,?,?,'ACTIVE',?)", passedOnly, clazz, third, passedAt);
            execute(connection, "INSERT INTO training_enrollments(id,class_id,student_id,status,closure_outcome,closed_at,academic_failed_at) VALUES (?,?,?,'COMPLETED','FAILED',?,?)", failed, clazz, fourth, closedAt, closedAt);
        }
        assertEquals(LATEST_MIGRATION - 53, flyway(url).migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM training_enrollments WHERE id='" + certified + "' AND course_completed_at=academic_completed_at"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM training_enrollments WHERE id='" + closed + "' AND course_completed_at=closed_at"));
            // A passing grade alone is no longer a completion: returning devices and settling money come first.
            assertEquals(2, scalarLong(connection, "SELECT COUNT(*) FROM training_enrollments WHERE id IN ('" + passedOnly + "','" + failed + "') AND course_completed_at IS NULL"));
            assertEquals(0, scalarLong(connection, "SELECT COUNT(*) FROM student_mail_outbox"));
        }
        assertEquals(0, flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void trainingClosureMovesFromItSupportToTheLearnerManager() throws Exception {
        String url = databaseUrl();
        String closure = "('ListTrainingClosure','TrainingClosureDetail','TrainingClosureDetail_Ready','TrainingClosureDetail_Withdrawal')";
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").target("61").load().migrate();
        long revision;
        try (Connection c = connection(url)) {
            assertEquals(4, scalarLong(c, "SELECT COUNT(*) FROM role_function WHERE role_id=5 AND function_code IN " + closure));
            // A grant the manager lost is restored, the other grants stay as they are.
            execute(c, "DELETE FROM role_function WHERE role_id=6 AND function_code='ListTrainingClosure'");
            revision = scalarLong(c, "SELECT version FROM permission_revision WHERE id=1");
        }
        assertEquals(LATEST_MIGRATION - 61, flyway(url).migrate().migrationsExecuted);
        try (Connection c = connection(url)) {
            assertEquals(0, scalarLong(c, "SELECT COUNT(*) FROM role_function WHERE role_id=5 AND function_code IN " + closure));
            assertEquals(4, scalarLong(c, "SELECT COUNT(*) FROM role_function WHERE role_id=6 AND function_code IN " + closure));
            assertEquals(1, scalarLong(c, "SELECT COUNT(*) FROM role_function WHERE function_code='RecordWithdrawal'"));
            assertEquals(6, scalarLong(c, "SELECT role_id FROM role_function WHERE function_code='RecordWithdrawal'"));
            assertEquals(revision + 1, scalarLong(c, "SELECT version FROM permission_revision WHERE id=1"));
        }
        assertEquals(0, flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void faceEnrollmentUpgradeTransfersRegistrationAndPreservesLegacySamples() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").target("48").load().migrate();
        long student;
        long lecturer;
        long revision;
        long otherGrants;
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        try (Connection connection = connection(url)) {
            student = migrationUser(connection, "legacy-face-student", 3);
            lecturer = migrationUser(connection, "legacy-face-lecturer", 2);
            byte[] descriptor = new byte[512];
            byte[] photo = new byte[]{1, 2, 3};
            for (UUID id : List.of(first, second)) {
                execute(connection, "INSERT INTO face_samples(id,user_id,descriptor,photo,source,created_by) VALUES (?,?,?,?,'UPLOAD',?)",
                        id, student, descriptor, photo, lecturer);
            }
            revision = scalarLong(connection, "SELECT version FROM permission_revision WHERE id=1");
            otherGrants = scalarLong(connection, "SELECT COUNT(*) FROM role_function WHERE function_code<>'FaceEnrollment'");
        }
        assertEquals(LATEST_MIGRATION - 48, flyway(url).migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM role_function WHERE function_code='FaceEnrollment'"));
            assertEquals(7, scalarLong(connection, "SELECT role_id FROM role_function WHERE function_code='FaceEnrollment'"));
            assertEquals(otherGrants - 44, scalarLong(connection, "SELECT COUNT(*) FROM role_function WHERE function_code<>'FaceEnrollment'"));
            assertEquals(revision +6, scalarLong(connection, "SELECT version FROM permission_revision WHERE id=1"));
            assertEquals(2, scalarLong(connection, "SELECT COUNT(*) FROM face_samples WHERE user_id=" + student
                    + " AND created_by=" + lecturer + " AND id IN ('" + first + "','" + second + "')"));
        }
        assertEquals(0, flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void confirmsExistingPaidClassReservationsWithoutChangingPaymentsOrReassigningStudents() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").target("32").load().migrate();
        UUID course = UUID.fromString("64000000-0000-0000-0000-000000000001");
        UUID otherCourse = UUID.fromString("64000000-0000-0000-0000-000000000002");
        UUID currentEnrollment = UUID.randomUUID(), withdrawnEnrollment = UUID.randomUUID();
        long earlierPaymentCount;
        try (Connection connection = connection(url)) {
            long manager = scalarLong(connection, "SELECT user_id FROM m_user WHERE email='manager@erhms.local'");
            long lecturer = migrationUser(connection, "backfill-lecturer", 2);
            UUID reserved = migrationClass(connection, "RESERVED-SEAT", course, lecturer, "PLANNED", 1);
            UUID open = migrationClass(connection, "OPEN-CLASS", course, lecturer, "ACTIVE", 20);
            UUID other = migrationClass(connection, "OTHER-CLASS", course, lecturer, "ACTIVE", 20);
            UUID closed = migrationClass(connection, "CLOSED-CLASS", course, lecturer, "COMPLETED", 20);
            UUID overcrowded = migrationClass(connection, "OVER-CAPACITY", course, lecturer, "ACTIVE", 1);

            long paidStudent = migrationUser(connection, "paid", 3);
            UUID paid = migrationContract(connection, "BACKFILL-PAID", paidStudent, manager, course, reserved, 1000);
            recordMigrationPayment(connection, paid, "TUITION", 400, "CONFIRMED");
            recordMigrationPayment(connection, paid, "TUITION", 600, "CONFIRMED");

            long signedStudent = migrationUser(connection, "signed-paid", 3);
            UUID signed = migrationContract(connection, "BACKFILL-SIGNED", signedStudent, manager, course, open, 1000);
            execute(connection, "UPDATE training_contracts SET status='SIGNED',signature_approved_at=NULL WHERE id=?", signed);
            recordMigrationPayment(connection, signed, "TUITION", 1000, "CONFIRMED");

            migrationContract(connection, "BACKFILL-ZERO-ACTIVE", migrationUser(connection, "zero-active", 3), manager, course, open, 0);
            UUID zeroSigned = migrationContract(connection, "BACKFILL-ZERO-SIGNED", migrationUser(connection, "zero-signed", 3), manager, course, open, 0);
            execute(connection, "UPDATE training_contracts SET status='SIGNED' WHERE id=?", zeroSigned);

            UUID partial = migrationContract(connection, "BACKFILL-PARTIAL", migrationUser(connection, "partial", 3), manager, course, open, 1000);
            recordMigrationPayment(connection, partial, "TUITION", 400, "CONFIRMED");
            recordMigrationPayment(connection, partial, "TUITION", 600, "PENDING");
            recordMigrationPayment(connection, partial, "TUITION", 600, "MISMATCH");
            recordMigrationPayment(connection, partial, "DEPOSIT", 200, "CONFIRMED");

            UUID noClass = migrationContract(connection, "BACKFILL-NO-CLASS", migrationUser(connection, "no-class", 3), manager, course, null, 1000);
            recordMigrationPayment(connection, noClass, "TUITION", 1000, "CONFIRMED");

            long assignedStudent = migrationUser(connection, "assigned", 3);
            UUID alreadyAssigned = migrationContract(connection, "BACKFILL-ASSIGNED", assignedStudent, manager, course, open, 1000);
            recordMigrationPayment(connection, alreadyAssigned, "TUITION", 1000, "CONFIRMED");
            execute(connection, "INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",
                    currentEnrollment, other, assignedStudent);

            long withdrawnStudent = migrationUser(connection, "withdrawn", 3);
            UUID withdrawn = migrationContract(connection, "BACKFILL-WITHDRAWN", withdrawnStudent, manager, course, open, 1000);
            recordMigrationPayment(connection, withdrawn, "TUITION", 1000, "CONFIRMED");
            execute(connection, "INSERT INTO training_enrollments(id,class_id,student_id,contract_id,status) VALUES (?,?,?,?,'WITHDRAWN')",
                    withdrawnEnrollment, open, withdrawnStudent, withdrawn);

            UUID closedClassContract = migrationContract(connection, "BACKFILL-CLOSED", migrationUser(connection, "closed", 3), manager, course, closed, 1000);
            recordMigrationPayment(connection, closedClassContract, "TUITION", 1000, "CONFIRMED");
            UUID wrongCourse = migrationContract(connection, "BACKFILL-WRONG-COURSE", migrationUser(connection, "wrong-course", 3), manager, otherCourse, open, 1000);
            recordMigrationPayment(connection, wrongCourse, "TUITION", 1000, "CONFIRMED");

            long lockedStudent = migrationUser(connection, "locked", 3);
            execute(connection, "UPDATE m_user SET account_locked=TRUE WHERE user_id=?", lockedStudent);
            UUID locked = migrationContract(connection, "BACKFILL-LOCKED", lockedStudent, manager, course, open, 1000);
            recordMigrationPayment(connection, locked, "TUITION", 1000, "CONFIRMED");

            long competingStudent = migrationUser(connection, "competing", 3);
            UUID competingFirst = migrationContract(connection, "BACKFILL-COMPETING-FIRST", competingStudent, manager, course, open, 1000);
            UUID competingSecond = migrationContract(connection, "BACKFILL-COMPETING-SECOND", competingStudent, manager, course, other, 1000);
            recordMigrationPayment(connection, competingFirst, "TUITION", 1000, "CONFIRMED");
            recordMigrationPayment(connection, competingSecond, "TUITION", 1000, "CONFIRMED");

            UUID noHandoff = migrationContract(connection, "BACKFILL-NO-HANDOFF", migrationUser(connection, "no-handoff", 3), manager, course, open, 1000);
            execute(connection, "UPDATE training_contracts SET handed_over_at=NULL WHERE id=?", noHandoff);
            recordMigrationPayment(connection, noHandoff, "TUITION", 1000, "CONFIRMED");

            UUID overCapacity = migrationContract(connection, "BACKFILL-OVER-CAPACITY", migrationUser(connection, "over-capacity", 3), manager, course, overcrowded, 1000);
            recordMigrationPayment(connection, overCapacity, "TUITION", 1000, "CONFIRMED");
            execute(connection, "INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",
                    UUID.randomUUID(), overcrowded, migrationUser(connection, "legacy-seat", 3));
            earlierPaymentCount = scalarLong(connection, "SELECT COUNT(*) FROM financial_transactions");
        }

        Flyway tuitionBackfill = Flyway.configure().dataSource(url,"sa","")
                .locations("classpath:db/migration").target("33").load();
        assertEquals(1, tuitionBackfill.migrate().migrationsExecuted);
        assertEquals(0, tuitionBackfill.migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(Set.of("BACKFILL-PAID", "BACKFILL-SIGNED", "BACKFILL-ZERO-ACTIVE"), names(connection, """
                    SELECT contract.code
                    FROM training_enrollments enrollment JOIN training_contracts contract ON contract.id=enrollment.contract_id
                    WHERE enrollment.status='ACTIVE'
                    """));
            assertEquals(1, scalarLong(connection, """
                    SELECT COUNT(*) FROM training_enrollments enrollment
                    JOIN training_contracts contract ON contract.id=enrollment.contract_id
                    JOIN training_classes classroom ON classroom.id=enrollment.class_id
                    WHERE contract.code='BACKFILL-PAID' AND classroom.code='RESERVED-SEAT' AND classroom.capacity=1 AND classroom.version=1
                      AND enrollment.student_id=contract.student_id AND enrollment.class_id=contract.class_id
                      AND enrollment.status='ACTIVE' AND enrollment.assignment_status='CONFIRMED'
                    """));
            assertEquals(6, scalarLong(connection, "SELECT COUNT(*) FROM training_enrollments"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM training_enrollments WHERE id='"+currentEnrollment+"' AND status='ACTIVE' AND contract_id IS NULL"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM training_enrollments WHERE id='"+withdrawnEnrollment+"' AND status='WITHDRAWN'"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM training_contracts WHERE code='BACKFILL-SIGNED' AND status='ACTIVE' AND version=1"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM training_contracts WHERE code='BACKFILL-ZERO-SIGNED' AND status='SIGNED' AND version=0"));
            assertEquals(earlierPaymentCount, scalarLong(connection, "SELECT COUNT(*) FROM financial_transactions"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM financial_transactions WHERE status='PENDING'"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM financial_transactions WHERE status='MISMATCH'"));
            assertEquals(3, scalarLong(connection, "SELECT COUNT(*) FROM user_notifications WHERE target_screen='TimeTable_Student'"));
            assertEquals(3, scalarLong(connection, "SELECT COUNT(*) FROM user_notifications WHERE target_screen='ClassDetail'"));
        }
    }

    private static long migrationUser(Connection connection, String label, long roleId) throws SQLException {
        String email = label+"@backfill.test";
        execute(connection, "INSERT INTO m_user(email,password_hash,full_name,role_id) VALUES (?,'fixture',?,?)", email, label, roleId);
        return scalarLong(connection, "SELECT user_id FROM m_user WHERE email='"+email+"'");
    }

    private static UUID migrationClass(Connection connection, String code, UUID course, long lecturer, String status, int capacity) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(connection, """
                INSERT INTO training_classes(id,code,name,course_id,lecturer_id,status,capacity,starts_on,ends_on)
                VALUES (?,?,?,?,?,?,?,DATE '2030-01-07',DATE '2030-04-24')
                """, id, code, code, course, lecturer, status, capacity);
        return id;
    }

    private static UUID migrationContract(Connection connection, String code, long student, long manager, UUID course, UUID classroom, int tuition) throws SQLException {
        UUID id = UUID.randomUUID();
        execute(connection, """
                INSERT INTO training_contracts(id,code,student_id,manager_id,course_id,class_id,status,tuition_due,deposit_due,handed_over_at,signature_approved_at)
                VALUES (?,?,?,?,?,?,'ACTIVE',?,200,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """, id, code, student, manager, course, classroom, tuition);
        return id;
    }

    private static void recordMigrationPayment(Connection connection, UUID contract, String kind, int amount, String status) throws SQLException {
        execute(connection, """
                INSERT INTO financial_transactions(id,contract_id,kind,amount,status,confirmed_at)
                VALUES (?,?,?,?,?,?)
                """, UUID.randomUUID(), contract, kind, amount, status,
                status.equals("CONFIRMED") ? OffsetDateTime.parse("2029-12-10T10:00:00+07:00") : null);
    }

    @Test
    void equipmentTypesBackfillInventoryFromNamesWhilePreservingExistingLinks() throws Exception {
        String url=databaseUrl();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("37").load().migrate();
        UUID knownType=UUID.randomUUID(), legacyRequest=UUID.randomUUID();
        try(Connection c=connection(url)){
            execute(c,"INSERT INTO m_equipment_group(id,code,name,name_key) VALUES (?,'T-KNOWN','Loại cũ','loại cũ')",knownType);
            execute(c,"INSERT INTO equipment_assets(id,code,name,status,equipment_group_id) VALUES (?,'T-LINKED','Tên khác','AVAILABLE',?)",UUID.randomUUID(),knownType);
            execute(c,"INSERT INTO equipment_assets(id,code,name,status) VALUES (?,'T-FIRST','Bộ Kít','AVAILABLE'),(?,'T-SECOND',' bộ kít ','ASSIGNED')",
                    UUID.randomUUID(),UUID.randomUUID());
            execute(c,"INSERT INTO equipment_assets(id,code,name,status) VALUES (?,'T-LONG',?,'AVAILABLE')",UUID.randomUUID(),"A".repeat(160));
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");
            execute(c,"INSERT INTO equipment_requests(id,requested_by,title,quantity,status) VALUES (?,?,'Yêu cầu cũ',1,'NEW')",legacyRequest,actor);
        }
        assertEquals(LATEST_MIGRATION - 37,flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(DISTINCT equipment_group_id) FROM equipment_assets WHERE code IN ('T-FIRST','T-SECOND')"));
            assertEquals(2,scalarLong(c,"SELECT COUNT(*) FROM equipment_assets a JOIN m_equipment_group g ON g.id=a.equipment_group_id WHERE a.code IN ('T-FIRST','T-SECOND') AND g.name_key='bộ kít'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM equipment_assets WHERE code='T-LINKED' AND equipment_group_id='"+knownType+"'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM equipment_assets a JOIN m_equipment_group g ON g.id=a.equipment_group_id WHERE a.code='T-LONG' AND LENGTH(g.name)=160"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM equipment_requests WHERE id='"+legacyRequest+"' AND equipment_group_id IS NULL AND status='NEW'"));
        }
    }

    @Test
    void retiringEquipmentCataloguesRemovesTheirGrantsWithoutDeletingHistoricalReferences()throws Exception{
        String url=databaseUrl();UUID group=UUID.randomUUID(),location=UUID.randomUUID(),asset=UUID.randomUUID(),request=UUID.randomUUID();long revision,otherGrants;
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("30").load().migrate();
        try(Connection c=connection(url)){
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");revision=scalarLong(c,"SELECT version FROM permission_revision WHERE id=1");
            otherGrants=scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code NOT IN ('ListEquipmentGroup','AddEquipmentGroup','EditEquipmentGroup','ListStorageLocation','AddStorageLocation','EditStorageLocation')");
            execute(c,"INSERT INTO m_equipment_group(id,code,name,name_key) VALUES (?,'OLD-GROUP','Historical group','historical group')",group);
            execute(c,"INSERT INTO m_storage_location(id,code,name,name_key) VALUES (?,'OLD-LOCATION','Historical location','historical location')",location);
            execute(c,"INSERT INTO equipment_assets(id,code,name,status,category,location,equipment_group_id,storage_location_id) VALUES (?,'OLD-ASSET','Historical asset','AVAILABLE','Original group label','Original location label',?,?)",asset,group,location);
            execute(c,"INSERT INTO equipment_requests(id,requested_by,title,quantity,status,group_name,equipment_group_id) VALUES (?,?,'Historical request',2,'NEW','Original request group',?)",request,actor,group);
        }
        assertEquals(LATEST_MIGRATION - 30, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code IN ('ListEquipmentGroup','AddEquipmentGroup','EditEquipmentGroup','ListStorageLocation','AddStorageLocation','EditStorageLocation')"));
            assertEquals(6,scalarLong(c,"SELECT COUNT(*) FROM m_function WHERE function_code IN ('ListEquipmentGroup','AddEquipmentGroup','EditEquipmentGroup','ListStorageLocation','AddStorageLocation','EditStorageLocation')"));
            assertEquals(otherGrants-37,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code NOT IN ('ListEquipmentGroup','AddEquipmentGroup','EditEquipmentGroup','ListStorageLocation','AddStorageLocation','EditStorageLocation')"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code='StudentRetake'"));
            assertEquals(revision+12,scalarLong(c,"SELECT version FROM permission_revision WHERE id=1"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM equipment_assets WHERE id='"+asset+"' AND category='Original group label' AND location='Original location label' AND equipment_group_id='"+group+"' AND storage_location_id='"+location+"' AND status='AVAILABLE' AND version=0"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM equipment_requests WHERE id='"+request+"' AND group_name='Original request group' AND equipment_group_id='"+group+"' AND title='Historical request' AND quantity=2 AND status='NEW'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM m_equipment_group WHERE id='"+group+"' AND name='Historical group'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM m_storage_location WHERE id='"+location+"' AND name='Historical location'"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void fixedCourseUpgradeAddsOnlyTheFourProgramsAndPreservesExistingClassesAndContracts()throws Exception{
        String url=databaseUrl();UUID legacy=UUID.randomUUID(),cl=UUID.randomUUID(),contract=UUID.randomUUID();long revision,usersBefore;
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("29").load().migrate();
        try(Connection c=connection(url)){
            long manager=scalarLong(c,"SELECT user_id FROM m_user WHERE email='manager@erhms.local'");revision=scalarLong(c,"SELECT version FROM permission_revision WHERE id=1");usersBefore=scalarLong(c,"SELECT COUNT(*) FROM m_user");
            execute(c,"INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,'LEGACY-CATALOG','Legacy negotiated program','Điện',3,10,900,'Legacy objectives','OPEN',?,12)",legacy,manager);
            execute(c,"INSERT INTO training_classes(id,code,name,course_id,manager_id,starts_on,ends_on,status,total_sessions,capacity) VALUES (?,'LEGACY-CATALOG-CLASS','Legacy class',?,?,DATE '2026-01-01',DATE '2026-04-30','ACTIVE',10,12)",cl,legacy,manager);
            execute(c,"INSERT INTO training_contracts(id,code,course_id,class_id,student_id,manager_id,status,tuition_due,registered_course_name) VALUES (?,'LEGACY-CATALOG-CONTRACT',?,?,?,?,'SIGNED',850,'Historical signed title')",contract,legacy,cl,manager,manager);
        }
        assertEquals(LATEST_MIGRATION - 29, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(4,scalarLong(c,"SELECT COUNT(*) FROM training_courses WHERE fixed_catalog=TRUE AND manager_id IS NULL"));
            String[] names={"Sửa chữa máy tính Laptop chuyên nghiệp","Sửa chữa máy tính PC & máy in","Sửa chữa Điện tử","Sửa chữa Điện lạnh & Inverter"};int[] months={4,4,6,6};long[] fees={14200000,13000000,11480000,21900000};
            for(int index=0;index<names.length;index++)assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_courses WHERE fixed_catalog=TRUE AND name='"+names[index]+"' AND duration_months="+months[index]+" AND tuition_fee="+fees[index]+" AND code='"+new String[]{"LT","PC","DT","DL"}[index]+"' AND status='OPEN'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_courses WHERE id='"+legacy+"' AND fixed_catalog=FALSE AND name='Legacy negotiated program' AND tuition_fee=900 AND total_sessions=10 AND class_capacity=12"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_classes WHERE id='"+cl+"' AND course_id='"+legacy+"' AND plan_fixed=FALSE AND status='ACTIVE' AND total_sessions=10 AND capacity=12"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+contract+"' AND course_id='"+legacy+"' AND class_id='"+cl+"' AND tuition_due=850 AND registered_course_name='Historical signed title' AND status='SIGNED'"));
            assertEquals(usersBefore,scalarLong(c,"SELECT COUNT(*) FROM m_user"));assertEquals(revision+13,scalarLong(c,"SELECT version FROM permission_revision WHERE id=1"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=1 AND function_code='CourseSchedules'"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code IN ('ListProfession','AddProfession','EditProfession','ListCourse','AddCourse','EditCourse','CourseDetail')"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=1 AND function_code='ListClass'"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void annualClassPlanUpgradePreservesLegacyCalendarsAndTransfersClassCreationToManager()throws Exception{
        String url=databaseUrl();UUID course=UUID.randomUUID(),planned=UUID.randomUUID(),undated=UUID.randomUUID(),session=UUID.randomUUID(),contract=UUID.randomUUID();long revision;
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("28").load().migrate();
        try(Connection c=connection(url)){
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");revision=scalarLong(c,"SELECT version FROM permission_revision WHERE id=1");
            execute(c,"INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,'LEGACY-PLAN-COURSE','Legacy course','Điện',4,10,1000,'Original objectives','OPEN',?,15)",course,actor);
            execute(c,"INSERT INTO training_classes(id,code,name,course_id,manager_id,starts_on,ends_on,status,total_sessions,capacity) VALUES (?,'LEGACY-YEAR-CLASS','Legacy class',?,?,DATE '2026-01-01',DATE '2026-04-30','ACTIVE',10,15)",planned,course,actor);
            execute(c,"INSERT INTO training_classes(id,code,name,status,total_sessions) VALUES (?,'LEGACY-UNDATED-CLASS','Undated class','PLANNED',1)",undated);
            execute(c,"INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room) VALUES (?,?,'Historical session',TIMESTAMP WITH TIME ZONE '2026-01-05 08:00:00+07:00',TIMESTAMP WITH TIME ZONE '2026-01-05 10:00:00+07:00','Original room')",session,planned);
            execute(c,"INSERT INTO training_contracts(id,code,course_id,student_id,status,tuition_due,terms) VALUES (?,'LEGACY-PLAN-CONTRACT',?,?,'SIGNED',1000,'Agreed terms')",contract,course,actor);
        }
        assertEquals(LATEST_MIGRATION - 28, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_classes WHERE id='"+planned+"' AND plan_year=2026 AND plan_fixed=FALSE AND status='ACTIVE' AND total_sessions=10 AND capacity=15 AND starts_on=DATE '2026-01-01' AND ends_on=DATE '2026-04-30' AND weekdays IS NULL AND classroom_id IS NULL"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_classes WHERE id='"+undated+"' AND plan_year IS NULL AND plan_fixed=FALSE"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_sessions WHERE class_id='"+planned+"' AND id='"+session+"' AND title='Historical session' AND room='Original room'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+contract+"' AND class_id IS NULL AND status='SIGNED' AND tuition_due=1000 AND terms='Agreed terms'"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM training_enrollments WHERE contract_id='"+contract+"'"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id<>1 AND function_code IN ('EditClass','TimeTable_EditSession','TimeTable_Conflict')"));
            assertEquals(5,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=1 AND function_code IN ('ListClass','ClassDetail','AddClass','EditClass','TimeTable_Manager','TimeTable_EditSession','TimeTable_Conflict')"));
            assertEquals(3,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=6 AND function_code IN ('ListClass','ClassDetail','TimeTable_Manager')"));
            assertEquals(6,scalarLong(c,"SELECT role_id FROM role_function WHERE function_code='AddClass'"));
            assertEquals(revision+14,scalarLong(c,"SELECT version FROM permission_revision WHERE id=1"));
            assertIntegrityViolation(c,"UPDATE training_contracts SET class_id='"+UUID.randomUUID()+"' WHERE id='"+contract+"'");
            assertIntegrityViolation(c,"UPDATE training_classes SET plan_fixed=TRUE WHERE id='"+planned+"'");
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void combinedPaymentUpgradePreservesHistoricalBillsAndBackfillsTheirOriginalAllocations()throws Exception{
        String url=databaseUrl();UUID contract=UUID.randomUUID(),pending=UUID.randomUUID(),confirmed=UUID.randomUUID(),mismatch=UUID.randomUUID(),transaction=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("27").load().migrate();
        try(Connection c=connection(url)){
            execute(c,"ALTER TABLE student_payment_submissions ADD CONSTRAINT ck_payment_kind_required CHECK(kind IS NOT NULL)");
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");
            execute(c,"INSERT INTO training_contracts(id,code,student_id,status,tuition_due,deposit_due) VALUES (?,'BEFORE-COMBINED-PAYMENT',?,'SIGNED',1000,200)",contract,actor);
            execute(c,"INSERT INTO financial_transactions(id,contract_id,kind,amount,status,bank_reference,memo) VALUES (?,?,'DEPOSIT',200,'CONFIRMED','LEGACY-DEPOSIT-BANK','Legacy confirmed bank memo')",transaction,contract);
            UUID[] bills={pending,confirmed,mismatch};String[] kinds={"TUITION","DEPOSIT","TUITION"};int[] amounts={400,200,100};
            for(int i=0;i<bills.length;i++){
                UUID file=UUID.randomUUID();
                execute(c,"INSERT INTO workflow_files(id,uploaded_by,filename,content_type,file_size,file_data,upload_screen) VALUES (?,?,'legacy.pdf','application/pdf',5,?,'TuitionDetail_Student')",file,actor,new byte[]{37,80,68,70,45});
                execute(c,"INSERT INTO student_payment_submissions(id,contract_id,kind,amount,transfer_memo,paid_on,payer_name,receipt_file_id,submitted_by,receiving_bank_code,receiving_bank_bin,receiving_bank_name,receiving_account_number,receiving_account_holder,version) VALUES (?,?,?,?,?,DATE '2026-11-01','Legacy learner',?,?,'BIDV','970418','Historical receiving bank','3419120803','NGUYEN ANH DUC',7)",bills[i],contract,kinds[i],amounts[i],"LEGACY-"+kinds[i]+"-"+i,file,actor);
            }
            execute(c,"UPDATE student_payment_submissions SET status='CONFIRMED',transaction_id=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,review_note='Previously verified',statement_bank_reference='LEGACY-DEPOSIT-BANK',statement_amount=200 WHERE id=?",transaction,actor,confirmed);
            execute(c,"UPDATE student_payment_submissions SET status='MISMATCH',reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,review_note='Historical mismatch' WHERE id=?",actor,mismatch);
        }
        assertEquals(LATEST_MIGRATION - 27, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM student_payment_submissions WHERE id='"+pending+"' AND status='PENDING' AND tuition_amount=400 AND deposit_amount=0 AND transfer_memo='LEGACY-TUITION-0' AND version=7 AND transaction_id IS NULL AND deposit_transaction_id IS NULL"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM student_payment_submissions WHERE id='"+confirmed+"' AND status='CONFIRMED' AND tuition_amount=0 AND deposit_amount=200 AND transfer_memo='LEGACY-DEPOSIT-1' AND version=7 AND transaction_id='"+transaction+"' AND deposit_transaction_id IS NULL AND statement_bank_reference='LEGACY-DEPOSIT-BANK' AND review_note='Previously verified'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM student_payment_submissions WHERE id='"+mismatch+"' AND status='MISMATCH' AND tuition_amount=100 AND deposit_amount=0 AND transfer_memo='LEGACY-TUITION-2' AND review_note='Historical mismatch' AND version=7"));
            assertEquals(3,scalarLong(c,"SELECT COUNT(*) FROM student_payment_submissions WHERE receiving_bank_name='Historical receiving bank' AND receiving_account_number='3419120803' AND paid_on=DATE '2026-11-01'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM financial_transactions WHERE contract_id='"+contract+"'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM financial_transactions WHERE id='"+transaction+"' AND kind='DEPOSIT' AND amount=200 AND status='CONFIRMED' AND bank_reference='LEGACY-DEPOSIT-BANK' AND memo='Legacy confirmed bank memo'"));
            assertIntegrityViolation(c,"UPDATE student_payment_submissions SET deposit_amount=1 WHERE id='"+pending+"'");
            assertIntegrityViolation(c,"UPDATE student_payment_submissions SET kind='COMBINED' WHERE id='"+pending+"'");
            execute(c,"UPDATE student_payment_submissions SET kind='COMBINED',tuition_amount=350,deposit_amount=50 WHERE id=?",pending);
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM student_payment_submissions WHERE id='"+pending+"' AND kind='COMBINED' AND amount=400 AND tuition_amount=350 AND deposit_amount=50"));
            assertIntegrityViolation(c,"UPDATE student_payment_submissions SET tuition_amount=349.5,deposit_amount=50.5 WHERE id='"+pending+"'");
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM information_schema.table_constraints WHERE LOWER(table_name)='student_payment_submissions' AND LOWER(constraint_name)='ck_payment_kind_required'"));
            assertIntegrityViolation(c,"UPDATE student_payment_submissions SET kind=NULL WHERE id='"+pending+"'");
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void studentPaymentUpgradeAssignsUniqueMemosWithoutCreditingExistingContracts()throws Exception{
        String url=databaseUrl();UUID first=UUID.randomUUID(),second=UUID.randomUUID(),transaction=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("26").load().migrate();
        try(Connection c=connection(url)){
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");
            execute(c,"INSERT INTO training_contracts(id,code,student_id,status,tuition_due) VALUES (?,'BEFORE-PAYMENT-ONE',?,'SIGNED',1000)",first,actor);
            execute(c,"INSERT INTO training_contracts(id,code,student_email,applicant_name,status,tuition_due) VALUES (?,'BEFORE-PAYMENT-TWO','pending@student.test','Pending learner','DRAFT',2000)",second);
            execute(c,"INSERT INTO financial_transactions(id,contract_id,kind,amount,status,bank_reference,memo) VALUES (?,?,'TUITION',400,'CONFIRMED','LEGACY-BANK-REFERENCE','Historical memo')",transaction,first);
        }
        assertEquals(LATEST_MIGRATION - 26, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(2,scalarLong(c,"SELECT COUNT(DISTINCT payment_reference) FROM training_contracts WHERE id IN ('"+first+"','"+second+"')"));
            long firstReference=scalarLong(c,"SELECT payment_reference FROM training_contracts WHERE id='"+first+"'");
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+first+"' AND status='SIGNED' AND tuition_due=1000"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM financial_transactions WHERE id='"+transaction+"' AND amount=400 AND status='CONFIRMED' AND bank_reference='LEGACY-BANK-REFERENCE' AND memo='Historical memo'"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM student_payment_submissions"));
            execute(c,"UPDATE training_contracts SET terms='Other edit' WHERE id=?",first);
            assertEquals(firstReference,scalarLong(c,"SELECT payment_reference FROM training_contracts WHERE id='"+first+"'"));
            execute(c,"INSERT INTO training_contracts(id,code,student_email,applicant_name,status) VALUES (?,'AFTER-PAYMENT-UPGRADE','new@student.test','New learner','DRAFT')",UUID.randomUUID());
            assertEquals(3,scalarLong(c,"SELECT COUNT(DISTINCT payment_reference) FROM training_contracts WHERE code IN ('BEFORE-PAYMENT-ONE','BEFORE-PAYMENT-TWO','AFTER-PAYMENT-UPGRADE')"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void wetSignatureUpgradeKeepsRequiredFileSizeWhenMetadataIncludesANotNullCheck()throws Exception{
        String url=databaseUrl();UUID file=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("25").load().migrate();
        try(Connection c=connection(url)){
            // PostgreSQL reports its column NOT NULL rule through check_constraints.
            // Reproduce that metadata shape alongside the original range check in H2.
            execute(c,"ALTER TABLE workflow_files ADD CONSTRAINT ck_file_size_required CHECK (file_size IS NOT NULL)");
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");
            execute(c,"INSERT INTO workflow_files(id,uploaded_by,filename,content_type,file_size,file_data) VALUES (?,?,'existing.pdf','application/pdf',5,?)",file,actor,new byte[]{37,80,68,70,45});
        }
        assertEquals(LATEST_MIGRATION - 25, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM workflow_files WHERE id='"+file+"' AND file_size=5"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM information_schema.table_constraints WHERE LOWER(table_name)='workflow_files' AND LOWER(constraint_name)='ck_file_size_required'"));
            assertIntegrityViolation(c,"UPDATE workflow_files SET file_size=NULL WHERE id='"+file+"'");
            assertIntegrityViolation(c,"UPDATE workflow_files SET file_size=0 WHERE id='"+file+"'");
            execute(c,"UPDATE workflow_files SET file_size=3145728 WHERE id=?",file);
            assertIntegrityViolation(c,"UPDATE workflow_files SET file_size=10485761 WHERE id='"+file+"'");
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void wetSignatureUpgradePreservesLegacyApprovalsAndAllowsSigningBeforeProvisioning()throws Exception{
        String url=databaseUrl();UUID legacy=UUID.randomUUID(),draft=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("25").load().migrate();
        try(Connection c=connection(url)){
            execute(c,"INSERT INTO m_user(email,password_hash,full_name,role_id) VALUES ('legacy-signing@student.test','fixture','Legacy student',3)");
            long student=scalarLong(c,"SELECT user_id FROM m_user WHERE email='legacy-signing@student.test'");
            execute(c,"INSERT INTO training_contracts(id,code,student_id,status,signature_evidence) VALUES (?,'LEGACY-APPROVAL',?,'SIGNED','Existing signature evidence')",legacy,student);
            execute(c,"INSERT INTO training_contracts(id,code,student_email,applicant_name,status) VALUES (?,'PENDING-APPROVAL','pending@student.test','Pending learner','DRAFT')",draft);
            execute(c,"DELETE FROM role_function WHERE role_id=7 AND function_code='ListAdmissionApplication'");
        }
        assertEquals(LATEST_MIGRATION - 25, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+legacy+"' AND status='SIGNED' AND student_id IS NOT NULL AND signature_approved_at IS NOT NULL AND signature_evidence='Existing signature evidence'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+draft+"' AND status='DRAFT' AND signature_approved_at IS NULL AND student_id IS NULL"));
            execute(c,"UPDATE training_contracts SET status='SENT_FOR_SIGNATURE' WHERE id=?",draft);
            execute(c,"UPDATE training_contracts SET status='SIGNATURE_REVIEW' WHERE id=?",draft);
            execute(c,"UPDATE training_contracts SET status='SIGNED' WHERE id=?",draft);
            assertIntegrityViolation(c,"UPDATE training_contracts SET status='ACTIVE' WHERE code='PENDING-APPROVAL'");
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=7 AND function_code='AdmissionContractSigning'"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM contract_signing_history"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void contractTemplateUpgradeInitializesDraftDetailsWithoutChangingExistingAgreementData()throws Exception{
        String url=databaseUrl();UUID contract=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("24").load().migrate();
        try(Connection c=connection(url)){
            execute(c,"INSERT INTO training_contracts(id,code,student_email,applicant_name,registered_course_name,registered_duration_months,tuition_due,status,terms) VALUES (?,'OLD-TEMPLATE-CONTRACT','old-student@test.local','Existing student','Existing program',4,13500000,'DRAFT','Agreed terms')",contract);
        }
        assertEquals(LATEST_MIGRATION - 24, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+contract+"' AND template_data='{}' AND tuition_due=13500000 AND terms='Agreed terms' AND registered_course_name='Existing program' AND registered_duration_months=4"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void registeredContractUpgradeKeepsExistingCourseNamesDurationsAndNegotiatedPrices()throws Exception{
        String url=databaseUrl();UUID course=UUID.randomUUID(),contract=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("23").load().migrate();
        try(Connection c=connection(url)){
            execute(c,"INSERT INTO m_user(email,password_hash,full_name,role_id) VALUES ('snapshot-manager@test.local','fixture','Snapshot manager',6)");
            long manager=scalarLong(c,"SELECT user_id FROM m_user WHERE email='snapshot-manager@test.local'");
            execute(c,"INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,'SNAPSHOT-COURSE','Existing course','Training',4,20,14200000,'Training','ACTIVE',?,20)",course,manager);
            execute(c,"INSERT INTO training_contracts(id,code,course_id,manager_id,tuition_due,status,terms,student_email,applicant_name) VALUES (?,'SNAPSHOT-CONTRACT',?,?,13500000,'DRAFT','Existing terms','snapshot-student@test.local','Existing applicant')",contract,course,manager);
        }
        assertEquals(LATEST_MIGRATION - 23, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+contract+"' AND registered_course_name='Existing course' AND registered_duration_months=4 AND tuition_due=13500000 AND terms='Existing terms'"));
            execute(c,"UPDATE training_courses SET name='Renamed course',duration_months=7 WHERE id=?",course);
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+contract+"' AND registered_course_name='Existing course' AND registered_duration_months=4"));
            assertIntegrityViolation(c,"UPDATE training_contracts SET registered_duration_months=0");
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void enrollmentCourseUpgradePreservesOriginalInterestAndOnlyAcceptsTheFourSupportedCourses()throws Exception{
        String url=databaseUrl();UUID admission=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("22").load().migrate();
        try(Connection c=connection(url)){
            execute(c,"INSERT INTO consultation_registrations(id,full_name,phone,program_name,contact_time,created_date) VALUES (?,'Học viên cũ','0912345678','Sửa máy','any',CURRENT_TIMESTAMP)",admission);
        }
        assertEquals(LATEST_MIGRATION - 22, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_registrations WHERE id='"+admission+"' AND program_name='Sửa máy' AND enrollment_course IS NULL"));
            for(String course:List.of("Sửa chữa máy tính Laptop chuyên nghiệp","Sửa chữa máy tính PC & máy in","Sửa chữa Điện tử","Sửa chữa Điện lạnh & Inverter"))
                execute(c,"UPDATE consultation_registrations SET enrollment_course=? WHERE id=?",course,admission);
            assertIntegrityViolation(c,"UPDATE consultation_registrations SET enrollment_course='UNKNOWN'");
            assertIntegrityViolation(c,"UPDATE consultation_registrations SET enrollment_course=''");
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void courseRenameUpdatesOperationalDataAndPreservesIssuedContracts()throws Exception{
        String url=databaseUrl();
        UUID course=UUID.fromString("64000000-0000-0000-0000-000000000003");
        UUID admission=UUID.randomUUID(),classId=UUID.randomUUID(),session=UUID.randomUUID();
        UUID draft=UUID.randomUUID(),signed=UUID.randomUUID();
        String former="Sửa chữa Điện tử - Điện gia dụng",renamed="Sửa chữa Điện tử";
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("45").load().migrate();
        try(Connection c=connection(url)){
            long student=scalarLong(c,"SELECT user_id FROM m_user WHERE email='manager@erhms.local'");
            execute(c,"UPDATE training_courses SET name=?,profession=?,objectives=? WHERE id=?",former,former,"Đào tạo kiến thức và thực hành "+former,course);
            execute(c,"INSERT INTO consultation_registrations(id,full_name,phone,program_name,enrollment_course,contact_time,created_date) VALUES (?,'Học viên','0912345678',?,?,'any',CURRENT_TIMESTAMP)",admission,former,former);
            execute(c,"INSERT INTO training_classes(id,code,name,course_id,status) VALUES (?,'CLASS-RENAME',?,?,'PLANNED')",classId,former,course);
            execute(c,"INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at) VALUES (?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '1' HOUR)",session,classId,"Buổi 1 - "+former);
            execute(c,"INSERT INTO training_contracts(id,code,student_id,course_id,class_id,registered_course_name,status) VALUES (?,'DRAFT-RENAME',?,?,?,?,'DRAFT'),(?,'SIGNED-RENAME',?,?,?,?,'SIGNED')",draft,student,course,classId,former,signed,student,course,classId,former);
        }
        assertEquals(LATEST_MIGRATION - 45,flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_courses WHERE id='"+course+"' AND name='"+renamed+"' AND profession='"+renamed+"' AND objectives='Đào tạo kiến thức và thực hành "+renamed+"'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_registrations WHERE id='"+admission+"' AND program_name='"+renamed+"' AND enrollment_course='"+renamed+"'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_classes WHERE id='"+classId+"' AND course_id='"+course+"' AND name='"+renamed+"'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_sessions WHERE id='"+session+"' AND title='Buổi 1 - "+renamed+"'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+draft+"' AND registered_course_name='"+renamed+"'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+signed+"' AND registered_course_name='"+former+"'"));
            assertIntegrityViolation(c,"UPDATE consultation_registrations SET enrollment_course='"+former+"' WHERE id='"+admission+"'");
        }
    }

    @Test
    void academicForwardingUpgradeKeepsProcessedCasesAndLeavesUnprocessedCasesWaiting()throws Exception{
        String url=databaseUrl();var records=new LinkedHashMap<String,UUID>();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("21").load().migrate();
        try(Connection c=connection(url)){
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user WHERE role_id=7");
            for(String state:List.of("PROFILE_PENDING","CONTRACTED","PROFILE_CREATED","EXCEL","WITH_CONTRACT")){
                UUID admission=UUID.randomUUID();records.put(state,admission);
                execute(c,"INSERT INTO consultation_registrations(id,full_name,phone,program_name,contact_time,created_date,intake_source) VALUES (?,'Học viên giữ nguyên','0912345678','Điện','any',CURRENT_TIMESTAMP,?)",admission,state.equals("EXCEL")?"EXCEL":"ADMISSION");
                execute(c,"INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,version) VALUES (?,?,?,?,4)",UUID.randomUUID(),admission,actor,state.equals("EXCEL")?"CONTACTED":state.equals("WITH_CONTRACT")?"PROFILE_PENDING":state);
            }
            execute(c,"INSERT INTO training_contracts(id,code,consultation_id,student_email,applicant_name,status) VALUES (?,'FORWARD-OLD-CONTRACT',?,'hocvien@gmail.com','Học viên','DRAFT')",UUID.randomUUID(),records.get("WITH_CONTRACT"));
        }
        assertEquals(LATEST_MIGRATION - 21, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)){
            for(String state:List.of("PROFILE_PENDING","EXCEL"))assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE consultation_id='"+records.get(state)+"' AND forwarded_at IS NULL AND version=4"));
            for(String state:List.of("CONTRACTED","PROFILE_CREATED","WITH_CONTRACT"))assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE consultation_id='"+records.get(state)+"' AND forwarded_at IS NOT NULL AND forwarded_by IS NOT NULL AND version=4"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE code='FORWARD-OLD-CONTRACT' AND status='DRAFT'"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void admissionDashboardUpgradePreservesExistingDataAndDoesNotRestoreARevokedIntakeGrant()throws Exception {
        for(boolean revoked:List.of(false,true)){
            String url=databaseUrl();UUID admission=UUID.randomUUID();long usersBefore;
            Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("20").load().migrate();
            try(Connection c=connection(url)){
                usersBefore=scalarLong(c,"SELECT COUNT(*) FROM m_user");
                execute(c,"INSERT INTO consultation_registrations(id,full_name,phone,program_name,contact_time,created_date) VALUES (?,'Hồ sơ giữ nguyên','0912345678','Điện','any',CURRENT_TIMESTAMP)",admission);
                if(revoked)execute(c,"DELETE FROM role_function WHERE role_id=7 AND function_code='ListAdmissionApplication'");
            }
            assertEquals(LATEST_MIGRATION - 20, flyway(url).migrate().migrationsExecuted);
            try(Connection c=connection(url)){
                assertEquals(revoked?0:1,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=7 AND function_code='ListAdmissionApplication'"));
                assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code='ListAdmissionEnrollment'"));
                assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_registrations WHERE id='"+admission+"'"));
                assertEquals(usersBefore,scalarLong(c,"SELECT COUNT(*) FROM m_user"));
                assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM m_function WHERE function_code IN ('ListAdmissionEnrollment','AdmissionContractSigning')"));
            }
            assertEquals(0,flyway(url).migrate().migrationsExecuted);
        }
    }

    @Test
    void categorizedDocumentsUpgradeKeepsExistingScansWithoutInventingTheirCategory() throws Exception {
        String url=databaseUrl();UUID admission=UUID.randomUUID(),followup=UUID.randomUUID(),file=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("19").load().migrate();
        byte[] png={(byte)137,80,78,71,13,10,26,10};
        try(Connection c=connection(url)) {
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");
            execute(c,"INSERT INTO consultation_registrations(id,full_name,phone,program_name,contact_time,created_date) VALUES (?,'Học viên cũ','0912345678','Khóa cũ','any',CURRENT_TIMESTAMP)",admission);
            execute(c,"INSERT INTO workflow_files(id,uploaded_by,filename,content_type,file_size,file_data) VALUES (?,?,'old.png','image/png',?,?)",file,actor,png.length,png);
            execute(c,"INSERT INTO consultation_followups(id,consultation_id,status,scan_file_id,profile_submitted_at) VALUES (?,?,'PROFILE_PENDING',?,CURRENT_TIMESTAMP)",followup,admission,file);
        }
        assertEquals(LATEST_MIGRATION - 19, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM admission_profile_documents WHERE consultation_id='"+admission+"' AND file_id='"+file+"' AND document_type='LEGACY_SCAN'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE consultation_id='"+admission+"' AND scan_file_id='"+file+"' AND status='PROFILE_PENDING'"));
            try(var statement=c.prepareStatement("SELECT file_data FROM workflow_files WHERE id=?")) {
                statement.setObject(1,file);try(var result=statement.executeQuery()){assertTrue(result.next());assertArrayEquals(png,result.getBytes(1));}
            }
            assertIntegrityViolation(c,"UPDATE admission_profile_documents SET document_type='UNKNOWN'");
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void consultationOutcomeUpgradePreservesCallbacksHistoryAndDirectExcelIntake() throws Exception {
        String url=databaseUrl();Map<String,UUID> admissions=new LinkedHashMap<>();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("18").load().migrate();
        OffsetDateTime callback=OffsetDateTime.parse("2026-12-15T01:30:00Z");
        try(Connection c=connection(url)) {
            long actor=scalarLong(c,"SELECT MIN(user_id) FROM m_user");
            for(String state:List.of("CONTACTED","APPOINTMENT","CLOSED","PROFILE_PENDING","EXCEL")) {
                UUID admission=UUID.randomUUID();admissions.put(state,admission);
                execute(c,"INSERT INTO consultation_registrations(id,full_name,phone,program_name,contact_time,created_date,intake_source) VALUES (?,'Học viên cũ','0912345678','Khóa cũ','any',CURRENT_TIMESTAMP,?)",admission,state.equals("EXCEL")?"EXCEL":"ADMISSION");
                execute(c,"INSERT INTO consultation_followups(id,consultation_id,status,version,notes,appointment_at) VALUES (?,?,?,2,?,?)",UUID.randomUUID(),admission,state.equals("EXCEL")?"CONTACTED":state,state.equals("CLOSED")?"Đã chọn khóa học khác":"Nội dung đã tư vấn",state.equals("APPOINTMENT")?callback:null);
                execute(c,"INSERT INTO consultation_notes(id,consultation_id,actor_id,channel,outcome,content,appointment_at) VALUES (?,?,?,'PHONE',?,'Nội dung lịch sử',?)",UUID.randomUUID(),admission,actor,state.equals("EXCEL")?"CONTACTED":state,state.equals("APPOINTMENT")?callback:null);
            }
        }
        assertEquals(LATEST_MIGRATION - 18, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(2,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE status='NEEDS_COUNSELING' AND version=3"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE status='NEEDS_COUNSELING' AND appointment_at IS NOT NULL"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE status='NOT_PROCEEDING' AND discontinuation_reason='Đã chọn khóa học khác'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE consultation_id='"+admissions.get("EXCEL")+"' AND status='CONTACTED' AND version=2"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE status='PROFILE_PENDING' AND version=2"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_notes WHERE outcome='NOT_PROCEEDING' AND discontinuation_reason='Nội dung lịch sử' AND content='Nội dung lịch sử'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_notes WHERE outcome='NEEDS_COUNSELING' AND appointment_at IS NOT NULL"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE document_due_on IS NOT NULL"));
            assertIntegrityViolation(c,"UPDATE consultation_followups SET status='APPOINTMENT'");
            assertTrue(columnNames(c,"consultation_notes").containsAll(Set.of("document_due_on","discontinuation_reason")));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void contractAccountUpgradePreservesLinkedContractsAndPermitsDraftsWithoutAccounts() throws Exception {
        String url=databaseUrl();UUID old=UUID.randomUUID(),pending=UUID.randomUUID();long student;
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("17").load().migrate();
        try(Connection c=connection(url)) {
            execute(c,"INSERT INTO m_user(email,password_hash,full_name,role_id) VALUES ('old-contract@student.test','hash','Học viên cũ',3)");
            student=scalarLong(c,"SELECT user_id FROM m_user WHERE email='old-contract@student.test'");
            execute(c,"INSERT INTO training_contracts(id,code,student_id,status) VALUES (?,'OLD-LINKED',?,'SIGNED')",old,student);
        }
        assertEquals(LATEST_MIGRATION - 17, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(student,scalarLong(c,"SELECT student_id FROM training_contracts WHERE code='OLD-LINKED'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts c JOIN m_user u ON u.user_id=c.student_id WHERE c.id='"+old+"' AND c.student_email=LOWER(TRIM(u.email)) AND c.applicant_name=u.full_name"));
            execute(c,"INSERT INTO training_contracts(id,code,student_email,applicant_name,status) VALUES (?,'NO-ACCOUNT','learner@gmail.com','Học viên','DRAFT')",pending);
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE id='"+pending+"' AND student_id IS NULL"));
            execute(c,"UPDATE training_contracts SET status='SIGNED' WHERE code='NO-ACCOUNT'");
            assertIntegrityViolation(c,"UPDATE training_contracts SET status='ACTIVE' WHERE code='NO-ACCOUNT'");
            assertIntegrityViolation(c,"UPDATE training_contracts SET student_email=NULL WHERE code='NO-ACCOUNT'");
        }
    }

    @Test
    void scannedProfileUpgradePreservesOldAdmissionsAndAddsTheTwoWorkflowStates() throws Exception {
        String url=databaseUrl();UUID admission=UUID.randomUUID(),followup=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("16").load().migrate();
        try(Connection c=connection(url)) {
            execute(c,"INSERT INTO consultation_registrations(id,full_name,phone,program_name,contact_time,created_date) VALUES (?,'Học viên cũ','0912345678','Khóa cũ','any',CURRENT_TIMESTAMP)",admission);
            execute(c,"INSERT INTO consultation_followups(id,consultation_id,status,version) VALUES (?,?,'CONTACTED',4)",followup,admission);
        }
        assertEquals(LATEST_MIGRATION - 16, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM consultation_followups WHERE status='NEEDS_COUNSELING' AND version=5 AND scan_file_id IS NULL"));
            execute(c,"UPDATE consultation_followups SET status='PROFILE_PENDING' WHERE id=?",followup);
            execute(c,"UPDATE consultation_followups SET status='PROFILE_CREATED' WHERE id=?",followup);
            assertIntegrityViolation(c,"UPDATE consultation_followups SET status='INVALID'");
            assertTrue(columnNames(c,"consultation_followups").containsAll(Set.of("scan_file_id","profile_student_id","profile_submitted_at","profile_created_at")));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void managerClassUpgradePreservesExistingClassesAndGrantsOnlyManagers() throws Exception {
        String url=databaseUrl();UUID existing=UUID.randomUUID();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("15").load().migrate();
        try(Connection c=connection(url)) {
            execute(c,"INSERT INTO training_classes(id,code,name,status) VALUES (?,'LEGACY-CLASS','Lớp đã tồn tại','PLANNED')",existing);
        }
        assertEquals(LATEST_MIGRATION - 15, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_classes WHERE id='"+existing+"' AND code='LEGACY-CLASS' AND name='Lớp đã tồn tại'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code='AddClass'"));
            assertEquals(6,scalarLong(c,"SELECT role_id FROM role_function WHERE function_code='AddClass'"));
            assertEquals(1,scalarLong(c,"SELECT nextval('training_class_code_seq')"));
            assertEquals(2,scalarLong(c,"SELECT nextval('training_class_code_seq')"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void studentAccountUpgradeGrantsOnlyManagersWithoutCreatingAccounts() throws Exception {
        String url=databaseUrl();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("13").load().migrate();
        long usersBefore,revision;
        try(Connection c=connection(url)) {
            usersBefore=scalarLong(c,"SELECT COUNT(*) FROM m_user");
            revision=scalarLong(c,"SELECT version FROM permission_revision WHERE id=1");
        }
        assertEquals(LATEST_MIGRATION - 13, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(usersBefore,scalarLong(c,"SELECT COUNT(*) FROM m_user"));
            assertEquals(revision+18,scalarLong(c,"SELECT version FROM permission_revision WHERE id=1"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE function_code='ListStudentAccount'"));
            assertEquals(6,scalarLong(c,"SELECT role_id FROM role_function WHERE function_code='ListStudentAccount'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM m_function WHERE function_code='ListStudentAccount' AND path='/screens/ListStudentAccount'"));
        }
        assertEquals(0,flyway(url).migrate().migrationsExecuted);
    }

    @Test
    void catalogueUpgradeTransfersAllManagementGrantsWithoutChangingCourseOwnership() throws Exception {
        String url=databaseUrl();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("12").load().migrate();
        UUID profession=UUID.randomUUID(),course=UUID.randomUUID();long manager,revision;
        String codes="('ListProfession','AddProfession','EditProfession','ListCourse','AddCourse','EditCourse','CourseDetail')";
        try(Connection c=connection(url)) {
            manager=scalarLong(c,"SELECT user_id FROM m_user WHERE email='manager@erhms.local'");
            revision=scalarLong(c,"SELECT version FROM permission_revision WHERE id=1");
            execute(c,"INSERT INTO m_profession(id,code,name,name_key) VALUES (?,'EXISTING','Ngành cũ','ngành cũ')",profession);
            execute(c,"INSERT INTO training_courses(id,code,name,profession,profession_id,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,'EXISTING','Khóa cũ','Ngành cũ',?,3,20,1000,'Mục tiêu','DRAFT',?,20)",course,profession,manager);
            execute(c,"INSERT INTO role_function(role_id,function_code) VALUES (1,'AddCourse')");
            execute(c,"INSERT INTO role_function(role_id,function_code) VALUES (3,'ListProfession')");
        }
        assertEquals(LATEST_MIGRATION - 12, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id<>1 AND function_code IN "+codes));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=1 AND function_code IN "+codes));
            assertEquals(revision+19,scalarLong(c,"SELECT version FROM permission_revision WHERE id=1"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_courses WHERE code='EXISTING' AND name='Khóa cũ' AND version=0 AND manager_id="+manager));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM m_profession WHERE code='EXISTING' AND name='Ngành cũ'"));
            assertEquals(0,flyway(url).migrate().migrationsExecuted);
        }
    }

    @Test
    void managerContractUpgradeTransfersRightsAndPreservesExistingDrafts() throws Exception {
        String url=databaseUrl();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("11").load().migrate();
        UUID course=UUID.randomUUID(),contract=UUID.randomUUID();long manager,hr;
        try(Connection c=connection(url)) {
            execute(c,"INSERT INTO m_user(email,password_hash,full_name,role_id) VALUES ('upgrade-manager@test.example','hash','Manager',6)");
            execute(c,"INSERT INTO m_user(email,password_hash,full_name,role_id) VALUES ('upgrade-hr@test.example','hash','HR',7)");
            manager=scalarLong(c,"SELECT user_id FROM m_user WHERE email='upgrade-manager@test.example'");
            hr=scalarLong(c,"SELECT user_id FROM m_user WHERE email='upgrade-hr@test.example'");
            execute(c,"INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,'TRANSFER-COURSE','Khóa cũ','Điện',3,20,1000,'Mục tiêu','OPEN',?,20)",course,manager);
            execute(c,"INSERT INTO training_contracts(id,code,student_id,course_id,status,created_by,terms) VALUES (?,'TRANSFER-DRAFT',?,?,'DRAFT',?,'Điều khoản cũ')",contract,hr,course,hr);
        }
        assertEquals(LATEST_MIGRATION - 11, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=7 AND function_code IN ('ListTrainingContract','AddTrainingContract','EditTrainingContract','TrainingContractDetail','ContractSignature')"));
            assertEquals(0,scalarLong(c,"SELECT COUNT(*) FROM role_function WHERE role_id=6 AND function_code IN ('ListTrainingContract','AddTrainingContract','EditTrainingContract','TrainingContractDetail','ContractSignature')"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_contracts WHERE code='TRANSFER-DRAFT' AND status='DRAFT' AND terms='Điều khoản cũ' AND manager_id="+manager+" AND created_by="+hr));
            assertEquals(0,flyway(url).migrate().migrationsExecuted);
        }
    }

    @Test
    void masterDataUpgradeLinksExistingLabelsWithoutLosingBusinessRecords() throws Exception {
        String url=databaseUrl();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("10").load().migrate();
        UUID asset=UUID.randomUUID(),request=UUID.randomUUID(),course=UUID.randomUUID(),cl=UUID.randomUUID(),session=UUID.randomUUID(),contract=UUID.randomUUID(),payment=UUID.randomUUID();
        try(Connection c=connection(url)) {
            long user=scalarLong(c,"SELECT MIN(user_id) FROM m_user");
            execute(c,"INSERT INTO equipment_assets(id,code,name,status,category,location) VALUES (?,'OLD-ASSET','Thiết bị cũ','AVAILABLE',' Điện ','Kho cũ')",asset);
            execute(c,"INSERT INTO equipment_requests(id,requested_by,title,quantity,status,group_name) VALUES (?,?,'Yêu cầu cũ',1,'NEW','điện')",request,user);
            execute(c,"INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity) VALUES (?,'OLD-COURSE','Khóa cũ','Nghề cũ',3,20,1000,'Mục tiêu','DRAFT',?,20)",course,user);
            execute(c,"INSERT INTO training_classes(id,code,name,status) VALUES (?,'OLD-CLASS','Lớp cũ','PLANNED')",cl);
            execute(c,"INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at,room) VALUES (?,?,'Buổi cũ',?,?, 'Phòng cũ')",session,cl,OffsetDateTime.parse("2026-11-01T01:00:00Z"),OffsetDateTime.parse("2026-11-01T03:00:00Z"));
            execute(c,"INSERT INTO training_contracts(id,code,student_id,status) VALUES (?,'OLD-CONTRACT',?,'DRAFT')",contract,user);
            execute(c,"INSERT INTO financial_transactions(id,contract_id,kind,amount,status,bank_name) VALUES (?,?,'TUITION',100,'PENDING','vietcombank')",payment,contract);
        }
        assertEquals(LATEST_MIGRATION - 10, flyway(url).migrate().migrationsExecuted);
        try(Connection c=connection(url)) {
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM m_equipment_group"));
            assertEquals(10,scalarLong(c,"SELECT COUNT(*) FROM m_bank"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM equipment_assets a JOIN equipment_requests r ON a.equipment_group_id=r.equipment_group_id WHERE a.category=' Điện ' AND r.group_name='điện'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM equipment_assets WHERE storage_location_id IS NOT NULL"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_courses WHERE profession_id IS NOT NULL AND profession='Nghề cũ'"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM training_sessions WHERE classroom_id IS NOT NULL"));
            assertEquals(1,scalarLong(c,"SELECT COUNT(*) FROM financial_transactions t JOIN m_bank b ON b.id=t.bank_id WHERE b.code='VCB' AND t.bank_name='vietcombank'"));
            assertEquals(0,flyway(url).migrate().migrationsExecuted);
        }
    }

    @Test
    void migrationsCreateFinalSchemaAndRunOnlyOnce() throws Exception {
        String url = databaseUrl();
        Flyway flyway = flyway(url);
        assertEquals(LATEST_MIGRATION, flyway.migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(Set.of("m_role", "m_user", "recruitment_requests", "request_events",
                            "consultation_registrations", "user_login_events", "training_classes",
                            "training_enrollments", "training_sessions", "training_attendance", "training_grades",
                            "training_contracts", "financial_transactions", "equipment_assets", "equipment_requests",
                            "equipment_loans", "equipment_incidents", "consultation_followups",
                            "password_reset_challenges", "password_reset_rate_limits", "m_function", "role_function",
                            "permission_revision", "system_settings", "system_audit_log", "training_courses", "course_assessments",
                            "course_lecturers", "student_profiles", "consultation_notes", "payment_instructions", "asset_maintenance",
                            "deposit_settlements", "deposit_refund_requests", "course_retake_offers", "user_notifications", "workflow_files", "admission_profile_documents", "m_equipment_group",
                            "m_storage_location", "m_profession", "m_classroom", "m_bank", "contract_signing_history", "student_payment_submissions",
                            "face_samples", "session_check_in_codes", "self_check_in_attempts", "equipment_handover_document_counters", "training_certificates", "attendance_reminders", "student_code_years", "student_mail_outbox", "student_deposit_refund_preferences"),
                    names(connection, """
                            SELECT LOWER(table_name) FROM information_schema.tables
                            WHERE table_schema = CURRENT_SCHEMA()
                              AND LOWER(table_name) <> 'flyway_schema_history'
                            """));
            assertEquals(Set.of("role_id", "code", "name"), columnNames(connection, "m_role"));
            assertEquals(Set.of("user_id", "email", "password_hash", "full_name", "role_id", "phone",
                            "account_enabled", "account_locked", "credentials_version", "admin_version", "student_code"),
                    columnNames(connection, "m_user"));
            assertEquals(Set.of("email_key", "user_id", "challenge_id", "code_hash", "code_expires_at",
                            "requested_at", "request_window_at", "request_count", "attempts", "token_hash",
                            "token_expires_at", "password_snapshot", "credentials_version", "consumed"),
                    columnNames(connection, "password_reset_challenges"));
            assertEquals(Set.of("client_key", "window_at", "request_count"),
                    columnNames(connection, "password_reset_rate_limits"));
            assertEquals(Set.of("issued_year", "last_number"), columnNames(connection, "equipment_handover_document_counters"));
            assertTrue(columnNames(connection, "equipment_requests").containsAll(Set.of("handover_document_year", "handover_document_number")));
            assertEquals(Set.of("id", "full_name", "phone", "email", "contact_time",
                            "description", "created_date", "program_name", "intake_source", "imported_by", "enrollment_course", "preferred_class_id"),
                    columnNames(connection, "consultation_registrations"));
            assertEquals(0, scalarLong(connection, """
                    SELECT COUNT(*) FROM information_schema.columns
                    WHERE table_schema = CURRENT_SCHEMA() AND LOWER(column_name) = 'employer_id'
                    """));
            assertBigint(connection, "m_role", "role_id");
            assertBigint(connection, "m_user", "user_id");
            assertBigint(connection, "m_user", "role_id");
            assertBigint(connection, "m_user", "credentials_version");
            assertBigint(connection, "password_reset_challenges", "credentials_version");
            assertBigint(connection, "recruitment_requests", "created_by");
            assertBigint(connection, "request_events", "actor_id");
            assertFixedRoleIds(connection);
            assertEquals(7, scalarLong(connection, "SELECT COUNT(*) FROM m_role"));
            assertEquals(3, scalarLong(connection, "SELECT COUNT(*) FROM m_user"));
            assertEquals(3, scalarLong(connection,
                    "SELECT COUNT(*) FROM m_user WHERE account_enabled = TRUE AND account_locked = FALSE"));
            for (String table : List.of("user_login_events", "training_classes", "training_enrollments",
                    "training_sessions", "training_attendance", "training_grades", "training_contracts",
                    "financial_transactions", "equipment_assets", "equipment_requests", "equipment_loans",
                    "equipment_incidents", "consultation_followups", "password_reset_challenges",
                    "password_reset_rate_limits")) {
                assertEquals(0, scalarLong(connection, "SELECT COUNT(*) FROM " + table), table);
            }
            assertEquals(5, scalarLong(connection, "SELECT COUNT(*) FROM recruitment_requests"));
            long eventCount = scalarLong(connection, "SELECT COUNT(*) FROM request_events");
            assertEquals(13, eventCount);
            assertEquals(0, flyway.migrate().migrationsExecuted);
            assertEquals(7, scalarLong(connection, "SELECT COUNT(*) FROM m_role"));
            assertEquals(3, scalarLong(connection, "SELECT COUNT(*) FROM m_user"));
            assertEquals(5, scalarLong(connection, "SELECT COUNT(*) FROM recruitment_requests"));
            assertEquals(eventCount, scalarLong(connection, "SELECT COUNT(*) FROM request_events"));
        }
    }

    @Test
    void defaultFixedCourseAssessmentsPreserveExistingGradeConfiguration() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").target("31").load().migrate();
        UUID configuredCourse = UUID.fromString("64000000-0000-0000-0000-000000000001");
        try (Connection connection = connection(url)) {
            execute(connection, "INSERT INTO course_assessments (id,course_id,title,weight) VALUES (?,?,?,?)",
                    UUID.randomUUID(), configuredCourse, "Thực hành", 60);
            execute(connection, "INSERT INTO course_assessments (id,course_id,title,weight) VALUES (?,?,?,?)",
                    UUID.randomUUID(), configuredCourse, "Lý thuyết", 40);
        }

        assertEquals(1, Flyway.configure().dataSource(url,"sa","")
                .locations("classpath:db/migration").target("32").load().migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(Set.of("Thực hành", "Lý thuyết"), names(connection, """
                    SELECT title FROM course_assessments WHERE course_id = '64000000-0000-0000-0000-000000000001'
                    """));
            assertEquals(3, scalarLong(connection, """
                    SELECT COUNT(*) FROM course_assessments assessment JOIN training_courses course ON course.id = assessment.course_id
                    WHERE course.fixed_catalog = TRUE AND assessment.title = 'Điểm tổng kết' AND assessment.weight = 100
                    """));
        }
    }

    @Test
    void fixedCourseAssessmentsUpgradePreservesHistoricalResultsAndLeavesOtherCoursesAlone() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("33").load().migrate();
        UUID fixed = UUID.fromString("64000000-0000-0000-0000-000000000001");
        UUID customized = UUID.fromString("64000000-0000-0000-0000-000000000002");
        UUID otherCourse = UUID.randomUUID();
        UUID publishedEnrollment = UUID.randomUUID(), draftEnrollment = UUID.randomUUID();
        UUID publishedGrade = UUID.randomUUID(), draftGrade = UUID.randomUUID();
        OffsetDateTime originalPublication = OffsetDateTime.parse("2027-01-05T10:00:00+07:00");
        try(Connection connection = connection(url)){
            long manager = migrationUser(connection,"grade-manager",6), lecturer = migrationUser(connection,"grade-lecturer",2);
            UUID classroom = migrationClass(connection,"LEGACY-GRADES",fixed,lecturer,"ACTIVE",20);
            execute(connection,"INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",
                    publishedEnrollment,classroom,migrationUser(connection,"grade-published",3));
            execute(connection,"INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,'ACTIVE')",
                    draftEnrollment,classroom,migrationUser(connection,"grade-draft",3));
            execute(connection,"INSERT INTO training_grades(id,enrollment_id,title,score,published_at) VALUES (?,?, 'Điểm tổng kết',7.5,?)",
                    publishedGrade,publishedEnrollment,originalPublication);
            execute(connection,"INSERT INTO training_grades(id,enrollment_id,title,score) VALUES (?,?,'Điểm tổng kết',8)",draftGrade,draftEnrollment);
            execute(connection,"UPDATE course_assessments SET title='Đầu điểm riêng' WHERE course_id=?",customized);
            execute(connection,"""
                    INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity)
                    VALUES (?,'LEGACY-GRADE-COURSE','Khóa cũ','Điện',3,2,1000,'Nội dung','OPEN',?,20)
                    """,otherCourse,manager);
            execute(connection,"INSERT INTO course_assessments(id,course_id,title,weight) VALUES (?,?,'Điểm đồ án',100)",UUID.randomUUID(),otherCourse);
        }

        assertEquals(1,Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("34").load().migrate().migrationsExecuted);
        try(Connection connection = connection(url)){
            assertEquals(12,scalarLong(connection,"""
                    SELECT COUNT(*) FROM course_assessments a JOIN training_courses c ON c.id=a.course_id WHERE c.fixed_catalog=TRUE
                    """));
            assertEquals(4,scalarLong(connection,"""
                    SELECT COUNT(*) FROM (
                        SELECT a.course_id FROM course_assessments a JOIN training_courses c ON c.id=a.course_id
                        WHERE c.fixed_catalog=TRUE AND (a.title IN ('Điểm kiểm tra lần 1','Điểm kiểm tra lần 2') AND a.weight=30
                            OR a.title='Điểm kiểm tra cuối kỳ' AND a.weight=40)
                        GROUP BY a.course_id HAVING COUNT(*)=3 AND SUM(a.weight)=100
                    ) fixed_assessments
                    """));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM course_assessments WHERE course_id='"+otherCourse+"' AND title='Điểm đồ án' AND weight=100"));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM training_enrollments WHERE id='"+publishedEnrollment+"' AND legacy_assessments_complete=TRUE"));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM training_enrollments WHERE id='"+draftEnrollment+"' AND legacy_assessments_complete=FALSE"));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM training_grades WHERE id='"+publishedGrade+"' AND title='Điểm tổng kết' AND score=7.5 AND published_at=TIMESTAMP WITH TIME ZONE '2027-01-05 10:00:00+07:00'"));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM training_grades WHERE id='"+draftGrade+"' AND title='Điểm tổng kết' AND score=8 AND published_at IS NULL"));
        }
    }

    @Test
    void existingSchemaWithoutFlywayHistoryIsBaselinedWithoutChangingExistingRows() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").target("1").load().migrate();
        try (Connection connection = connection(url)) {
            execute(connection, "DROP TABLE \"flyway_schema_history\"");
            execute(connection, "UPDATE m_user SET full_name = 'Existing user' WHERE email = 'user1@erhms.local'");
        }
        var upgrade = Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").baselineOnMigrate(true).baselineVersion("1").load();
        assertEquals(LATEST_MIGRATION - 1, upgrade.migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(3, scalarLong(connection, "SELECT COUNT(*) FROM m_user"));
            assertEquals(1, scalarLong(connection, "SELECT COUNT(*) FROM m_user WHERE full_name = 'Existing user'"));
            assertEquals(5, scalarLong(connection, "SELECT COUNT(*) FROM recruitment_requests"));
            assertEquals(13, scalarLong(connection, "SELECT COUNT(*) FROM request_events"));
            assertEquals(0, scalarLong(connection, "SELECT COUNT(*) FROM consultation_registrations"));
            assertEquals(0, upgrade.migrate().migrationsExecuted);
        }
    }

    @Test
    void consultationUpgradePreservesExistingDetailsAndConvertsSelectionCodesToDisplayText() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").target("2").load().migrate();
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("not-sure", "Tôi cần tư vấn ngành nghề và lộ trình học");
        labels.put("safety", "An toàn trong môi trường sản xuất");
        labels.put("electric", "Điện công nghiệp nền tảng");
        labels.put("quality", "Kiểm tra chất lượng cơ bản");
        labels.put("career-electric", "Điện công nghiệp");
        labels.put("career-mechanical", "Cơ khí & lắp ráp");
        labels.put("career-welding", "Kỹ thuật hàn cơ bản");
        labels.put("career-production", "Vận hành & lắp ráp sản xuất");
        labels.put("career-sewing", "May công nghiệp");
        labels.put("career-quality", "Kiểm tra chất lượng sản phẩm");
        Map<String, UUID> existingIds = new LinkedHashMap<>();
        OffsetDateTime createdDate = OffsetDateTime.parse("2026-10-17T10:15:30.123456+07:00");
        try (Connection connection = connection(url)) {
            for (String code : labels.keySet()) {
                UUID id = UUID.randomUUID();
                existingIds.put(code, id);
                execute(connection, """
                        INSERT INTO consultation_registrations
                            (id, kind, full_name, phone, email, interest, contact_time, message, consent, created_at)
                        VALUES (?, 'training', ?, ?, ?, ?, 'afternoon', ?, TRUE, ?)
                        """, id, "Người đăng ký " + code, "0901234567",
                        code.equals("not-sure") ? null : "existing@example.com", code,
                        code.equals("not-sure") ? null : "Nội dung tư vấn đã nhập", createdDate);
            }
        }

        Flyway upgrade = flyway(url);
        assertEquals(LATEST_MIGRATION - 2, upgrade.migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(Set.of("id", "full_name", "phone", "email", "contact_time",
                            "description", "created_date", "program_name", "intake_source", "imported_by", "enrollment_course", "preferred_class_id"),
                    columnNames(connection, "consultation_registrations"));
            assertEquals(labels.size(), scalarLong(connection, "SELECT COUNT(*) FROM consultation_registrations"));
            for (var entry : existingIds.entrySet()) {
                String code = entry.getKey();
                try (var statement = connection.prepareStatement("""
                        SELECT id, full_name, phone, email, contact_time, description, created_date, program_name
                        FROM consultation_registrations WHERE id = ?
                        """)) {
                    statement.setObject(1, entry.getValue());
                    try (ResultSet result = statement.executeQuery()) {
                        assertTrue(result.next(), code);
                        assertEquals(entry.getValue(), result.getObject("id", UUID.class));
                        assertEquals("Người đăng ký " + code, result.getString("full_name"));
                        assertEquals("0901234567", result.getString("phone"));
                        assertEquals(code.equals("not-sure") ? null : "existing@example.com", result.getString("email"));
                        assertEquals("afternoon", result.getString("contact_time"));
                        assertEquals(code.equals("not-sure") ? null : "Nội dung tư vấn đã nhập",
                                result.getString("description"));
                        assertEquals(createdDate.toInstant(),
                                result.getObject("created_date", OffsetDateTime.class).toInstant());
                        assertEquals(labels.get(code), result.getString("program_name"));
                        assertFalse(result.next());
                    }
                }
            }
            String newProgram = "Tên chương trình mới ngoài danh sách mã cũ";
            execute(connection, """
                    INSERT INTO consultation_registrations
                        (id, full_name, phone, contact_time, created_date, program_name)
                    VALUES (?, 'New registration', '0901234567', 'any', ?, ?)
                    """, UUID.randomUUID(), createdDate, newProgram);
            assertEquals(labels.size() + 1, scalarLong(connection, "SELECT COUNT(*) FROM consultation_registrations"));
            assertIntegrityViolation(connection, "UPDATE consultation_registrations SET program_name = NULL");
            assertEquals(0, upgrade.migrate().migrationsExecuted);
        }
    }

    @Test
    void userPhoneUpgradePreservesExistingAccountsAndAllowsOptionalPhoneNumbers() throws Exception {
        String url = databaseUrl();
        Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").target("3").load().migrate();
        Map<Long, List<Object>> existingUsers;
        try (Connection connection = connection(url)) {
            execute(connection, "UPDATE m_user SET full_name = 'Existing user' WHERE email = 'user1@erhms.local'");
            existingUsers = userDetails(connection);
        }

        Flyway upgrade = Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").target("4").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(existingUsers, userDetails(connection));
            assertEquals(existingUsers.size(), scalarLong(connection, "SELECT COUNT(*) FROM m_user WHERE phone IS NULL"));
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT phone FROM m_user WHERE 1 = 0")) {
                var metadata = result.getMetaData();
                assertEquals(Types.VARCHAR, metadata.getColumnType(1));
                assertEquals(20, metadata.getPrecision(1));
                assertEquals(java.sql.ResultSetMetaData.columnNullable, metadata.isNullable(1));
            }

            execute(connection, "UPDATE m_user SET phone = ? WHERE email = ?", "+84901234567", "user1@erhms.local");
            assertEquals(Set.of("+84901234567"), names(connection,
                    "SELECT phone FROM m_user WHERE email = 'user1@erhms.local'"));
            assertEquals(existingUsers, userDetails(connection));
            execute(connection, "UPDATE m_user SET phone = NULL WHERE email = 'user1@erhms.local'");
            assertEquals(existingUsers.size(), scalarLong(connection, "SELECT COUNT(*) FROM m_user WHERE phone IS NULL"));
            assertEquals(0, upgrade.migrate().migrationsExecuted);
        }
    }

    @Test
    void demoAccountsAndRequestsHaveUsableCredentialsAndConsistentOwnership() throws Exception {
        String url = databaseUrl();
        flyway(url).migrate();
        try (Connection connection = connection(url)) {
            assertEquals(Set.of("ADMIN", "LECTURER", "STUDENT", "ACCOUNTANT",
                    "IT_SUPPORT", "MANAGER", "HR"), names(connection, "SELECT code FROM m_role"));
            var encoder = new BCryptPasswordEncoder();
            Set<String> accounts = new HashSet<>();
            try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("""
                    SELECT u.user_id, u.email, u.password_hash, u.full_name, r.code
                    FROM m_user u JOIN m_role r ON r.role_id = u.role_id
                    """)) {
                while (result.next()) {
                    String email = result.getString("email");
                    accounts.add(email);
                    assertTrue(result.getLong("user_id") > 0);
                    assertFalse(result.getString("full_name").isBlank());
                    assertTrue(encoder.matches(PASSWORD, result.getString("password_hash")), email);
                    assertEquals(email.equals("manager@erhms.local") ? "MANAGER" : "HR",
                            result.getString("code"));
                }
            }
            assertEquals(Set.of("user1@erhms.local", "user2@erhms.local", "manager@erhms.local"), accounts);

            Map<String, String> expectedStates = new LinkedHashMap<>();
            expectedStates.put("00000000-0000-0000-0000-000000000101", "DRAFT");
            expectedStates.put("00000000-0000-0000-0000-000000000102", "SUBMITTED");
            expectedStates.put("00000000-0000-0000-0000-000000000103", "REVISION_REQUIRED");
            expectedStates.put("00000000-0000-0000-0000-000000000104", "APPROVED");
            expectedStates.put("00000000-0000-0000-0000-000000000105", "CLOSED");
            Map<String, String> lastActions = Map.of(
                    "DRAFT", "CREATED", "SUBMITTED", "SUBMIT",
                    "REVISION_REQUIRED", "REQUEST-REVISION", "APPROVED", "APPROVE", "CLOSED", "CLOSE");
            Map<String, Long> expectedVersions = Map.of(
                    "DRAFT", 0L, "SUBMITTED", 1L, "REVISION_REQUIRED", 2L, "APPROVED", 2L, "CLOSED", 3L);
            LocalDate today;
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT CURRENT_DATE")) {
                assertTrue(result.next());
                today = result.getObject(1, LocalDate.class);
            }
            try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("""
                    SELECT r.id, r.status, r.version, r.needed_by, r.review_note, r.created_at, r.updated_at, u.email
                    FROM recruitment_requests r JOIN m_user u ON u.user_id = r.created_by ORDER BY r.id
                    """)) {
                int index = 0;
                while (result.next()) {
                    String id = result.getObject("id", UUID.class).toString();
                    assertEquals(expectedStates.get(id), result.getString("status"));
                    assertEquals(expectedVersions.get(result.getString("status")), result.getLong("version"));
                    try (var history = connection.prepareStatement("""
                            SELECT action FROM request_events WHERE request_id = ?
                            ORDER BY occurred_at DESC, id DESC FETCH FIRST ROW ONLY
                            """)) {
                        history.setObject(1, UUID.fromString(id));
                        try (ResultSet latestEvent = history.executeQuery()) {
                            assertTrue(latestEvent.next());
                            assertEquals(lastActions.get(result.getString("status")), latestEvent.getString(1));
                        }
                    }
                    assertEquals(index < 3 ? "user1@erhms.local" : "user2@erhms.local",
                            result.getString("email"));
                    assertFalse(result.getObject("needed_by", LocalDate.class).isBefore(today));
                    assertFalse(result.getTimestamp("created_at").after(result.getTimestamp("updated_at")));
                    if ("REVISION_REQUIRED".equals(result.getString("status"))) {
                        assertNotNull(result.getString("review_note"));
                        assertFalse(result.getString("review_note").isBlank());
                    }
                    index++;
                }
                assertEquals(5, index);
            }
            assertEquals(5, scalarLong(connection, """
                    SELECT COUNT(*) FROM recruitment_requests r
                    WHERE EXISTS (SELECT 1 FROM request_events e
                                  WHERE e.request_id = r.id AND e.actor_id = r.created_by AND e.action = 'CREATED')
                    """));
            assertEquals(0, scalarLong(connection, """
                    SELECT COUNT(*) FROM request_events e JOIN m_user u ON u.user_id = e.actor_id
                    JOIN m_role r ON r.role_id = u.role_id
                    WHERE e.action IN ('APPROVE', 'REQUEST-REVISION', 'CLOSE') AND r.code <> 'MANAGER'
                    """));
            assertEquals(0, scalarLong(connection, """
                    SELECT COUNT(*) FROM request_events e JOIN recruitment_requests r ON r.id = e.request_id
                    WHERE e.action IN ('CREATED', 'SUBMIT') AND e.actor_id <> r.created_by
                    """));
            assertEquals(0, scalarLong(connection, """
                    SELECT COUNT(*) FROM recruitment_requests r
                    WHERE (SELECT COUNT(*) FROM request_events e WHERE e.request_id = r.id) <> r.version + 1
                    """));
        }
    }

    @Test
    void sequencesContinueAfterDemoRowsWithoutDuplicateIds() throws Exception {
        String url = databaseUrl();
        flyway(url).migrate();
        try (Connection connection = connection(url)) {
            long previousRoleId = scalarLong(connection, "SELECT MAX(role_id) FROM m_role");
            long previousUserId = scalarLong(connection, "SELECT MAX(user_id) FROM m_user");
            execute(connection, "INSERT INTO m_role (code, name) VALUES ('FIRST_NEW_ROLE', 'First role')");
            execute(connection, "INSERT INTO m_role (code, name) VALUES ('SECOND_NEW_ROLE', 'Second role')");
            long firstRoleId = scalarLong(connection,
                    "SELECT role_id FROM m_role WHERE code = 'FIRST_NEW_ROLE'");
            long secondRoleId = scalarLong(connection,
                    "SELECT role_id FROM m_role WHERE code = 'SECOND_NEW_ROLE'");
            assertTrue(firstRoleId > previousRoleId);
            assertEquals(firstRoleId + 1, secondRoleId);
            execute(connection, """
                    INSERT INTO m_user (email, password_hash, full_name, role_id)
                    VALUES ('first-new@example.com', 'new-hash', 'First User', ?)
                    """, firstRoleId);
            execute(connection, """
                    INSERT INTO m_user (email, password_hash, full_name, role_id)
                    VALUES ('second-new@example.com', 'new-hash', 'Second User', ?)
                    """, firstRoleId);
            long firstUserId = scalarLong(connection,
                    "SELECT user_id FROM m_user WHERE email = 'first-new@example.com'");
            long secondUserId = scalarLong(connection,
                    "SELECT user_id FROM m_user WHERE email = 'second-new@example.com'");
            assertTrue(firstUserId > previousUserId);
            assertEquals(firstUserId + 1, secondUserId);
            assertEquals(5, scalarLong(connection, "SELECT COUNT(DISTINCT user_id) FROM m_user"));
            assertEquals(9, scalarLong(connection, "SELECT COUNT(DISTINCT role_id) FROM m_role"));
        }
    }

    @Test
    void foreignKeysAndBusinessConstraintsProtectTheSeededSchema() throws Exception {
        String url = databaseUrl();
        flyway(url).migrate();
        try (Connection connection = connection(url)) {
            assertIntegrityViolation(connection, "UPDATE m_user SET role_id = NULL");
            assertIntegrityViolation(connection, "UPDATE m_user SET role_id = 9223372036854775807");
            assertIntegrityViolation(connection, "DELETE FROM m_role WHERE code = 'HR'");
            assertIntegrityViolation(connection, "DELETE FROM m_user WHERE email = 'user1@erhms.local'");
            assertIntegrityViolation(connection, "DELETE FROM m_user WHERE email = 'manager@erhms.local'");
            assertIntegrityViolation(connection, "UPDATE recruitment_requests SET created_by = NULL");
            assertIntegrityViolation(connection, "UPDATE recruitment_requests SET created_by = 9223372036854775807");
            assertIntegrityViolation(connection, "UPDATE request_events SET actor_id = NULL");
            assertIntegrityViolation(connection, "UPDATE request_events SET actor_id = 9223372036854775807");
            assertIntegrityViolation(connection,
                    "UPDATE request_events SET request_id = '99999999-0000-0000-0000-000000000001'");
            assertIntegrityViolation(connection, "INSERT INTO m_role (code, name) VALUES ('HR', 'Duplicate')");
            assertIntegrityViolation(connection, """
                    INSERT INTO m_user (email, password_hash, full_name, role_id)
                    SELECT 'user1@erhms.local', 'duplicate-hash', 'Duplicate', role_id
                    FROM m_role WHERE code = 'HR'
                    """);
            assertIntegrityViolation(connection, "UPDATE recruitment_requests SET quantity = 0");
            assertIntegrityViolation(connection, "UPDATE recruitment_requests SET quantity = 10001");
            assertIntegrityViolation(connection, "UPDATE recruitment_requests SET shift = 'INVALID'");
            assertIntegrityViolation(connection, "UPDATE recruitment_requests SET status = 'INVALID'");
        }
    }

    @Test
    void historicalRoleUpgradePreservesAccountsAndUnknownRolesWhileRemappingKnownMeanings() throws Exception {
        String url = databaseUrl();
        migrateThroughVersionFive(url);
        Map<Long, List<Object>> expectedUsers;
        Map<Long, Long> newIds = Map.of(1L, 7L, 2L, 6L, 3L, 1L, 4L, 2L, 5L, 3L,
                6L, 4L, 7L, 5L, 8L, 6L, 9L, 7L, 11L, 7L);
        try (Connection connection = connection(url)) {
            execute(connection, "INSERT INTO m_role (role_id, code, name) VALUES (10, 'OUTSIDE', 'Keep custom role')");
            execute(connection, "INSERT INTO m_role (role_id, code, name) VALUES (11, 'EMPLOYER_HR', 'Legacy recruiter')");
            for (long roleId = 1; roleId <= 11; roleId++) {
                execute(connection, """
                        INSERT INTO m_user (email, password_hash, full_name, role_id, phone)
                        VALUES (?, 'existing-hash', 'Preserved account', ?, '0901234567')
                        """, "role-" + roleId + "@example.com", roleId);
            }
            execute(connection, "UPDATE m_user SET account_enabled = FALSE, account_locked = TRUE WHERE role_id = 10");
            expectedUsers = userDetails(connection);
            expectedUsers.replaceAll((id, values) -> List.of(values.get(0), values.get(1), values.get(2),
                    newIds.getOrDefault((Long) values.get(3), (Long) values.get(3))));
        }

        Flyway upgrade = flywayThroughVersionSix(url);
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertFixedRoleIds(connection);
            assertEquals(expectedUsers, userDetails(connection));
            assertEquals(8, scalarLong(connection, "SELECT COUNT(*) FROM m_role"));
            assertEquals(Set.of("Keep custom role"), names(connection, "SELECT name FROM m_role WHERE role_id = 10"));
            assertEquals(1, scalarLong(connection, """
                    SELECT COUNT(*) FROM m_user WHERE email = 'role-10@example.com' AND role_id = 10
                    AND account_enabled = FALSE AND account_locked = TRUE AND phone = '0901234567'
                    """));
            assertEquals(11, scalarLong(connection, "SELECT COUNT(*) FROM m_user WHERE phone = '0901234567'"));
            assertEquals(0, upgrade.migrate().migrationsExecuted);
        }
    }

    @Test
    void manuallyFixedRoleIdsAndUnsupportedExtrasAreLeftUnchanged() throws Exception {
        String url = databaseUrl();
        migrateThroughVersionFive(url);
        Map<Long, List<Object>> usersBefore;
        Map<Long, List<String>> rolesBefore;
        try (Connection connection = connection(url)) {
            // Keep user rows and their request/event ownership intact while modeling the user's manual setup.
            execute(connection, "UPDATE m_user SET role_id = 9");
            execute(connection, "DELETE FROM m_role WHERE role_id <> 9");
            execute(connection, "UPDATE m_role SET code = 'TEMP_HR' WHERE role_id = 9");
            List<String> codes = List.of("ADMIN", "LECTURER", "STUDENT", "ACCOUNTANT", "IT_SUPPORT", "MANAGER", "HR");
            for (int index = 0; index < codes.size(); index++) {
                execute(connection, "INSERT INTO m_role (role_id, code, name) VALUES (?, ?, ?)",
                        index + 1L, codes.get(index), "Existing label " + codes.get(index));
            }
            execute(connection, "UPDATE m_user SET role_id = 7");
            execute(connection, "UPDATE m_user SET role_id = 6 WHERE email = 'manager@erhms.local'");
            execute(connection, "DELETE FROM m_role WHERE role_id = 9");
            execute(connection, "INSERT INTO m_role (role_id, code, name) VALUES (8, 'OUTSIDE', 'Unsupported role')");
            execute(connection, "INSERT INTO m_role (role_id, code, name) VALUES (9, 'USER', 'Unsupported legacy role')");
            execute(connection, """
                    INSERT INTO m_user (email, password_hash, full_name, role_id)
                    VALUES ('outside@example.com', 'existing-hash', 'Outside account', 8)
                    """);
            usersBefore = userDetails(connection);
            rolesBefore = roleDetails(connection);
        }

        assertEquals(1, flywayThroughVersionSix(url).migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertFixedRoleIds(connection);
            assertEquals(usersBefore, userDetails(connection));
            assertEquals(rolesBefore, roleDetails(connection));
        }
    }

    @Test
    void arbitraryRoleIdsAreNotGrantedCanonicalPermissionsByMigration() throws Exception {
        String url = databaseUrl();
        migrateThroughVersionFive(url);
        Map<Long, List<Object>> usersBefore;
        Map<Long, List<String>> rolesBefore;
        try (Connection connection = connection(url)) {
            // An ADMIN code at ID 8 is invalid under the fixed-ID contract and must stay invalid.
            execute(connection, "UPDATE m_role SET code = 'OLD_ADMIN' WHERE role_id = 3");
            execute(connection, "UPDATE m_role SET code = 'OLD_MANAGER' WHERE role_id = 8");
            execute(connection, "UPDATE m_role SET code = 'ADMIN' WHERE role_id = 8");
            execute(connection, "UPDATE m_user SET role_id = 8 WHERE email = 'user1@erhms.local'");
            usersBefore = userDetails(connection);
            rolesBefore = roleDetails(connection);
        }

        assertEquals(1, flywayThroughVersionSix(url).migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(usersBefore, userDetails(connection));
            assertEquals(rolesBefore, roleDetails(connection));
            assertEquals(8, scalarLong(connection, "SELECT role_id FROM m_role WHERE code = 'ADMIN'"));
        }
    }

    @Test
    void passwordRecoveryUpgradePreservesAllExistingRowsAndCreatesNoResetSecrets() throws Exception {
        String url = databaseUrl();
        flywayThroughVersionSix(url).migrate();
        Map<String, List<List<String>>> before;
        try (Connection connection = connection(url)) {
            long learner = scalarLong(connection, "SELECT user_id FROM m_user WHERE email = 'user1@erhms.local'");
            long lecturer = scalarLong(connection, "SELECT user_id FROM m_user WHERE email = 'manager@erhms.local'");
            execute(connection, "UPDATE m_user SET phone = '0901234567' WHERE user_id = ?", learner);
            execute(connection, "UPDATE m_user SET account_enabled = FALSE, account_locked = TRUE WHERE user_id = ?", lecturer);
            UUID consultation = UUID.randomUUID(), trainingClass = UUID.randomUUID(), enrollment = UUID.randomUUID();
            UUID session = UUID.randomUUID(), contract = UUID.randomUUID(), equipment = UUID.randomUUID();
            OffsetDateTime instant = OffsetDateTime.parse("2026-10-28T09:00:00+07:00");
            execute(connection, "INSERT INTO user_login_events (id, user_id, occurred_at) VALUES (?, ?, ?)",
                    UUID.randomUUID(), learner, instant);
            execute(connection, """
                    INSERT INTO consultation_registrations
                        (id, full_name, phone, email, contact_time, description, created_date, program_name)
                    VALUES (?, 'Existing learner', '0901234567', 'existing@example.com', 'morning',
                        'Keep consultation details', ?, 'Điện công nghiệp')
                    """, consultation, instant);
            execute(connection, """
                    INSERT INTO training_classes (id, code, name, lecturer_id, status, total_sessions)
                    VALUES (?, 'MIGRATION-CLASS', 'Lớp hiện có', ?, 'ACTIVE', 20)
                    """, trainingClass, lecturer);
            execute(connection, """
                    INSERT INTO training_enrollments (id, class_id, student_id, status, assignment_status, records_complete)
                    VALUES (?, ?, ?, 'ACTIVE', 'CONFIRMED', TRUE)
                    """, enrollment, trainingClass, learner);
            execute(connection, """
                    INSERT INTO training_sessions (id, class_id, title, starts_at, ends_at, room, attendance_finalized)
                    VALUES (?, ?, 'Buổi học hiện có', ?, ?, 'Phòng 1', TRUE)
                    """, session, trainingClass, instant, instant.plusHours(2));
            execute(connection, "INSERT INTO training_attendance (id, session_id, student_id, status) VALUES (?, ?, ?, 'PRESENT')",
                    UUID.randomUUID(), session, learner);
            execute(connection, "INSERT INTO training_grades (id, enrollment_id, title, score, published_at) VALUES (?, ?, 'Bài kiểm tra', 8.50, ?)",
                    UUID.randomUUID(), enrollment, instant);
            execute(connection, """
                    INSERT INTO training_contracts (id, code, student_id, consultation_id, tuition_due, deposit_due, status)
                    VALUES (?, 'MIGRATION-CONTRACT', ?, ?, 12000000, 1000000, 'ACTIVE')
                    """, contract, learner, consultation);
            execute(connection, """
                    INSERT INTO financial_transactions (id, contract_id, kind, amount, status)
                    VALUES (?, ?, 'TUITION', 5000000, 'CONFIRMED')
                    """, UUID.randomUUID(), contract);
            execute(connection, "INSERT INTO equipment_assets (id, code, name, status) VALUES (?, 'MIGRATION-ASSET', 'Bộ thực hành điện', 'ASSIGNED')",
                    equipment);
            execute(connection, """
                    INSERT INTO equipment_requests (id, requested_by, class_id, title, quantity, status)
                    VALUES (?, ?, ?, 'Yêu cầu hiện có', 2, 'DELIVERED')
                    """, UUID.randomUUID(), lecturer, trainingClass);
            execute(connection, """
                    INSERT INTO equipment_loans (id, asset_id, student_id, class_id, received_at, deposit_amount)
                    VALUES (?, ?, ?, ?, ?, 1000000)
                    """, UUID.randomUUID(), equipment, learner, trainingClass, instant);
            execute(connection, """
                    INSERT INTO equipment_incidents (id, asset_id, reported_by, description, status, compensation_due)
                    VALUES (?, ?, ?, 'Mô tả sự cố hiện có', 'IN_PROGRESS', 250000)
                    """, UUID.randomUUID(), equipment, lecturer);
            execute(connection, """
                    INSERT INTO consultation_followups (id, consultation_id, assigned_to, status, appointment_at)
                    VALUES (?, ?, ?, 'APPOINTMENT', ?)
                    """, UUID.randomUUID(), consultation, lecturer, instant.plusDays(1));
            before = preRecoverySnapshot(connection);
            for (var entry : before.entrySet()) assertFalse(entry.getValue().isEmpty(), entry.getKey());
        }

        Flyway upgrade = Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("7").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        try (Connection connection = connection(url)) {
            assertEquals(before, preRecoverySnapshot(connection));
            assertEquals(3, scalarLong(connection, "SELECT COUNT(*) FROM m_user WHERE credentials_version = 0"));
            assertEquals(0, scalarLong(connection, "SELECT COUNT(*) FROM password_reset_challenges"));
            assertEquals(0, scalarLong(connection, "SELECT COUNT(*) FROM password_reset_rate_limits"));
            assertIntegrityViolation(connection, "UPDATE m_user SET credentials_version = NULL");
            execute(connection, """
                    INSERT INTO m_user (email, password_hash, full_name, role_id)
                    VALUES ('new-after-v7@example.com', 'existing-test-hash', 'New account', 3)
                    """);
            assertEquals(0, scalarLong(connection,
                    "SELECT credentials_version FROM m_user WHERE email = 'new-after-v7@example.com'"));
            assertEquals(0, upgrade.migrate().migrationsExecuted);
        }
    }

    private static Map<String, List<List<String>>> preRecoverySnapshot(Connection connection) throws SQLException {
        Map<String, List<List<String>>> tables = new LinkedHashMap<>();
        for (String table : names(connection, """
                SELECT LOWER(table_name) FROM information_schema.tables
                WHERE table_schema = CURRENT_SCHEMA()
                    AND LOWER(table_name) NOT IN ('flyway_schema_history', 'password_reset_challenges', 'password_reset_rate_limits')
                """)) {
            String columns = table.equals("m_user")
                    ? "user_id, email, password_hash, full_name, role_id, phone, account_enabled, account_locked" : "*";
            List<List<String>> rows = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT " + columns + " FROM " + table + " ORDER BY 1")) {
                while (result.next()) {
                    List<String> row = new ArrayList<>();
                    for (int index = 1; index <= result.getMetaData().getColumnCount(); index++) row.add(result.getString(index));
                    rows.add(row);
                }
            }
            tables.put(table, rows);
        }
        return tables;
    }

    @Test
    void administrationUpgradePreservesUsersAndBackfillsOperationalHistory() throws Exception {
        String url=databaseUrl();
        Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("7").load().migrate();
        Map<Long,List<Object>> before;
        UUID loginId=UUID.randomUUID();
        try(Connection connection=connection(url)) {
            before=userDetails(connection);
            execute(connection,"UPDATE m_user SET account_enabled=FALSE,account_locked=TRUE WHERE user_id=1");
            execute(connection,"INSERT INTO user_login_events(id,user_id,occurred_at) VALUES (?,1,CURRENT_TIMESTAMP)",loginId);
        }
        assertEquals(1,Flyway.configure().dataSource(url,"sa","").locations("classpath:db/migration").target("8").load().migrate().migrationsExecuted);
        try(Connection connection=connection(url)) {
            assertEquals(before,userDetails(connection));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM m_user WHERE user_id=1 AND account_enabled=FALSE AND account_locked=TRUE AND admin_version=0"));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM system_audit_log WHERE id='"+loginId+"' AND action_code='LOGIN'"));
            assertEquals(13,scalarLong(connection,"SELECT COUNT(*) FROM system_audit_log WHERE action_code LIKE 'RECRUITMENT_%'"));
            assertEquals(20,scalarLong(connection,"SELECT COUNT(*) FROM role_function"));
            assertEquals(1,scalarLong(connection,"SELECT COUNT(*) FROM system_settings"));
            assertIntegrityViolation(connection,"INSERT INTO role_function(role_id,function_code) VALUES (1,'USER_ACCOUNTS')");
        }
    }

    private static void migrateThroughVersionFive(String url) {
        Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").target("5").load().migrate();
    }

    private static Flyway flywayThroughVersionSix(String url) {
        return Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").target("6").load();
    }

    private static void assertFixedRoleIds(Connection connection) throws SQLException {
        assertEquals(Map.of(1L, List.of("ADMIN"), 2L, List.of("LECTURER"), 3L, List.of("STUDENT"),
                        4L, List.of("ACCOUNTANT"), 5L, List.of("IT_SUPPORT"), 6L, List.of("MANAGER"), 7L, List.of("HR")),
                roleCodes(connection));
    }

    private static Map<Long, List<String>> roleCodes(Connection connection) throws SQLException {
        Map<Long, List<String>> roles = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT role_id, code FROM m_role WHERE role_id BETWEEN 1 AND 7 ORDER BY role_id")) {
            while (result.next()) roles.put(result.getLong(1), List.of(result.getString(2)));
        }
        return roles;
    }

    private static Map<Long, List<String>> roleDetails(Connection connection) throws SQLException {
        Map<Long, List<String>> roles = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT role_id, code, name FROM m_role ORDER BY role_id")) {
            while (result.next()) roles.put(result.getLong(1), List.of(result.getString(2), result.getString(3)));
        }
        return roles;
    }

    private static Map<Long, List<Object>> userDetails(Connection connection) throws SQLException {
        Map<Long, List<Object>> users = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("""
                SELECT user_id, email, password_hash, full_name, role_id FROM m_user ORDER BY user_id
                """)) {
            while (result.next()) {
                users.put(result.getLong("user_id"), List.of(result.getString("email"),
                        result.getString("password_hash"), result.getString("full_name"), result.getLong("role_id")));
            }
        }
        return users;
    }

    private static Set<String> columnNames(Connection connection, String table) throws SQLException {
        return names(connection, "SELECT LOWER(column_name) FROM information_schema.columns"
                + " WHERE table_schema = CURRENT_SCHEMA() AND LOWER(table_name) = '" + table + "'");
    }

    private static Set<String> names(Connection connection, String sql) throws SQLException {
        Set<String> names = new HashSet<>();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) names.add(result.getString(1));
        }
        return names;
    }

    private static void assertBigint(Connection connection, String table, String column) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT " + column + " FROM " + table + " WHERE 1 = 0")) {
            assertEquals(Types.BIGINT, result.getMetaData().getColumnType(1), table + "." + column);
        }
    }

    private static long scalarLong(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getLong(1);
        }
    }

    private static void execute(Connection connection, String sql, Object... values) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) statement.setObject(index + 1, values[index]);
            statement.executeUpdate();
        }
    }

    private static void assertIntegrityViolation(Connection connection, String sql) {
        SQLException exception = assertThrows(SQLException.class, () -> execute(connection, sql));
        assertTrue(exception.getSQLState().startsWith("23"), exception.getMessage());
    }

    private static String databaseUrl() {
        return "jdbc:h2:mem:fresh_database_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    }

    private static Connection connection(String url) throws SQLException {
        return DriverManager.getConnection(url, "sa", "");
    }

    private static Flyway flyway(String url) {
        return Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration").load();
    }
}
