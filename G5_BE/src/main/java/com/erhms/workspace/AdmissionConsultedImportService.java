package com.erhms.workspace;

import static com.erhms.workspace.AdmissionExcelService.checkArchive;
import static com.erhms.workspace.AdmissionExcelService.hasValue;
import static com.erhms.workspace.AdmissionExcelService.invalidFile;
import static com.erhms.workspace.AdmissionExcelService.normalizePhone;

import com.erhms.admin.service.ScreenPermissionsService;
import com.erhms.consultation.dto.ConsultationDtos.Input;
import com.erhms.user.entity.User;
import com.erhms.user.service.CurrentUser;
import jakarta.validation.Validator;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbookType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * HR import of learners whose consultation is finished and whose course is chosen. Each row becomes a dossier in
 * "Hẹn nộp hồ sơ" assigned to the importer, as if the consultation outcome had been recorded, so only the document
 * upload and the account creation remain. It does not create login accounts or enrollments.
 */
@Service
public class AdmissionConsultedImportService {
    static final String SHEET = "Hoc vien";
    static final String CLASS_SHEET = "Lop hoc";
    static final String[] HEADERS = {
            "Họ và tên (*)", "Số điện thoại (*)", "Email (*)", "Khóa học đăng ký (*)",
            "Mã lớp dự kiến", "Ngày hẹn nộp hồ sơ", "Ghi chú tư vấn"
    };
    private static final String[] FIELDS = {"fullName", "phone", "email", "enrollmentCourse", "preferredClass", "documentDueOn", "notes"};
    private static final String[] CLASS_HEADERS = {"Mã lớp", "Tên lớp", "Khóa học", "Khai giảng", "Kết thúc", "Lịch học", "Phòng học", "Còn trống"};
    private static final int COURSE = 3, CLASS = 4, DUE = 5, NOTES = 6;
    private static final int MAX_ROWS = 500;
    private static final int MAX_NOTES = 1000;
    private static final long MAX_BYTES = 2L * 1024 * 1024;
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final DateTimeFormatter TYPED_DAY = DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter ISO_DAY = DateTimeFormatter.ofPattern("uuuu-M-d").withResolverStyle(ResolverStyle.STRICT);
    /** Course, contact time and notes are checked by this importer; the registration input checks the identity. */
    private static final Set<String> INPUT_FIELDS = Set.of("fullName", "phone", "email");
    private final CurrentUser current;
    private final ScreenCatalog catalog;
    private final ScreenPermissionsService permissions;
    private final AdmissionProfiles profiles;
    private final WorkflowData data;
    private final Validator validator;

    public AdmissionConsultedImportService(CurrentUser current, ScreenCatalog catalog, ScreenPermissionsService permissions,
                                           AdmissionProfiles profiles, WorkflowData data, Validator validator) {
        this.current = current;
        this.catalog = catalog;
        this.permissions = permissions;
        this.profiles = profiles;
        this.data = data;
        this.validator = validator;
    }

    private User requireAccess() {
        User user = current.get();
        var screen = catalog.get("ListAdmissionApplication");
        catalog.requireRole(screen, user.getRoleCode());
        permissions.require(screen.functionCode());
        WorkflowData.role(user, "HR");
        // Every row records the outcome "Hẹn nộp hồ sơ", so it needs the grant for recording a consultation.
        permissions.require("AdmissionConsultation");
        return user;
    }

    public byte[] template() {
        requireAccess();
        var classes = profiles.appointmentClasses();
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));
            text.setVerticalAlignment(VerticalAlignment.TOP);
            text.setWrapText(true);
            CellStyle header = workbook.createCellStyle();
            header.cloneStyleFrom(text);
            header.setFillForegroundColor(IndexedColors.DARK_GREEN.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            var font = workbook.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            header.setFont(font);

            Sheet sheet = workbook.createSheet(SHEET);
            headerRow(sheet, HEADERS, new int[]{28, 22, 32, 40, 26, 22, 60}, header, text);
            // Styled blank cells keep the leading zero of phones and typed dates as text, even when data is pasted.
            for (int number = 1; number <= MAX_ROWS; number++) {
                Row row = sheet.createRow(number);
                for (int column = 0; column < HEADERS.length; column++) row.createCell(column, CellType.BLANK).setCellStyle(text);
            }
            sheet.createFreezePane(0, 1);
            sheet.setAutoFilter(new CellRangeAddress(0, MAX_ROWS, 0, HEADERS.length - 1));
            var helper = sheet.getDataValidationHelper();
            var courses = helper.createValidation(helper.createExplicitListConstraint(EnrollmentCourses.NAMES.toArray(String[]::new)),
                    new CellRangeAddressList(1, MAX_ROWS, COURSE, COURSE));
            courses.setEmptyCellAllowed(true);
            courses.setShowErrorBox(true);
            courses.createErrorBox("Khóa học đăng ký", "Chọn một trong 4 khóa học trong danh sách.");
            sheet.addValidationData(courses);
            if (!classes.isEmpty()) {
                // A warning, not a stop: the server checks the class again when the file is imported.
                var codes = helper.createValidation(helper.createFormulaListConstraint("'" + CLASS_SHEET + "'!$A$2:$A$" + (classes.size() + 1)),
                        new CellRangeAddressList(1, MAX_ROWS, CLASS, CLASS));
                codes.setEmptyCellAllowed(true);
                codes.setShowErrorBox(true);
                codes.setErrorStyle(DataValidation.ErrorStyle.WARNING);
                codes.createErrorBox("Mã lớp dự kiến", "Mã lớp không có trong sheet Lop hoc. Hệ thống sẽ kiểm tra lại khi nhập.");
                sheet.addValidationData(codes);
            }

            Sheet list = workbook.createSheet(CLASS_SHEET);
            headerRow(list, CLASS_HEADERS, new int[]{26, 36, 40, 14, 14, 26, 24, 12}, header, text);
            for (int index = 0; index < classes.size(); index++) {
                var option = classes.get(index);
                Row row = list.createRow(index + 1);
                String[] values = {
                        Objects.toString(option.get("code"), ""), Objects.toString(option.get("name"), ""),
                        Objects.toString(option.get("courseName"), ""), day(option.get("startsOn")), day(option.get("endsOn")),
                        schedule(option), Objects.toString(option.get("classroomName"), "")
                };
                for (int column = 0; column < values.length; column++) {
                    Cell cell = row.createCell(column, CellType.STRING);
                    cell.setCellValue(values[column]);
                    cell.setCellStyle(text);
                }
                if (option.get("openSeats") instanceof Number seats) row.createCell(values.length, CellType.NUMERIC).setCellValue(seats.doubleValue());
            }
            if (classes.isEmpty()) {
                Cell cell = list.createRow(1).createCell(0);
                cell.setCellValue("Hiện chưa có lớp đã chốt kế hoạch còn nhận học viên. Để trống cột Mã lớp dự kiến.");
                list.addMergedRegion(new CellRangeAddress(1, 1, 0, CLASS_HEADERS.length - 1));
            } else {
                list.createFreezePane(0, 1);
                list.setAutoFilter(new CellRangeAddress(0, classes.size(), 0, CLASS_HEADERS.length - 1));
            }

            Sheet guide = workbook.createSheet("Huong dan");
            guide.setColumnWidth(0, 120 * 256);
            LocalDate example = LocalDate.now(ZONE).plusDays(3);
            String[] instructions = {
                    "HƯỚNG DẪN NHẬP HỌC VIÊN ĐÃ CHỐT KHÓA HỌC",
                    "Dùng cho học viên đã được tư vấn xong và đã chọn khóa học. Mỗi dòng tạo một hồ sơ ở mục Hẹn nộp hồ sơ, coi như đã ghi nhận kết quả tư vấn “Hẹn nộp hồ sơ”.",
                    "Điền dữ liệu ở sheet Hoc vien, bắt đầu từ dòng 2. Giữ nguyên tên sheet, hàng tiêu đề và thứ tự 7 cột từ A đến G.",
                    "Các cột có (*) bắt buộc: Họ và tên, Số điện thoại, Email, Khóa học đăng ký. Chỉ nhận file .xlsx, tối đa 2 MB và 500 học viên mỗi lần; bỏ qua dòng hoàn toàn trống.",
                    "Số điện thoại: giữ kiểu Text để không mất số 0 đầu; chấp nhận 0xxxxxxxxx, 84xxxxxxxxx hoặc +84xxxxxxxxx.",
                    "Họ và tên: 2–120 ký tự. Email: bắt buộc, có đuôi @gmail.com, mỗi học viên một email riêng; thông tin đăng nhập được gửi tới email này khi tạo tài khoản.",
                    "Khóa học đăng ký: chọn trong danh sách 4 khóa: " + String.join("; ", EnrollmentCourses.NAMES) + ".",
                    "Mã lớp dự kiến: không bắt buộc. Chọn mã ở sheet Lop hoc (lớp đã chốt kế hoạch, còn chỗ, đúng khóa học đăng ký). Danh sách lớp lấy lúc tải mẫu; hệ thống kiểm tra lại khi nhập.",
                    "Ngày hẹn nộp hồ sơ: dạng dd/mm/yyyy, không được trước ngày nhập; để trống là hôm nay.",
                    "Ghi chú tư vấn: không bắt buộc, tối đa 1000 ký tự, được lưu vào lịch sử tư vấn của hồ sơ. Chỉ nhập văn bản, không dùng công thức.",
                    "Email trùng trong file, trùng tài khoản hoặc trùng hồ sơ tuyển sinh đang xử lý sẽ bị từ chối; không phân biệt hoa/thường. Học viên đã có hồ sơ trên hệ thống: mở hồ sơ đó để ghi nhận tư vấn, không nhập lại.",
                    "Dòng trùng họ tên, số điện thoại và khóa học với dòng khác hoặc với hồ sơ đang xử lý cũng bị từ chối. Hồ sơ Không tiếp tục đăng ký không tính là trùng.",
                    "Nếu có lỗi, toàn bộ file chưa được lưu. Sửa các dòng được thông báo rồi nhập lại.",
                    "Sau khi nhập: ở Hẹn nộp hồ sơ, chọn Giấy tờ hồ sơ để tải đủ 6 loại giấy tờ (PDF); sau đó vào Tạo tài khoản học viên để cấp tài khoản.",
                    "Ví dụ dưới đây chỉ để tham khảo, không được nhập tự động:"
            };
            for (int index = 0; index < instructions.length; index++) {
                Row row = guide.createRow(index);
                row.setHeightInPoints(index == 0 ? 30 : 38);
                Cell cell = row.createCell(0);
                cell.setCellValue(instructions[index]);
                cell.setCellStyle(index == 0 ? header : text);
            }
            String[] examples = {
                    "Họ và tên (*): Nguyễn Văn An", "Số điện thoại (*): 0901234567", "Email (*): an.nguyen@gmail.com",
                    "Khóa học đăng ký (*): " + EnrollmentCourses.NAMES.get(0),
                    "Mã lớp dự kiến: để trống hoặc chọn một mã ở sheet Lop hoc",
                    "Ngày hẹn nộp hồ sơ: " + example.format(DAY),
                    "Ghi chú tư vấn: Đã tư vấn trực tiếp, học viên muốn học buổi tối."
            };
            for (int index = 0; index < examples.length; index++) {
                Cell cell = guide.createRow(instructions.length + index).createCell(0);
                cell.setCellValue(examples[index]);
                cell.setCellStyle(text);
            }
            workbook.setActiveSheet(0);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Không tạo được file Excel mẫu", exception);
        }
    }

    @Transactional
    public int importFile(MultipartFile file) {
        User actor = requireAccess();
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) throw invalidFile("Chọn file Excel có dữ liệu, dung lượng không quá 2 MB.");
        String filename = file.getOriginalFilename();
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw invalidFile("Chỉ hỗ trợ file Excel .xlsx. Hãy tải và điền file mẫu.");
        }
        List<ImportRow> rows;
        try {
            byte[] bytes = file.getBytes();
            checkArchive(bytes);
            try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                if (workbook.getWorkbookType() != XSSFWorkbookType.XLSX) throw invalidFile("Chỉ nhận file .xlsx không có macro.");
                rows = readRows(workbook);
            }
        } catch (WorkflowException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw invalidFile("Không đọc được file Excel. File có thể bị hỏng, được đặt mật khẩu hoặc sai định dạng. Hãy dùng file mẫu .xlsx.");
        }

        // The same lock order as account creation and the other admission import: account lock, then HR import lock.
        data.one("SELECT role_id FROM m_role WHERE role_id=1 FOR UPDATE");
        data.one("SELECT role_id FROM m_role WHERE role_id=7 FOR UPDATE");
        Map<String, Map<String, Object>> classes = new HashMap<>();
        for (var option : profiles.appointmentClasses()) classes.put(classKey(option.get("code")), option);
        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, Integer> emails = new HashMap<>();
        Map<DuplicateKey, Integer> seen = new HashMap<>();
        for (ImportRow row : rows) {
            Input input = row.input();
            Integer previousEmail = emails.putIfAbsent(input.email(), row.number());
            if (previousEmail != null) {
                addError(errors, row.number(), "email", "Email trùng với dòng " + previousEmail + ". Mỗi học viên cần một email riêng.");
            } else if (data.count("SELECT COUNT(*) FROM m_user WHERE LOWER(TRIM(email))=?", input.email()) > 0) {
                addError(errors, row.number(), "email", "Email đã thuộc một tài khoản trong hệ thống.");
            } else if (data.count("SELECT COUNT(*) FROM consultation_registrations r LEFT JOIN consultation_followups f ON f.consultation_id=r.id WHERE LOWER(TRIM(r.email))=? AND COALESCE(f.status,'NEW')<>'NOT_PROCEEDING'", input.email()) > 0) {
                addError(errors, row.number(), "email", "Email đã có trong một hồ sơ tuyển sinh đang xử lý. Mở hồ sơ đó để ghi nhận tư vấn thay vì nhập mới.");
            }
            DuplicateKey key = new DuplicateKey(EnrollmentCourses.normalized(input.fullName()), normalizePhone(input.phone()), row.course());
            Integer previous = seen.putIfAbsent(key, row.number());
            if (previous != null) {
                addError(errors, row.number(), "phone", "Trùng họ tên, số điện thoại và khóa học với dòng " + previous + ".");
            } else if (registered(key)) {
                addError(errors, row.number(), "phone", "Học viên cùng họ tên, số điện thoại và khóa học đã có hồ sơ đang xử lý trong hệ thống.");
            }
            if (!row.classCode().isEmpty()) {
                var option = classes.get(classKey(row.classCode()));
                if (option == null) {
                    addError(errors, row.number(), "preferredClass", "Không có lớp “" + row.classCode() + "” đang nhận học viên (lớp đã chốt kế hoạch, còn chỗ). Xem sheet Lop hoc trong file mẫu mới nhất.");
                } else if (!row.course().equals(option.get("courseName"))) {
                    addError(errors, row.number(), "preferredClass", "Lớp " + option.get("code") + " thuộc khóa “" + option.get("courseName") + "”, không phải khóa học đăng ký “" + row.course() + "”.");
                }
            }
        }
        rejectErrors(errors);

        OffsetDateTime now = OffsetDateTime.now(ZONE);
        List<Object[]> registrations = new ArrayList<>(), followups = new ArrayList<>(), outcomes = new ArrayList<>();
        for (int index = 0; index < rows.size(); index++) {
            ImportRow row = rows.get(index);
            Input input = row.input();
            UUID admission = UUID.randomUUID();
            var option = row.classCode().isEmpty() ? null : classes.get(classKey(row.classCode()));
            UUID classId = option == null ? null : UUID.fromString(option.get("id").toString());
            // Microsecond steps keep the file order in lists that show the newest dossier first.
            OffsetDateTime created = now.minusNanos(index * 1000L);
            registrations.add(new Object[]{admission, input.fullName(), input.phone(), input.email(), row.course(), created, actor.id, row.course(), classId});
            followups.add(new Object[]{UUID.randomUUID(), admission, actor.id, row.notes().isEmpty() ? null : row.notes(), row.due(), created});
            outcomes.add(new Object[]{UUID.randomUUID(), admission, actor.id, history(row, option), row.due(), created});
        }
        data.jdbc.batchUpdate("INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,contact_time,created_date,intake_source,imported_by,enrollment_course,preferred_class_id) VALUES (?,?,?,?,?,'any',?,'ADMISSION',?,?,?)", registrations);
        data.jdbc.batchUpdate("INSERT INTO consultation_followups(id,consultation_id,assigned_to,status,channel,notes,document_due_on,updated_at) VALUES (?,?,?,'DOCUMENT_APPOINTMENT','IN_PERSON',?,?,?)", followups);
        data.jdbc.batchUpdate("INSERT INTO consultation_notes(id,consultation_id,actor_id,channel,outcome,content,document_due_on,created_at) VALUES (?,?,?,'IN_PERSON','DOCUMENT_APPOINTMENT',?,?,?)", outcomes);
        return rows.size();
    }

    private List<ImportRow> readRows(XSSFWorkbook workbook) {
        Sheet sheet = workbook.getSheet(SHEET);
        if (sheet == null) throw invalidFile("Thiếu sheet Hoc vien. Hãy dùng file mẫu nhập học viên đã chốt khóa học và giữ nguyên tên sheet.");
        if (sheet.getLastRowNum() > 5000) throw invalidFile("Sheet có quá nhiều dòng. Hãy chuyển tối đa 500 học viên sang file mẫu mới.");
        Row header = sheet.getRow(0);
        for (int column = 0; column < HEADERS.length; column++) {
            Cell cell = header == null ? null : header.getCell(column);
            if (cell == null || cell.getCellType() != CellType.STRING || !HEADERS[column].equals(cell.getStringCellValue().strip())) {
                throw invalidFile("Tiêu đề cột " + (char) ('A' + column) + " phải là “" + HEADERS[column] + "”. Hãy dùng file mẫu và giữ nguyên thứ tự cột.");
            }
        }
        if (hasExtraValues(header)) throw invalidFile("File mẫu chỉ có 7 cột từ A đến G. Hãy bỏ các cột bổ sung có dữ liệu.");
        LocalDate today = LocalDate.now(ZONE);
        List<ImportRow> rows = new ArrayList<>();
        Map<String, String> errors = new LinkedHashMap<>();
        int count = 0;
        for (Row row : sheet) {
            if (row.getRowNum() == 0 || empty(row)) continue;
            int number = row.getRowNum() + 1;
            if (++count > MAX_ROWS) throw invalidFile("Mỗi file chỉ được nhập tối đa 500 học viên. Hãy chia thành nhiều file.");
            if (hasExtraValues(row)) addError(errors, number, "file", "Có dữ liệu ngoài 7 cột của file mẫu (A–G).");
            String[] values = new String[HEADERS.length];
            LocalDate due = null;
            for (int column = 0; column < values.length; column++) {
                Cell cell = row.getCell(column);
                values[column] = "";
                if (cell == null || cell.getCellType() == CellType.BLANK) continue;
                if (cell.getCellType() == CellType.STRING) values[column] = cell.getStringCellValue();
                else if (column == DUE && cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                    due = cell.getLocalDateTimeCellValue().toLocalDate();
                } else {
                    addError(errors, number, FIELDS[column], cell.getCellType() == CellType.FORMULA
                            ? "Không dùng công thức. Hãy dán giá trị dạng văn bản."
                            : column == 1 ? "Số điện thoại phải có kiểu Text để giữ số 0 đầu. Hãy định dạng Text rồi nhập lại số đầy đủ."
                            : column == DUE ? "Nhập ngày dạng dd/mm/yyyy, ví dụ " + today.plusDays(3).format(DAY) + "."
                            : "Ô dữ liệu phải là văn bản (Text).");
                }
            }
            Input input = new Input(values[0], values[1], values[2].strip().toLowerCase(Locale.ROOT), "any", null, values[COURSE]);
            if (input.email() == null) addError(errors, number, "email", "Nhập email Gmail riêng của học viên; thông tin tài khoản sẽ được gửi tới email này.");
            else if (input.email().chars().anyMatch(Character::isWhitespace)) addError(errors, number, "email", "Email không được chứa khoảng trắng.");
            validator.validate(input).stream()
                    .filter(violation -> INPUT_FIELDS.contains(violation.getPropertyPath().toString()))
                    .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString() + violation.getMessage()))
                    .forEach(violation -> addError(errors, number, violation.getPropertyPath().toString(), violation.getMessage()));
            var course = EnrollmentCourses.find(values[COURSE]);
            if (values[COURSE].isBlank()) addError(errors, number, "enrollmentCourse", "Chọn khóa học mà học viên đã đăng ký.");
            else if (course == null) addError(errors, number, "enrollmentCourse", "Chọn một trong 4 khóa học: " + String.join("; ", EnrollmentCourses.NAMES) + ".");
            String classCode = values[CLASS].strip();
            if (classCode.length() > 40) addError(errors, number, "preferredClass", "Mã lớp tối đa 40 ký tự.");
            if (!values[DUE].isBlank()) {
                due = typedDay(values[DUE]);
                if (due == null) addError(errors, number, "documentDueOn", "Nhập ngày dạng dd/mm/yyyy, ví dụ " + today.plusDays(3).format(DAY) + ".");
            }
            if (due != null && due.isBefore(today)) addError(errors, number, "documentDueOn", "Ngày hẹn không được trước hôm nay (" + today.format(DAY) + ").");
            String notes = values[NOTES].strip();
            if (notes.length() > MAX_NOTES) addError(errors, number, "notes", "Ghi chú tư vấn tối đa " + MAX_NOTES + " ký tự.");
            rows.add(new ImportRow(number, input, course == null ? "" : course.name(), classCode, due == null ? today : due, notes));
        }
        if (count == 0) throw invalidFile("File chưa có dữ liệu. Điền học viên vào sheet Hoc vien từ dòng 2 rồi nhập lại.");
        rejectErrors(errors);
        return rows;
    }

    /** Compares in Java, so Vietnamese letters and +84 phones match regardless of the database collation. */
    private boolean registered(DuplicateKey key) {
        var matches = data.rows("SELECT r.full_name,r.phone,r.program_name,r.enrollment_course FROM consultation_registrations r LEFT JOIN consultation_followups f ON f.consultation_id=r.id WHERE r.phone LIKE ? AND COALESCE(f.status,'NEW')<>'NOT_PROCEEDING'",
                "%" + key.phone().substring(1));
        for (var existing : matches) {
            if (!key.phone().equals(normalizePhone(Objects.toString(existing.get("phone"), "")))) continue;
            if (!key.name().equals(EnrollmentCourses.normalized(Objects.toString(existing.get("fullName"), "")))) continue;
            for (Object course : new Object[]{existing.get("programName"), existing.get("enrollmentCourse")}) {
                var known = EnrollmentCourses.find(course);
                if (known != null && known.name().equals(key.course())) return true;
            }
        }
        return false;
    }

    private static String history(ImportRow row, Map<String, Object> option) {
        String text = "Nhập từ Excel: học viên đã được tư vấn và chốt khóa học “" + row.course() + "”. Hẹn nộp hồ sơ ngày " + row.due().format(DAY) + ".";
        if (option != null) text += " Lớp dự kiến " + option.get("code") + " · " + option.get("name") + ".";
        if (!row.notes().isEmpty()) text += " Ghi chú: " + row.notes();
        return text;
    }

    private static void headerRow(Sheet sheet, String[] titles, int[] widths, CellStyle header, CellStyle text) {
        Row row = sheet.createRow(0);
        row.setHeightInPoints(32);
        for (int column = 0; column < titles.length; column++) {
            sheet.setColumnWidth(column, widths[column] * 256);
            sheet.setDefaultColumnStyle(column, text);
            Cell cell = row.createCell(column, CellType.STRING);
            cell.setCellValue(titles[column]);
            cell.setCellStyle(header);
        }
    }

    private static String day(Object isoDate) {
        return isoDate == null ? "" : LocalDate.parse(isoDate.toString()).format(DAY);
    }

    /** Weekdays are stored as 1 (Monday) to 7 (Sunday); Vietnamese calls Monday "Thứ 2". */
    private static String schedule(Map<String, Object> option) {
        List<String> days = new ArrayList<>();
        if (option.get("weekdays") instanceof List<?> values) {
            for (Object value : values) if (value instanceof Number weekday) days.add(weekday.intValue() == 7 ? "CN" : "T" + (weekday.intValue() + 1));
        }
        String start = time(option.get("startTime")), end = time(option.get("endTime"));
        String hours = start.isEmpty() || end.isEmpty() ? "" : start + "–" + end;
        return String.join(" · ", List.of(String.join(", ", days), hours).stream().filter(part -> !part.isEmpty()).toList());
    }

    private static String time(Object value) {
        String text = Objects.toString(value, "");
        return text.length() >= 5 ? text.substring(0, 5) : text;
    }

    private static LocalDate typedDay(String value) {
        String text = value.strip();
        try {
            if (text.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) return LocalDate.parse(text, ISO_DAY);
            if (text.matches("\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{4}")) return LocalDate.parse(text.replaceAll("[.-]", "/"), TYPED_DAY);
        } catch (DateTimeException invalid) {
            return null;
        }
        return null;
    }

    private static String classKey(Object code) {
        return Objects.toString(code, "").strip().toUpperCase(Locale.ROOT);
    }

    private static boolean empty(Row row) {
        for (Cell cell : row) if (hasValue(cell)) return false;
        return true;
    }

    private static boolean hasExtraValues(Row row) {
        for (Cell cell : row) if (cell.getColumnIndex() >= HEADERS.length && hasValue(cell)) return true;
        return false;
    }

    private static void addError(Map<String, String> errors, int row, String field, String message) {
        String label = field.equals("file") ? "Dữ liệu" : field;
        for (int index = 0; index < FIELDS.length; index++) if (FIELDS[index].equals(field)) label = HEADERS[index].replace(" (*)", "");
        errors.putIfAbsent("row." + row + "." + field, "Dòng " + row + " · " + label + ": " + message);
    }

    private static void rejectErrors(Map<String, String> errors) {
        if (!errors.isEmpty()) throw new WorkflowException(HttpStatus.BAD_REQUEST, "EXCEL_VALIDATION",
                "Chưa nhập dữ liệu. Hãy sửa các lỗi trong file Excel rồi thử lại.", errors);
    }

    private record ImportRow(int number, Input input, String course, String classCode, LocalDate due, String notes) {}
    private record DuplicateKey(String name, String phone, String course) {}
}
