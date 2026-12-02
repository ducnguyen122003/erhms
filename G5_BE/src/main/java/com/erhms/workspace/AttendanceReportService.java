package com.erhms.workspace;

import com.erhms.user.StudentCode;
import com.erhms.user.entity.User;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.*;

/**
 * End-of-course attendance statistics. Attendance no longer decides course completion; learners whose absences reach
 * the first reminder level of {@link AttendanceReminders} are flagged and shown with the reminders sent to them.
 */
@Service
public class AttendanceReportService {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final int PAGE_SIZE = 25;
    private static final String ENROLLMENT_FILTER = "e.status IN ('ACTIVE','COMPLETED','WITHDRAWN')";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    public record Export(String filename, byte[] content) {}

    final WorkflowData d;
    final AttendanceReminders reminders;

    public AttendanceReportService(WorkflowData d, AttendanceReminders reminders) {
        this.d = d;
        this.reminders = reminders;
    }

    private static String like(String q) {
        return "%" + q.strip().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    @Transactional(readOnly = true)
    public Map<String, Object> classes(User u, String q, int page) {
        if (q.length() > 200 || page < 0 || page > 100_000) throw invalid("filter", "Bộ lọc không hợp lệ.");
        String from = " FROM training_classes cl LEFT JOIN training_courses co ON co.id=cl.course_id"
                + " LEFT JOIN m_user lect ON lect.user_id=cl.lecturer_id WHERE cl.status<>'CANCELLED' AND " + classScheduleScope(u, "cl")
                + (q.isBlank() ? "" : " AND LOWER(cl.code||' '||cl.name||' '||COALESCE(co.name,'')||' '||COALESCE(lect.full_name,'')) LIKE ? ESCAPE '!'");
        List<Object> filter = q.isBlank() ? List.of() : List.of(like(q));
        long total = d.count("SELECT COUNT(*)" + from, filter.toArray());
        List<Object> args = new ArrayList<>();
        args.add(OffsetDateTime.now(ZONE));
        args.addAll(filter);
        args.add(PAGE_SIZE);
        args.add(page * PAGE_SIZE);
        var items = d.rows("SELECT cl.id,cl.code,cl.name,cl.starts_on,cl.ends_on," + classStatusSql("cl", LocalDate.now(ZONE)) + " AS status,"
                + "co.name AS course_name,lect.full_name AS lecturer_name,"
                + "(SELECT COUNT(*) FROM training_sessions s WHERE s.class_id=cl.id) AS total_sessions,"
                + "(SELECT COUNT(*) FROM training_sessions s WHERE s.class_id=cl.id AND s.starts_at<=?) AS held_sessions,"
                + "(SELECT COUNT(*) FROM training_sessions s WHERE s.class_id=cl.id AND s.attendance_finalized=TRUE) AS finalized_sessions,"
                + "(SELECT COUNT(*) FROM training_enrollments e WHERE e.class_id=cl.id AND " + ENROLLMENT_FILTER + " AND "
                + learnerClassScope(u, "cl", "e.student_id", "e.contract_id") + ") AS student_count"
                + from + " ORDER BY cl.starts_on DESC NULLS LAST,cl.code,cl.id LIMIT ? OFFSET ?", args.toArray());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("total", total);
        result.put("page", page);
        result.put("size", PAGE_SIZE);
        result.put("totalPages", (total + PAGE_SIZE - 1) / PAGE_SIZE);
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> report(String classId, User u) {
        UUID key = uuid(classId);
        Instant now = Instant.now();
        var classroom = d.one("SELECT cl.id,cl.code,cl.name,cl.starts_on,cl.ends_on," + classStatusSql("cl", LocalDate.now(ZONE)) + " AS status,"
                + "co.name AS course_name,lect.full_name AS lecturer_name FROM training_classes cl"
                + " LEFT JOIN training_courses co ON co.id=cl.course_id LEFT JOIN m_user lect ON lect.user_id=cl.lecturer_id"
                + " WHERE cl.id=? AND cl.status<>'CANCELLED' AND " + classScheduleScope(u, "cl"), key);
        String learnerScope = learnerClassScope(u, "cl", "e.student_id", "e.contract_id");
        String learners = "SELECT e.student_id FROM training_enrollments e JOIN training_classes cl ON cl.id=e.class_id"
                + " WHERE e.class_id=? AND " + ENROLLMENT_FILTER + " AND " + learnerScope;
        var sessions = d.rows("SELECT s.id,s.title,s.starts_at,s.ends_at,s.attendance_finalized,COALESCE(room.name,s.room) AS room,"
                + "COUNT(CASE WHEN a.status='PRESENT' THEN 1 END) AS present,"
                + "COUNT(CASE WHEN a.status='LATE' THEN 1 END) AS late,"
                + "COUNT(CASE WHEN a.status='EXCUSED' THEN 1 END) AS excused,"
                + "COUNT(CASE WHEN a.status='ABSENT' THEN 1 END) AS absent,"
                + "COUNT(CASE WHEN a.check_in_method IN ('FACE','SELF') AND a.status IN ('PRESENT','LATE') THEN 1 END) AS face_check_ins"
                + " FROM training_sessions s LEFT JOIN m_classroom room ON room.id=s.classroom_id"
                + " LEFT JOIN training_attendance a ON a.session_id=s.id AND a.student_id IN (" + learners + ")"
                + " WHERE s.class_id=? GROUP BY s.id,s.title,s.starts_at,s.ends_at,s.attendance_finalized,room.name,s.room"
                + " ORDER BY s.starts_at,s.id", key, key);
        var students = d.rows("SELECT e.student_id," + StudentCode.sql("e.student_id") + " AS student_code,u.full_name AS student_name,"
                + "e.status AS enrollment_status,COALESCE(st.present,0) AS present,COALESCE(st.late,0) AS late,"
                + "COALESCE(st.excused,0) AS excused,COALESCE(st.absent,0) AS absent,COALESCE(st.face_check_ins,0) AS face_check_ins,"
                + FaceRecognitionService.sampleCount("e.student_id") + " AS face_samples,"
                + "(SELECT COUNT(*) FROM attendance_reminders r WHERE r.class_id=e.class_id AND r.student_id=e.student_id) AS reminders,"
                + "(SELECT COUNT(*) FROM attendance_reminders r WHERE r.class_id=e.class_id AND r.student_id=e.student_id AND r.email_status='SENT') AS reminders_sent"
                + " FROM training_enrollments e JOIN m_user u ON u.user_id=e.student_id JOIN training_classes cl ON cl.id=e.class_id"
                + " LEFT JOIN (SELECT a.student_id,COUNT(CASE WHEN a.status='PRESENT' THEN 1 END) AS present,"
                + "COUNT(CASE WHEN a.status='LATE' THEN 1 END) AS late,COUNT(CASE WHEN a.status='EXCUSED' THEN 1 END) AS excused,"
                + "COUNT(CASE WHEN a.status='ABSENT' THEN 1 END) AS absent,"
                + "COUNT(CASE WHEN a.check_in_method IN ('FACE','SELF') AND a.status IN ('PRESENT','LATE') THEN 1 END) AS face_check_ins"
                + " FROM training_attendance a JOIN training_sessions s ON s.id=a.session_id WHERE s.class_id=? GROUP BY a.student_id) st"
                + " ON st.student_id=e.student_id"
                + " WHERE e.class_id=? AND " + ENROLLMENT_FILTER + " AND " + learnerScope
                + " ORDER BY u.full_name,e.student_id", key, key);

        long totalSessions = sessions.size(), heldSessions = 0, finalizedSessions = 0;
        for (var session : sessions) {
            boolean held = !Instant.parse(session.get("startsAt").toString()).isAfter(now);
            session.put("held", held);
            if (held) heldSessions++;
            if (Boolean.TRUE.equals(session.get("attendanceFinalized"))) finalizedSessions++;
        }
        int firstLevel = reminders.firstLevel();
        long learnersInClass = 0, regular = 0, frequentAbsence = 0, remindersSent = 0, faceCheckIns = 0, attendedRecords = 0;
        BigDecimal rateSum = BigDecimal.ZERO;
        for (var student : students) {
            long present = number(student, "present"), late = number(student, "late");
            long excused = number(student, "excused"), absent = number(student, "absent");
            long attended = present + late, recorded = attended + excused + absent;
            String result = result(Objects.toString(student.get("enrollmentStatus"), ""), absent, totalSessions, firstLevel);
            BigDecimal rate = totalSessions == 0 ? null
                    : BigDecimal.valueOf(attended * 100).divide(BigDecimal.valueOf(totalSessions), 1, RoundingMode.HALF_UP);
            student.put("attended", attended);
            student.put("recorded", recorded);
            student.put("pending", Math.max(0, heldSessions - recorded));
            student.put("attendanceRate", rate);
            student.put("result", result);
            faceCheckIns += number(student, "faceCheckIns");
            remindersSent += number(student, "remindersSent");
            attendedRecords += attended;
            if (result.equals("WITHDRAWN")) continue;
            learnersInClass++;
            if (rate != null) rateSum = rateSum.add(rate);
            switch (result) {
                case "REGULAR" -> regular++;
                case "FREQUENT_ABSENCE" -> frequentAbsence++;
                default -> { }
            }
        }
        for (var session : sessions) {
            long recorded = number(session, "present") + number(session, "late") + number(session, "excused") + number(session, "absent");
            session.put("pending", Boolean.TRUE.equals(session.get("held")) ? Math.max(0, learnersInClass - recorded) : null);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("students", learnersInClass);
        summary.put("withdrawn", students.size() - learnersInClass);
        summary.put("regular", regular);
        summary.put("frequentAbsence", frequentAbsence);
        summary.put("remindersSent", remindersSent);
        summary.put("reminderLevel", firstLevel);
        summary.put("averageRate", learnersInClass == 0 || totalSessions == 0 ? null
                : rateSum.divide(BigDecimal.valueOf(learnersInClass), 1, RoundingMode.HALF_UP));
        summary.put("totalSessions", totalSessions);
        summary.put("heldSessions", heldSessions);
        summary.put("finalizedSessions", finalizedSessions);
        summary.put("faceCheckIns", faceCheckIns);
        summary.put("attendedRecords", attendedRecords);
        summary.put("complete", totalSessions > 0 && finalizedSessions == totalSessions);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("record", classroom);
        report.put("summary", summary);
        report.put("students", students);
        report.put("sessions", sessions);
        report.put("generatedAt", now.toString());
        report.put("rule", "Chuyên cần không còn là điều kiện hoàn thành khóa học. Học viên vắng từ " + firstLevel
                + " buổi trở lên được tự động gửi email nhắc đi học (mốc " + reminders.levelsText() + " buổi, mỗi mốc một lần).");
        return report;
    }

    /** FREQUENT_ABSENCE once absences reach the first reminder level; attendance never fails a learner any more. */
    static String result(String enrollmentStatus, long absent, long totalSessions, int reminderLevel) {
        if (enrollmentStatus.equals("WITHDRAWN")) return "WITHDRAWN";
        if (totalSessions == 0) return "NO_SESSIONS";
        return reminderLevel > 0 && absent >= reminderLevel ? "FREQUENT_ABSENCE" : "REGULAR";
    }

    private static long number(Map<String, Object> row, String key) {
        return row.get(key) instanceof Number value ? value.longValue() : 0;
    }

    // ----------------------------------------------------------------- Excel

    private static final Map<String, String> RESULTS = Map.of("REGULAR", "Đi học đều", "FREQUENT_ABSENCE", "Vắng nhiều",
            "WITHDRAWN", "Đã nghỉ học", "NO_SESSIONS", "Chưa có lịch học");

    @Transactional(readOnly = true)
    public Export export(String classId, User u) {
        var report = report(classId, u);
        @SuppressWarnings("unchecked") var record = (Map<String, Object>) report.get("record");
        @SuppressWarnings("unchecked") var summary = (Map<String, Object>) report.get("summary");
        @SuppressWarnings("unchecked") var students = (List<Map<String, Object>>) report.get("students");
        @SuppressWarnings("unchecked") var sessions = (List<Map<String, Object>>) report.get("sessions");
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var titleFont = workbook.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 14);
            CellStyle title = workbook.createCellStyle();
            title.setFont(titleFont);
            var headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerFont.setColor(IndexedColors.WHITE.getIndex());
            CellStyle header = workbook.createCellStyle();
            header.setFont(headerFont);
            header.setFillForegroundColor(IndexedColors.DARK_GREEN.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setVerticalAlignment(VerticalAlignment.CENTER);
            header.setWrapText(true);
            CellStyle body = workbook.createCellStyle();
            body.setBorderBottom(BorderStyle.HAIR);
            body.setVerticalAlignment(VerticalAlignment.TOP);
            CellStyle percent = workbook.createCellStyle();
            percent.cloneStyleFrom(body);
            percent.setDataFormat(workbook.createDataFormat().getFormat("0.0"));

            Sheet sheet = workbook.createSheet("Hoc vien");
            int rowIndex = 0;
            text(sheet.createRow(rowIndex++), 0, "THỐNG KÊ CHUYÊN CẦN CUỐI MÔN HỌC", title);
            for (String line : List.of(
                    "Lớp: " + record.get("code") + " – " + record.get("name"),
                    "Khóa học: " + Objects.toString(record.get("courseName"), "—"),
                    "Giảng viên: " + Objects.toString(record.get("lecturerName"), "—"),
                    "Thời gian: " + day(record.get("startsOn")) + " – " + day(record.get("endsOn")),
                    "Số buổi: " + summary.get("heldSessions") + " đã diễn ra / " + summary.get("totalSessions")
                            + " buổi; đã chốt điểm danh " + summary.get("finalizedSessions") + " buổi",
                    report.get("rule").toString(),
                    "Xuất lúc: " + OffsetDateTime.now(ZONE).format(DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy")))) {
                text(sheet.createRow(rowIndex++), 0, line, null);
            }
            rowIndex++;
            String[] headers = {"STT", "Mã học viên", "Họ và tên", "Có mặt", "Đi muộn", "Vắng có phép", "Vắng",
                    "Chưa ghi nhận", "Điểm danh khuôn mặt", "Tỷ lệ chuyên cần (%)", "Tình trạng", "Email nhắc đã gửi"};
            int headerRow = rowIndex;
            heading(sheet.createRow(rowIndex++), headers, header);
            int order = 1;
            for (var student : students) {
                Row row = sheet.createRow(rowIndex++);
                numeric(row, 0, order++, body);
                text(row, 1, Objects.toString(student.get("studentCode"), ""), body);
                text(row, 2, Objects.toString(student.get("studentName"), ""), body);
                int column = 3;
                for (String key : List.of("present", "late", "excused", "absent", "pending", "faceCheckIns")) {
                    numeric(row, column++, number(student, key), body);
                }
                if (student.get("attendanceRate") instanceof BigDecimal rate) {
                    Cell cell = row.createCell(column);
                    cell.setCellValue(rate.doubleValue());
                    cell.setCellStyle(percent);
                } else {
                    text(row, column, "—", body);
                }
                text(row, column + 1, RESULTS.getOrDefault(Objects.toString(student.get("result"), ""), ""), body);
                numeric(row, column + 2, number(student, "remindersSent"), body);
            }
            widths(sheet, 6, 14, 28, 9, 9, 12, 8, 13, 14, 16, 16, 14);
            sheet.createFreezePane(0, headerRow + 1);

            Sheet bySession = workbook.createSheet("Buoi hoc");
            text(bySession.createRow(0), 0, "ĐIỂM DANH THEO BUỔI – LỚP " + record.get("code"), title);
            String[] sessionHeaders = {"STT", "Nội dung buổi học", "Ngày", "Giờ", "Phòng", "Có mặt", "Đi muộn",
                    "Vắng có phép", "Vắng", "Chưa ghi nhận", "Điểm danh khuôn mặt", "Trạng thái"};
            heading(bySession.createRow(2), sessionHeaders, header);
            rowIndex = 3;
            order = 1;
            for (var session : sessions) {
                Row row = bySession.createRow(rowIndex++);
                var startsAt = Instant.parse(session.get("startsAt").toString()).atZone(ZONE);
                var endsAt = Instant.parse(session.get("endsAt").toString()).atZone(ZONE);
                numeric(row, 0, order++, body);
                text(row, 1, Objects.toString(session.get("title"), ""), body);
                text(row, 2, startsAt.format(DATE), body);
                text(row, 3, startsAt.format(TIME) + " – " + endsAt.format(TIME), body);
                text(row, 4, Objects.toString(session.get("room"), ""), body);
                int column = 5;
                for (String key : List.of("present", "late", "excused", "absent")) numeric(row, column++, number(session, key), body);
                if (session.get("pending") instanceof Number pending) numeric(row, column, pending.longValue(), body);
                else text(row, column, "—", body);
                numeric(row, column + 1, number(session, "faceCheckIns"), body);
                text(row, column + 2, Boolean.TRUE.equals(session.get("attendanceFinalized")) ? "Đã chốt"
                        : Boolean.TRUE.equals(session.get("held")) ? "Chưa chốt" : "Chưa diễn ra", body);
            }
            widths(bySession, 6, 32, 12, 14, 14, 9, 9, 12, 8, 13, 14, 14);
            bySession.createFreezePane(0, 3);

            workbook.write(output);
            String code = Objects.toString(record.get("code"), "lop").replaceAll("[^A-Za-z0-9_-]", "-");
            return new Export("thong-ke-chuyen-can-" + code + ".xlsx", output.toByteArray());
        } catch (IOException exception) {
            throw new UncheckedIOException("Không tạo được file Excel thống kê chuyên cần", exception);
        }
    }

    private static String day(Object value) {
        return value == null ? "—" : LocalDate.parse(value.toString()).format(DATE);
    }

    private static void heading(Row row, String[] labels, CellStyle style) {
        row.setHeightInPoints(30);
        for (int column = 0; column < labels.length; column++) text(row, column, labels[column], style);
    }

    private static void text(Row row, int column, String value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value);
        if (style != null) cell.setCellStyle(style);
    }

    private static void numeric(Row row, int column, long value, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private static void widths(Sheet sheet, int... characters) {
        for (int column = 0; column < characters.length; column++) sheet.setColumnWidth(column, characters[column] * 256);
    }
}
