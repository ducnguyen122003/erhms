package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.CohortImportService;
import com.erhms.workspace.StudentCodes;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:cohort_import;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "logging.level.root=WARN", "debug=false"})
@ActiveProfiles("test")
class CohortImportIntegrationTest {
    private static final List<String> HEADER = List.of("Mã học viên", "Họ và tên", "Ngày sinh", "Giới tính", "Địa chỉ", "Số điện thoại", "Email", "CCCD");
    @Autowired CohortImportService importer;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired PasswordEncoder passwords;
    @TempDir Path folder;

    @Test
    void importsAccountsContractsClassesAndKitsOnceAndKeepsTheCodesOfTheFile() throws Exception {
        String run = tag();
        var staff = staff(run);
        Path file = workbook("cohort.xlsx", new Object[][]{
                {"LT260111", "Nguyễn Chí Việt", 39260.0, "Nam", "Phường Minh Xuân, Tỉnh Tuyên Quang", "0845859051", run + "a@learners.test", "008207313986"},
                {"LT260112", "Lê Mạnh Vinh", 36629.0, "Nam", "Phường Tô Hiệu, Tỉnh Sơn La", 969584613.0, run + "b@learners.test", 14200653175.0},
                {"LT260113", "Nguyễn Thanh Oanh", "06/01/1997", "Nữ", "Phường Tô Hiệu, Tỉnh Sơn La", "0331212525", run + "c@learners.test", "014197210839"},
                {"PC260114", "Lê Công Duy", 38423.0, "Nam", "Phường Hồng Bàng, Thành phố Hải Phòng", "0372842285", run + "d@learners.test", "031205327212"},
                {"PC260115", "Lương Văn Tài", 39351.0, "Nam", "Phường Tân Phong, Tỉnh Lai Châu", "0874444858", run + "e@learners.test", "012207077571"},
                {"DT260116", "Lê Nhật Khánh", 38267.0, "Nam", "Phường Hoa Lư, Tỉnh Ninh Bình", "0529798919", run + "f@learners.test", "037204059816"},
                {"DL260117", "Lê Tuấn Đạt", 36469.0, "Nam", "Phường Thục Phán, Tỉnh Cao Bằng", "0323458564", run + "g@learners.test", "004099103464"}});
        LocalDate monday = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        var result = importer.run(options(file, staff, monday, 2, false));

        assertFalse(result.alreadyImported());
        assertEquals(7, result.learners());
        assertEquals(7, result.assets());
        // At most two learners per class: LT 2+1, PC 2, DT 1, DL 1.
        assertEquals(List.of(2, 1, 2, 1, 1), result.classes().stream().map(CohortImportService.ClassResult::learners).toList());
        assertTrue(result.classes().get(0).name().startsWith("Sửa chữa máy tính Laptop chuyên nghiệp - K26 Lớp 01"));

        long student = jdbc.queryForObject("SELECT user_id FROM m_user WHERE email=?", Long.class, run + "b@learners.test");
        User account = users.findWithRoleById(student).orElseThrow();
        assertEquals("STUDENT", account.getRoleCode());
        assertEquals("LT260112", account.getStudentCode());
        assertEquals("0969584613", account.phone, "a phone typed as a number keeps its leading zero");
        assertTrue(passwords.matches("12312345", account.passwordHash));
        var profile = jdbc.queryForMap("SELECT * FROM student_profiles WHERE user_id=?", student);
        assertEquals(LocalDate.of(1899, 12, 30).plusDays(36629).toString(), profile.get("date_of_birth").toString(), "Excel date serial 36629");
        assertEquals("014200653175", profile.get("identity_number"));
        assertEquals("Phường Tô Hiệu", profile.get("ward"));
        assertEquals("Tỉnh Sơn La", profile.get("province"));
        assertEquals("Lê", profile.get("family_name"));
        assertEquals("Vinh", profile.get("given_name"));
        assertEquals("K26", profile.get("cohort"));
        assertEquals(staff.get(0).id, ((Number) profile.get("manager_id")).longValue());
        assertEquals("1997-01-06", jdbc.queryForObject("SELECT CAST(date_of_birth AS VARCHAR) FROM student_profiles p JOIN m_user u ON u.user_id=p.user_id WHERE u.email=?",
                String.class, run + "c@learners.test"));

        var contract = jdbc.queryForMap("SELECT * FROM training_contracts WHERE student_id=?", student);
        assertEquals("ACTIVE", contract.get("status"));
        assertEquals(0, new BigDecimal("14200000").compareTo((BigDecimal) contract.get("tuition_due")));
        assertNotNull(contract.get("signature_approved_at"));
        assertNotNull(contract.get("class_id"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE contract_id=? AND status='CONFIRMED'", Integer.class, contract.get("id")));
        assertEquals("PROFILE_CREATED", jdbc.queryForObject("SELECT f.status FROM consultation_followups f WHERE f.consultation_id=?", String.class, contract.get("consultation_id")));
        var enrollment = jdbc.queryForMap("SELECT * FROM training_enrollments WHERE student_id=?", student);
        assertEquals("ACTIVE", enrollment.get("status"));
        assertEquals("CONFIRMED", enrollment.get("assignment_status"));
        assertEquals(contract.get("class_id"), enrollment.get("class_id"));
        var loan = jdbc.queryForMap("SELECT l.*,a.status AS asset_status,r.status AS request_status FROM equipment_loans l JOIN equipment_assets a ON a.id=l.asset_id JOIN equipment_requests r ON r.id=l.request_id WHERE l.student_id=?", student);
        assertEquals("ACTIVE", loan.get("return_status"));
        assertEquals("ASSIGNED", loan.get("asset_status"));
        assertEquals("DELIVERED", loan.get("request_status"));

        var classroom = jdbc.queryForMap("SELECT cl.*,u.role_id AS lecturer_role FROM training_classes cl JOIN m_user u ON u.user_id=cl.lecturer_id WHERE cl.id=?", contract.get("class_id"));
        assertEquals(2, ((Number) classroom.get("lecturer_role")).intValue());
        assertEquals(2, ((Number) classroom.get("capacity")).intValue());
        assertTrue(((Number) classroom.get("total_sessions")).intValue() > 40);
        String lecturerEmail = jdbc.queryForObject("SELECT email FROM m_user WHERE user_id=?", String.class, classroom.get("lecturer_id"));
        assertTrue(lecturerEmail.endsWith("@import.test"));
        assertTrue(passwords.matches("12312345", jdbc.queryForObject("SELECT password_hash FROM m_user WHERE user_id=?", String.class, classroom.get("lecturer_id"))));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM training_sessions a JOIN training_sessions b ON a.id<b.id AND a.classroom_id=b.classroom_id
                  AND a.starts_at<b.ends_at AND b.starts_at<a.ends_at
                """, Integer.class), "no two sessions share a room at the same time");

        // Importing the same file again changes nothing.
        long accounts = jdbc.queryForObject("SELECT COUNT(*) FROM m_user", Long.class);
        assertTrue(importer.run(options(file, staff, monday, 2, false)).alreadyImported());
        assertEquals(accounts, jdbc.queryForObject("SELECT COUNT(*) FROM m_user", Long.class));
    }

    @Test
    void dryRunsAndInvalidFilesWriteNothing() throws Exception {
        String run = tag();
        var staff = staff(run);
        long accounts = jdbc.queryForObject("SELECT COUNT(*) FROM m_user", Long.class);
        Path valid = workbook("dry.xlsx", new Object[][]{
                {"PC260221", "Trần Văn Thử", 37000.0, "Nam", "Phường Hạ Long, Tỉnh Quảng Ninh", "0911222333", run + "x@learners.test", "022206659893"}});
        var preview = importer.run(options(valid, staff, null, 30, true));
        assertTrue(preview.dryRun());
        assertEquals(1, preview.classes().size());
        assertEquals(accounts, jdbc.queryForObject("SELECT COUNT(*) FROM m_user", Long.class));

        Path invalid = workbook("invalid.xlsx", new Object[][]{
                {"XX260001", "Sai Mã", 37000.0, "Nam", "Hà Nội", "0911222334", run + "y@learners.test", "022206659894"},
                {"DT260222", "Trùng Email", 37000.0, "Nam", "Hà Nội", "0911222335", run + "y@learners.test", "022206659895"},
                {"DL260222", "Trùng Số Thứ Tự", 37000.0, "Nam", "Hà Nội", "0911222336", run + "z@learners.test", "022206659896"},
                {"LT260223", "Chưa Đủ Tuổi", "01/01/2015", "Nam", "Hà Nội", "0911222337", run + "w@learners.test", "022206659897"}});
        var failure = assertThrows(IllegalArgumentException.class, () -> importer.run(options(invalid, staff, null, 30, false)));
        assertTrue(failure.getMessage().contains("Dòng 2: mã học viên 'XX260001'"), failure.getMessage());
        assertTrue(failure.getMessage().contains("Trùng email"), failure.getMessage());
        assertTrue(failure.getMessage().contains("số thứ tự trong cùng năm"), failure.getMessage());
        assertTrue(failure.getMessage().contains("chưa đủ 18 tuổi"), failure.getMessage());

        // An e-mail that already belongs to someone else stops the whole import.
        Path taken = workbook("taken.xlsx", new Object[][]{
                {"PC260224", "Người Mới", 37000.0, "Nam", "Hà Nội", "0911222338", run + "n@learners.test", "022206659898"},
                {"PC260225", "Trùng Tài Khoản", 37000.0, "Nam", "Hà Nội", "0911222339", staff.get(1).email, "022206659899"}});
        var conflict = assertThrows(IllegalStateException.class, () -> importer.run(options(taken, staff, null, 30, false)));
        assertTrue(conflict.getMessage().contains("đã thuộc một tài khoản khác"), conflict.getMessage());
        assertEquals(accounts, jdbc.queryForObject("SELECT COUNT(*) FROM m_user", Long.class));
    }

    @Test
    void newCodesTakeTheFirstFreeNumberOfTheYearAcrossAllMajors() {
        String run = tag();
        User first = user("STUDENT", run + "-1"), second = user("STUDENT", run + "-2"), third = user("STUDENT", run + "-3");
        jdbc.update("UPDATE m_user SET student_code=? WHERE user_id=?", "LT950001", first.id);
        jdbc.update("UPDATE m_user SET student_code=? WHERE user_id=?", "PC950003", second.id);
        assertEquals("DL950002", StudentCodes.assign(jdbc, third.id, "DL", 2095));
        assertEquals("DL950002", StudentCodes.assign(jdbc, third.id, "LT", 2095), "an existing code is kept");
        assertNull(StudentCodes.assign(jdbc, user("STUDENT", run + "-4").id, null, 2095), "no major, no code");
        assertEquals("LT", StudentCodes.prefix("Sửa chữa máy tính Laptop chuyên nghiệp"));
        assertEquals("DL", StudentCodes.prefix("Sửa chữa Điện lạnh, Điện gia dụng & Inverter"), "former course names still map");
        assertFalse(StudentCodes.valid("LT260000"));
        assertTrue(StudentCodes.valid("DT269999"));
    }

    private CohortImportService.Options options(Path file, List<User> staff, LocalDate startsOn, int classSize, boolean dryRun) {
        String group = "KIT-" + staff.get(0).email.substring(0, 6);
        return new CohortImportService.Options(file, "12312345", startsOn, classSize, staff.get(0).email, staff.get(1).email, staff.get(2).email,
                group, "import.test", dryRun);
    }

    private List<User> staff(String run) {
        // Rooms of this test only, so every class finds a free timetable.
        for (int room = 1; room <= 4; room++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO m_classroom(id,code,name,name_key,status) VALUES (?,?,?,?,'ACTIVE')", id, "Z" + run + room, "Phòng Z" + run + room, "phòng z" + run + room);
        }
        jdbc.update("INSERT INTO m_equipment_group(id,code,name,name_key,status) VALUES (?,?,?,?,'ACTIVE')",
                UUID.randomUUID(), "KIT-" + run, "Bộ kít " + run, "bộ kít " + run);
        return List.of(user("MANAGER", run + "-manager"), user("ACCOUNTANT", run + "-accountant"), user("IT_SUPPORT", run + "-it"));
    }

    private User user(String role, String name) {
        User user = new User();
        user.email = name + "@staff.test";
        user.fullName = "Kiểm thử " + role;
        user.passwordHash = "fixture";
        user.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(user);
    }

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 6);
    }

    private Path workbook(String name, Object[][] rows) throws Exception {
        Path file = folder.resolve(name);
        try (var workbook = new XSSFWorkbook(); OutputStream output = Files.newOutputStream(file)) {
            var sheet = workbook.createSheet("Hoc vien");
            var header = sheet.createRow(0);
            for (int column = 0; column < HEADER.size(); column++) header.createCell(column).setCellValue(HEADER.get(column));
            for (int index = 0; index < rows.length; index++) {
                var row = sheet.createRow(index + 1);
                for (int column = 0; column < rows[index].length; column++) {
                    Object value = rows[index][column];
                    if (value instanceof Double number) row.createCell(column).setCellValue(number);
                    else row.createCell(column).setCellValue(value.toString());
                }
            }
            workbook.write(output);
        }
        return file;
    }
}
