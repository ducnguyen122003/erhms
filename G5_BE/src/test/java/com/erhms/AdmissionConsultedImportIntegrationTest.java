package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.onboarding.StudentAccountMailer;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.EnrollmentCourses;
import com.erhms.workspace.FixedCourseCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:admission_consulted_import;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "logging.level.root=WARN", "debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdmissionConsultedImportIntegrationTest {
    private static final String IMPORT = "/api/workspace/admissions/consulted/import";
    private static final String TEMPLATE = "/api/workspace/admissions/consulted/import-template";
    private static final String LIST = "/api/workspace/screens/ListAdmissionApplication";
    private static final String MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String[] HEADERS = {"Họ và tên (*)", "Số điện thoại (*)", "Email (*)", "Khóa học đăng ký (*)",
            "Mã lớp dự kiến", "Ngày hẹn nộp hồ sơ", "Ghi chú tư vấn"};
    private static final List<String> DOCUMENT_TYPES = List.of("IDENTITY_CARD", "BIRTH_CERTIFICATE", "CURRICULUM_VITAE",
            "ID_PHOTO", "HEALTH_CERTIFICATE", "HIGH_SCHOOL_DIPLOMA");
    private static final byte[] PDF = "%PDF-1.4\nScanned document".getBytes(StandardCharsets.US_ASCII);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String LAPTOP = EnrollmentCourses.NAMES.get(0);

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    // Account creation sends the login details by email; no mail server in tests.
    @MockitoBean StudentAccountMailer mailer;
    private User hr;
    private LocalDate today;

    @BeforeEach
    void setup() {
        hr = actor("HR");
        today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
    }

    @Test
    void templateOffersTheFourCoursesAndListsClassesStillTakingLearners() throws Exception {
        String code = openClass(0);
        var response = mvc.perform(get(TEMPLATE).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MIME))
                .andExpect(header().string("Content-Disposition", containsString("mau-nhap-hoc-vien-da-chot-khoa.xlsx")))
                .andReturn().getResponse();
        Files.write(Path.of("target", "mau-nhap-hoc-vien-da-chot-khoa.xlsx"), response.getContentAsByteArray());
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertEquals("Hoc vien", sheet.getSheetName());
            assertNotNull(workbook.getSheet("Huong dan"));
            for (int column = 0; column < HEADERS.length; column++) {
                assertEquals(HEADERS[column], sheet.getRow(0).getCell(column).getStringCellValue());
            }
            assertEquals("@", sheet.getColumnStyle(1).getDataFormatString());
            assertEquals("@", sheet.getColumnStyle(5).getDataFormatString());
            for (Row row : sheet) {
                if (row.getRowNum() == 0) continue;
                for (var cell : row) assertEquals(CellType.BLANK, cell.getCellType(), "The template must not import example learners");
            }
            var validations = sheet.getDataValidations();
            assertEquals(2, validations.size(), "Course and class code should offer choices");
            assertTrue(validations.stream().map(validation -> validation.getValidationConstraint().getExplicitListValues())
                    .anyMatch(values -> values != null && List.of(values).equals(EnrollmentCourses.NAMES)));

            Sheet classes = workbook.getSheet("Lop hoc");
            assertNotNull(classes);
            Row listed = null;
            for (Row row : classes) if (row.getRowNum() > 0 && code.equals(row.getCell(0).getStringCellValue())) listed = row;
            assertNotNull(listed, "An open class of a fixed course is listed with its code");
            assertEquals(LAPTOP, listed.getCell(2).getStringCellValue());
            assertEquals("04/01/2027", listed.getCell(3).getStringCellValue());
            assertEquals("T2 · 08:00–10:00", listed.getCell(5).getStringCellValue());
            assertEquals(500, (int) listed.getCell(7).getNumericCellValue());
        }
    }

    @Test
    void importedLearnersWaitInDocumentAppointmentsAndOnlyNeedPapersAndAnAccount() throws Exception {
        String code = openClass(0);
        UUID classId = jdbc.queryForObject("SELECT id FROM training_classes WHERE code=?", UUID.class, code);
        LocalDate due = today.plusDays(5);
        byte[] template = mvc.perform(get(TEMPLATE).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(template))) {
            Sheet sheet = workbook.getSheetAt(0);
            put(sheet, 1, "  Nguyễn Văn An  ", " 0912.345-678 ", " AN.NGUYEN@GMAIL.COM ", " sửa chữa máy tính laptop chuyên nghiệp ",
                    " " + code.toLowerCase() + " ", due.format(DAY), " Học buổi tối. ");
            put(sheet, 3, "Trần Thị Bình", "+84987654321", "binh@gmail.com", EnrollmentCourses.NAMES.get(2), "", "", "");
            put(sheet, 4, "Lê Văn Cường", "0977000111", "cuong@gmail.com", EnrollmentCourses.NAMES.get(1), "", "", "");
            // A date pasted from another workbook arrives as an Excel date, not text.
            var dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(workbook.createDataFormat().getFormat("dd/mm/yyyy"));
            var pasted = sheet.getRow(4).createCell(5);
            pasted.setCellValue(today.plusDays(2));
            pasted.setCellStyle(dateStyle);
            upload(workbook).andExpect(status().isOk())
                    .andExpect(jsonPath("$.importedCount").value(3))
                    .andExpect(jsonPath("$.notice", containsString("Hẹn nộp hồ sơ")));
        }

        UUID an = registration("an.nguyen@gmail.com");
        var saved = jdbc.queryForMap("SELECT r.full_name,r.phone,r.program_name,r.enrollment_course,r.preferred_class_id,r.intake_source,r.imported_by,"
                + "f.status,f.assigned_to,f.channel,f.notes,f.document_due_on FROM consultation_registrations r JOIN consultation_followups f ON f.consultation_id=r.id WHERE r.id=?", an);
        assertEquals("Nguyễn Văn An", saved.get("full_name"));
        assertEquals("0912345678", saved.get("phone"));
        assertEquals(LAPTOP, saved.get("program_name"));
        assertEquals(LAPTOP, saved.get("enrollment_course"));
        assertEquals(classId, saved.get("preferred_class_id"));
        assertEquals("ADMISSION", saved.get("intake_source"));
        assertEquals(hr.id, ((Number) saved.get("imported_by")).longValue());
        assertEquals("DOCUMENT_APPOINTMENT", saved.get("status"));
        assertEquals(hr.id, ((Number) saved.get("assigned_to")).longValue());
        assertEquals("IN_PERSON", saved.get("channel"));
        assertEquals("Học buổi tối.", saved.get("notes"));
        assertEquals(due.toString(), saved.get("document_due_on").toString());
        String history = jdbc.queryForObject("SELECT content FROM consultation_notes WHERE consultation_id=? AND outcome='DOCUMENT_APPOINTMENT'", String.class, an);
        assertTrue(history.startsWith("Nhập từ Excel"), history);
        assertTrue(history.contains(LAPTOP) && history.contains(due.format(DAY)) && history.contains(code) && history.contains("Học buổi tối."), history);

        UUID binh = registration("binh@gmail.com");
        assertEquals(today, jdbc.queryForObject("SELECT document_due_on FROM consultation_followups WHERE consultation_id=?", LocalDate.class, binh),
                "An empty appointment date means the papers can be brought today");
        assertNull(jdbc.queryForObject("SELECT preferred_class_id FROM consultation_registrations WHERE id=?", UUID.class, binh));
        assertNull(jdbc.queryForObject("SELECT notes FROM consultation_followups WHERE consultation_id=?", String.class, binh));
        assertEquals(today.plusDays(2), jdbc.queryForObject("SELECT document_due_on FROM consultation_followups WHERE consultation_id=?",
                LocalDate.class, registration("cuong@gmail.com")));

        var appointments = body(mvc.perform(get(LIST).param("tab", "appointments").with(user(hr.email).roles("HR"))).andExpect(status().isOk()));
        assertEquals(3, appointments.path("total").asInt());
        assertTrue(appointments.path("canImportConsulted").asBoolean());
        for (var item : appointments.path("items")) assertTrue(item.path("canManageDocuments").asBoolean());
        var intake = body(mvc.perform(get(LIST).param("tab", "intake").with(user(hr.email).roles("HR"))).andExpect(status().isOk()));
        assertEquals(0, intake.path("total").asInt(), "Imported learners skip the consultation queue");
        assertFalse(intake.path("canImportConsulted").asBoolean());

        var detail = detail(an);
        assertTrue(detail.path("canSubmitProfile").asBoolean());
        assertFalse(detail.path("canConsult").asBoolean());
        mvc.perform(get("/api/workspace/screens/ListAdmissionApplicationDetail/" + an).with(user(actor("HR").email).roles("HR")))
                .andExpect(status().isNotFound());

        List<Map<String, Object>> documents = new ArrayList<>();
        for (String type : DOCUMENT_TYPES) {
            String file = body(mvc.perform(multipart("/api/workspace/files").file(new MockMultipartFile("file", type + ".pdf", "application/pdf", PDF))
                    .param("screen", "AdmissionConsultation").with(user(hr.email).roles("HR")).with(csrf())).andExpect(status().isOk())).path("id").asText();
            documents.add(Map.of("type", type, "files", List.of(file)));
        }
        mvc.perform(post("/api/workspace/screens/ListAdmissionApplicationDetail/" + an + "/actions/submit-profile")
                        .with(user(hr.email).roles("HR")).with(csrf()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("version", detail.path("record").path("version").asLong(), "documents", documents))))
                .andExpect(status().isOk());
        var complete = detail(an).path("record");
        assertEquals("DOCUMENTS_COMPLETE", complete.path("documentStatus").asText());
        mvc.perform(get("/api/workspace/student-accounts/admissions").param("q", "an.nguyen@gmail.com").with(user(hr.email).roles("HR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(an.toString()));
        mvc.perform(post("/api/workspace/student-accounts/admissions/" + an).with(user(hr.email).roles("HR")).with(csrf())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("expectedEmail", "an.nguyen@gmail.com", "version", complete.path("version").asLong()))))
                .andExpect(status().isOk());
        assertEquals("PROFILE_CREATED", jdbc.queryForObject("SELECT status FROM consultation_followups WHERE consultation_id=?", String.class, an));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM m_user WHERE email='an.nguyen@gmail.com'", Integer.class));
    }

    @Test
    void everyInvalidCellIsReportedAtOnceAndNothingIsSaved() throws Exception {
        int before = registrations();
        try (var workbook = workbook()) {
            Sheet sheet = workbook.getSheetAt(0);
            put(sheet, 1, "Thiếu Email", "0912345678", "", LAPTOP, "", "", "");
            put(sheet, 2, "Khóa Lạ", "0912345679", "khoala@gmail.com", "Điện công nghiệp", "", "", "");
            put(sheet, 3, "Hẹn Quá Khứ", "0912345680", "quakhu@gmail.com", LAPTOP, "", "01/01/2020", "");
            put(sheet, 4, "Ngày Sai", "0912345681", "ngaysai@gmail.com", LAPTOP, "", "31/02/2027", "");
            put(sheet, 5, "Ghi Chú Dài", "0912345682", "ghichu@gmail.com", LAPTOP, "", "", "x".repeat(1001));
            put(sheet, 6, "Số Điện Thoại", "", "sodt@gmail.com", LAPTOP, "", "", "");
            sheet.getRow(6).getCell(1).setCellValue(912345683);
            put(sheet, 7, "Không Gmail", "0912345684", "a@yahoo.com", LAPTOP, "", "", "");
            upload(workbook).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("EXCEL_VALIDATION"))
                    .andExpect(jsonPath("$.fields['row.2.email']", containsString("Dòng 2 · Email")))
                    .andExpect(jsonPath("$.fields['row.3.enrollmentCourse']", containsString("4 khóa học")))
                    .andExpect(jsonPath("$.fields['row.4.documentDueOn']", containsString("trước hôm nay")))
                    .andExpect(jsonPath("$.fields['row.5.documentDueOn']", containsString("dd/mm/yyyy")))
                    .andExpect(jsonPath("$.fields['row.6.notes']", containsString("1000")))
                    .andExpect(jsonPath("$.fields['row.7.phone']", containsString("Text")))
                    .andExpect(jsonPath("$.fields['row.8.email']", containsString("@gmail.com")));
        }
        assertEquals(before, registrations());
    }

    @Test
    void duplicatesAndClassesThatCannotTakeTheLearnerAreRejected() throws Exception {
        String laptopClass = openClass(0), pcClass = openClass(1);
        actorWithEmail("taken@gmail.com");
        jdbc.update("INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,contact_time,created_date) VALUES (?,?,?,?,?,'any',CURRENT_TIMESTAMP)",
                UUID.randomUUID(), "Hồ Sơ Mới", "0900000001", "pending@gmail.com", "Khóa cũ");
        jdbc.update("INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,enrollment_course,contact_time,created_date) VALUES (?,?,?,?,?,?,'any',CURRENT_TIMESTAMP)",
                UUID.randomUUID(), "Phạm Đức Duy", "+84933333333", "duy.cu@gmail.com", "Tư vấn chung", LAPTOP);
        UUID cancelled = UUID.randomUUID();
        jdbc.update("INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,contact_time,created_date) VALUES (?,?,?,?,?,'any',CURRENT_TIMESTAMP)",
                cancelled, "Quay Lại", "0944444444", "quaylai@gmail.com", LAPTOP);
        jdbc.update("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,discontinuation_reason) VALUES (?,?,?,'NOT_PROCEEDING','Chưa sắp xếp được')",
                UUID.randomUUID(), cancelled, hr.id);
        int before = registrations();
        try (var workbook = workbook()) {
            Sheet sheet = workbook.getSheetAt(0);
            put(sheet, 1, "Đã Có Tài Khoản", "0911111111", "TAKEN@gmail.com", LAPTOP, "", "", "");
            put(sheet, 2, "Đang Có Hồ Sơ", "0911111112", "pending@gmail.com", LAPTOP, "", "", "");
            put(sheet, 3, "Trùng Email Một", "0911111113", "same@gmail.com", LAPTOP, "", "", "");
            put(sheet, 4, "Trùng Email Hai", "0911111114", "same@gmail.com", LAPTOP, "", "", "");
            put(sheet, 5, "Lớp Không Có", "0911111115", "nolop@gmail.com", LAPTOP, "KHONG-CO-LOP", "", "");
            put(sheet, 6, "Sai Lớp", "0911111116", "sailop@gmail.com", LAPTOP, pcClass, "", "");
            put(sheet, 7, "phạm đức duy", "0933333333", "duy.moi@gmail.com", LAPTOP, "", "", "");
            put(sheet, 8, "Trùng Dòng", "0922222222", "dong1@gmail.com", LAPTOP, laptopClass, "", "");
            put(sheet, 9, "Trùng Dòng", "+84922222222", "dong2@gmail.com", LAPTOP, "", "", "");
            put(sheet, 10, "Quay Lại", "0944444444", "quaylai@gmail.com", LAPTOP, "", "", "");
            var errors = body(upload(workbook).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("EXCEL_VALIDATION"))
                    .andExpect(jsonPath("$.fields['row.2.email']", containsString("tài khoản")))
                    .andExpect(jsonPath("$.fields['row.3.email']", containsString("hồ sơ tuyển sinh")))
                    .andExpect(jsonPath("$.fields['row.5.email']", containsString("dòng 4")))
                    .andExpect(jsonPath("$.fields['row.6.preferredClass']", containsString("KHONG-CO-LOP")))
                    .andExpect(jsonPath("$.fields['row.7.preferredClass']", containsString("không phải khóa học đăng ký")))
                    .andExpect(jsonPath("$.fields['row.8.phone']", containsString("đã có hồ sơ")))
                    .andExpect(jsonPath("$.fields['row.10.phone']", containsString("dòng 9"))));
            // Row 4 keeps its email, row 9 its valid class and row 11 re-registers after a cancelled dossier.
            var keys = new java.util.TreeSet<String>();
            errors.path("fields").fieldNames().forEachRemaining(keys::add);
            assertEquals(new java.util.TreeSet<>(List.of("row.2.email", "row.3.email", "row.5.email", "row.6.preferredClass",
                    "row.7.preferredClass", "row.8.phone", "row.10.phone")), keys);
        }
        assertEquals(before, registrations());
    }

    @Test
    void theNewEnquiryTemplateIsNotMistakenForThisOne() throws Exception {
        try (var workbook = new XSSFWorkbook()) {
            put(workbook.createSheet("Hoc sinh"), 0, "Họ và tên (*)", "Số điện thoại (*)", "Email (*)", "Khóa quan tâm (*)", "Thời gian liên hệ", "Nội dung tư vấn");
            upload(workbook).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.file", containsString("Hoc vien")));
        }
        try (var workbook = workbook()) {
            workbook.getSheetAt(0).getRow(0).getCell(4).setCellValue("Lớp");
            upload(workbook).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.file", containsString("Mã lớp dự kiến")));
        }
        try (var workbook = workbook()) {
            put(workbook.getSheetAt(0), 1, "Nguyễn Văn An", "0912345678", "an@gmail.com", LAPTOP, "", "", "", "Cột thừa");
            upload(workbook).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields['row.2.file']").isString());
        }
        upload("students.xlsx", new byte[0], hr).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.file").isString());
        upload("students.xls", new byte[]{1, 2, 3}, hr).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.file").isString());
    }

    @Test
    void onlyAdmissionStaffAllowedToRecordConsultationsMayUseIt() throws Exception {
        byte[] content;
        try (var workbook = workbook()) {
            put(workbook.getSheetAt(0), 1, "Nguyễn Văn An", "0912345678", "an@gmail.com", LAPTOP, "", "", "");
            content = bytes(workbook);
        }
        int before = registrations();
        mvc.perform(get(TEMPLATE)).andExpect(status().isUnauthorized());
        mvc.perform(multipart(IMPORT).file(file("students.xlsx", content)).with(csrf())).andExpect(status().isUnauthorized());
        for (String role : List.of("ADMIN", "MANAGER", "STUDENT", "LECTURER", "ACCOUNTANT", "IT_SUPPORT")) {
            User other = actor(role);
            mvc.perform(get(TEMPLATE).with(user(other.email).roles(role))).andExpect(status().isForbidden());
            upload("students.xlsx", content, other).andExpect(status().isForbidden());
        }
        mvc.perform(multipart(IMPORT).file(file("students.xlsx", content)).with(user(hr.email).roles("HR")))
                .andExpect(status().isForbidden());
        jdbc.update("DELETE FROM role_function WHERE role_id=7 AND function_code='AdmissionConsultation'");
        mvc.perform(get(TEMPLATE).with(user(hr.email).roles("HR"))).andExpect(status().isForbidden());
        upload("students.xlsx", content, hr).andExpect(status().isForbidden());
        assertFalse(body(mvc.perform(get(LIST).param("tab", "appointments").with(user(hr.email).roles("HR"))).andExpect(status().isOk()))
                .path("canImportConsulted").asBoolean());
        assertEquals(before, registrations());
    }

    private String openClass(int course) {
        long manager = actor("MANAGER").id;
        String id = ClassPlanTestFixtures.withClass(jdbc, manager, Map.of("courseId", FixedCourseCatalog.IDS.get(course),
                "consultationId", UUID.randomUUID())).get("classId").toString();
        return jdbc.queryForObject("SELECT code FROM training_classes WHERE id=?", String.class, UUID.fromString(id));
    }

    private UUID registration(String email) {
        return jdbc.queryForObject("SELECT id FROM consultation_registrations WHERE email=?", UUID.class, email);
    }

    private int registrations() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM consultation_registrations", Integer.class);
    }

    private JsonNode detail(UUID admission) throws Exception {
        return body(mvc.perform(get("/api/workspace/screens/ListAdmissionApplicationDetail/" + admission).with(user(hr.email).roles("HR")))
                .andExpect(status().isOk()));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private User actor(String role) {
        return actorWithEmail(UUID.randomUUID() + "@consulted.test", role);
    }

    private User actorWithEmail(String email) {
        return actorWithEmail(email, "STUDENT");
    }

    private User actorWithEmail(String email, String role) {
        var actor = new User();
        actor.email = email;
        actor.fullName = "Kiểm thử " + role;
        actor.passwordHash = "not-a-login-fixture";
        actor.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(actor);
    }

    private XSSFWorkbook workbook() {
        var workbook = new XSSFWorkbook();
        put(workbook.createSheet("Hoc vien"), 0, HEADERS);
        return workbook;
    }

    private void put(Sheet sheet, int index, String... values) {
        Row row = sheet.getRow(index) == null ? sheet.createRow(index) : sheet.getRow(index);
        for (int column = 0; column < values.length; column++) {
            var cell = row.getCell(column) == null ? row.createCell(column) : row.getCell(column);
            if (values[column].isEmpty()) cell.setBlank();
            else cell.setCellValue(values[column]);
        }
    }

    private byte[] bytes(XSSFWorkbook workbook) throws Exception {
        var output = new ByteArrayOutputStream();
        workbook.write(output);
        return output.toByteArray();
    }

    private MockMultipartFile file(String name, byte[] content) {
        return new MockMultipartFile("file", name, MIME, content);
    }

    private ResultActions upload(XSSFWorkbook workbook) throws Exception {
        return upload("learners.xlsx", bytes(workbook), hr);
    }

    private ResultActions upload(String name, byte[] content, User actor) throws Exception {
        return mvc.perform(multipart(IMPORT).file(file(name, content))
                .with(user(actor.email).roles(actor.getRoleCode())).with(csrf()));
    }
}
