package com.erhms.workspace;

import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * Imports a cohort of learners from the centre's Excel list (Mã học viên, Họ và tên, Ngày sinh, Giới tính, Địa chỉ,
 * Số điện thoại, Email, CCCD) as fully onboarded students, the same state the normal workflow ends in:
 * <ul>
 *   <li>a student account (the e-mail in the file, one fixed password) with the code from the file and a profile;</li>
 *   <li>an Excel intake record, completed, with a signed and approved contract for the course of the code's major;</li>
 *   <li>tuition and the equipment deposit confirmed by the accountant;</li>
 *   <li>a place in a new class of that course: classes of at most {@code classSize} learners, each with its own new
 *       lecturer, a room and a fixed weekly timetable created by the normal class planning;</li>
 *   <li>one practice kit handed over by IT, with its initial equipment request.</li>
 * </ul>
 * Everything happens in one transaction, so a problem in the file or the database leaves no partial import.
 * Importing the same file again is detected and does nothing. Face registration is not part of the import.
 */
@Service
public class CohortImportService {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final List<String> HEADERS = List.of("Mã học viên", "Họ và tên", "Ngày sinh", "Giới tính", "Địa chỉ", "Số điện thoại", "Email", "CCCD");
    static final BigDecimal KIT_VALUE = new BigDecimal("1500000");
    static final String SOURCE_NOTE = "Nhập từ danh sách học viên Excel";
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern PHONE = Pattern.compile("^0\\d{9,10}$");
    private static final Pattern IDENTITY = Pattern.compile("^\\d{9}(\\d{3})?$");
    private static final List<List<Integer>> WEEKLY_PATTERNS = List.of(List.of(1, 3, 5), List.of(2, 4, 6));
    /** Teaching time of each major; rooms are chosen so that no two classes overlap. */
    private static final Map<String, LocalTime[]> TIMES = Map.of(
            "LT", new LocalTime[]{LocalTime.of(8, 0), LocalTime.of(11, 0)},
            "PC", new LocalTime[]{LocalTime.of(13, 30), LocalTime.of(16, 30)},
            "DT", new LocalTime[]{LocalTime.of(8, 0), LocalTime.of(11, 0)},
            "DL", new LocalTime[]{LocalTime.of(18, 0), LocalTime.of(21, 0)});
    private static final List<String> MAJOR_ORDER = List.of("LT", "PC", "DT", "DL");
    private static final String[] FAMILY = {"Nguyễn", "Trần", "Lê", "Phạm", "Hoàng", "Vũ", "Đặng", "Bùi", "Đỗ", "Ngô"};
    private static final String[] MIDDLE = {"Văn", "Đức", "Minh", "Quang", "Thanh", "Hữu", "Ngọc", "Công"};
    private static final String[] GIVEN = {"Hùng", "Dũng", "Hải", "Long", "Nam", "Phong", "Sơn", "Tuấn", "Thắng", "Hòa",
            "Bình", "Cường", "Khoa", "Trung", "Quân", "Việt", "Hiếu", "Kiên", "Thành", "Lâm"};

    public record Options(Path file, String password, LocalDate startsOn, int classSize, String managerEmail,
                          String accountantEmail, String itEmail, String equipmentGroupCode, String lecturerDomain, boolean dryRun) {}

    public record Learner(int row, String code, String fullName, LocalDate dateOfBirth, String gender, String address,
                          String phone, String email, String identityNumber) {
        String prefix() { return code.substring(0, 2); }
    }

    public record ClassResult(String code, String name, String room, String weekdays, String time, LocalDate startsOn,
                              LocalDate endsOn, int sessions, String lecturerName, String lecturerEmail, int learners) {}

    public record Result(boolean alreadyImported, boolean dryRun, int learners, int assets, List<ClassResult> classes) {}

    private record Course(UUID id, String name, int months, BigDecimal tuition) {}
    private record Room(UUID id, String code, String name) {}

    private final WorkflowData d;
    private final TransactionTemplate transactions;
    private final PasswordEncoder passwords;
    private final UserRepository users;
    private final AdminClassPlanningService planning;
    private final ObjectMapper json;

    public CohortImportService(WorkflowData d, PlatformTransactionManager manager, PasswordEncoder passwords, UserRepository users,
                               AdminClassPlanningService planning, ObjectMapper json) {
        this.d = d;
        this.transactions = new TransactionTemplate(manager);
        this.passwords = passwords;
        this.users = users;
        this.planning = planning;
        this.json = json;
    }

    // ------------------------------------------------------------------ reading the file

    /** Reads and validates the first sheet. Throws with every problem found, by row, before anything is written. */
    public static List<Learner> read(Path file) {
        List<String> errors = new ArrayList<>();
        List<Learner> learners = new ArrayList<>();
        try (var input = Files.newInputStream(file); var workbook = WorkbookFactory.create(input)) {
            var sheet = workbook.getSheetAt(0);
            var formatter = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(sheet.getFirstRowNum());
            Map<String, Integer> columns = new HashMap<>();
            if (header != null) for (Cell cell : header) columns.put(key(formatter.formatCellValue(cell)), cell.getColumnIndex());
            List<String> missing = HEADERS.stream().filter(name -> !columns.containsKey(key(name))).toList();
            if (!missing.isEmpty()) throw new IllegalArgumentException("Thiếu cột: " + String.join(", ", missing) + ". Cần đủ các cột: " + String.join(", ", HEADERS) + ".");
            LocalDate today = LocalDate.now(ZONE);
            for (int index = sheet.getFirstRowNum() + 1; index <= sheet.getLastRowNum(); index++) {
                Row row = sheet.getRow(index);
                if (row == null) continue;
                int number = index + 1;
                String code = text(row, columns, "Mã học viên", formatter).toUpperCase(Locale.ROOT);
                String name = text(row, columns, "Họ và tên", formatter).replaceAll("\\s+", " ");
                String email = text(row, columns, "Email", formatter).toLowerCase(Locale.ROOT);
                if (code.isEmpty() && name.isEmpty() && email.isEmpty()) continue;
                String gender = text(row, columns, "Giới tính", formatter);
                String address = text(row, columns, "Địa chỉ", formatter);
                String phone = digits(row, columns, "Số điện thoại", formatter, 10);
                String identity = digits(row, columns, "CCCD", formatter, 12);
                LocalDate birth = date(row.getCell(columns.get(key("Ngày sinh"))), formatter);
                if (!StudentCodes.valid(code)) errors.add("Dòng " + number + ": mã học viên '" + code + "' không đúng dạng LT/PC/DT/DL + 2 số năm + 4 số thứ tự (0001–9999).");
                if (name.isEmpty() || name.length() > 120) errors.add("Dòng " + number + ": thiếu họ tên hoặc dài quá 120 ký tự.");
                if (!EMAIL.matcher(email).matches() || email.length() > 190) errors.add("Dòng " + number + ": email '" + email + "' không hợp lệ.");
                if (!PHONE.matcher(phone).matches()) errors.add("Dòng " + number + ": số điện thoại '" + phone + "' không hợp lệ.");
                if (!IDENTITY.matcher(identity).matches()) errors.add("Dòng " + number + ": CCCD '" + identity + "' phải gồm 12 chữ số.");
                if (birth == null) errors.add("Dòng " + number + ": ngày sinh không hợp lệ.");
                else if (Period.between(birth, today).getYears() < 18) errors.add("Dòng " + number + ": học viên chưa đủ 18 tuổi, không lập được hợp đồng.");
                if (!gender.isEmpty() && !Set.of("Nam", "Nữ", "Khác").contains(gender)) errors.add("Dòng " + number + ": giới tính phải là Nam, Nữ hoặc Khác.");
                if (address.length() > 500) errors.add("Dòng " + number + ": địa chỉ dài quá 500 ký tự.");
                learners.add(new Learner(number, code, name, birth, gender.isEmpty() ? null : gender, address.isEmpty() ? null : address, phone, email, identity));
            }
        } catch (IOException failure) {
            throw new IllegalArgumentException("Không đọc được file Excel: " + failure.getMessage(), failure);
        }
        if (learners.isEmpty()) errors.add("File không có học viên nào.");
        duplicates(learners, Learner::code, "mã học viên", errors);
        duplicates(learners, Learner::email, "email", errors);
        duplicates(learners, Learner::phone, "số điện thoại", errors);
        duplicates(learners, Learner::identityNumber, "CCCD", errors);
        duplicates(learners.stream().filter(learner -> StudentCodes.valid(learner.code())).toList(),
                learner -> learner.code().substring(2), "số thứ tự trong cùng năm (dùng chung cho mọi ngành)", errors);
        if (!errors.isEmpty()) throw new IllegalArgumentException(report(errors));
        return learners;
    }

    private static String key(String header) {
        return Normalizer.normalize(Objects.toString(header, ""), Normalizer.Form.NFC).strip().toLowerCase(Locale.ROOT);
    }

    private static String text(Row row, Map<String, Integer> columns, String header, DataFormatter formatter) {
        Cell cell = row.getCell(columns.get(key(header)));
        return cell == null ? "" : Normalizer.normalize(formatter.formatCellValue(cell), Normalizer.Form.NFC).strip();
    }

    /** Numbers typed as numbers lose their leading zeros in Excel; restore them to the expected length. */
    private static String digits(Row row, Map<String, Integer> columns, String header, DataFormatter formatter, int length) {
        Cell cell = row.getCell(columns.get(key(header)));
        if (cell == null) return "";
        if (cell.getCellType() == CellType.NUMERIC) {
            String value = new BigDecimal(cell.getNumericCellValue()).toPlainString();
            return value.length() < length ? "0".repeat(length - value.length()) + value : value;
        }
        return formatter.formatCellValue(cell).replaceAll("[\\s.\\-]", "");
    }

    private static LocalDate date(Cell cell, DataFormatter formatter) {
        if (cell == null) return null;
        try {
            if (cell.getCellType() == CellType.NUMERIC) return DateUtil.getLocalDateTime(cell.getNumericCellValue()).toLocalDate();
            String value = formatter.formatCellValue(cell).strip();
            if (value.matches("\\d{1,2}/\\d{1,2}/\\d{4}")) return LocalDate.parse(value, DateTimeFormatter.ofPattern("d/M/yyyy"));
            if (value.matches("\\d{4}-\\d{2}-\\d{2}")) return LocalDate.parse(value);
            if (value.matches("\\d{4,6}")) return DateUtil.getLocalDateTime(Double.parseDouble(value)).toLocalDate();
        } catch (RuntimeException ignored) { /* reported as an invalid date */ }
        return null;
    }

    private static void duplicates(List<Learner> learners, java.util.function.Function<Learner, String> value, String label, List<String> errors) {
        Map<String, List<Integer>> rows = new TreeMap<>();
        for (var learner : learners) rows.computeIfAbsent(value.apply(learner), ignored -> new ArrayList<>()).add(learner.row());
        rows.forEach((key, lines) -> { if (lines.size() > 1 && !key.isEmpty()) errors.add("Trùng " + label + " '" + key + "' ở các dòng " + lines + "."); });
    }

    private static String report(List<String> errors) {
        return "File có " + errors.size() + " lỗi:\n - " + String.join("\n - ", errors.subList(0, Math.min(30, errors.size())))
                + (errors.size() > 30 ? "\n - … và " + (errors.size() - 30) + " lỗi khác." : "");
    }

    // ------------------------------------------------------------------ import

    public Result run(Options options) {
        var learners = read(options.file());
        if (options.classSize() < 1 || options.classSize() > 500) throw new IllegalArgumentException("Sĩ số lớp phải từ 1 đến 500.");
        if (options.password() == null || options.password().length() < 8) throw new IllegalArgumentException("Mật khẩu phải có ít nhất 8 ký tự.");
        // Hash before opening the transaction: BCrypt is deliberately slow and should not hold database locks.
        var studentHashes = IntStream.range(0, learners.size()).parallel().mapToObj(ignored -> passwords.encode(options.password())).toList();
        return transactions.execute(status -> {
            var result = importLearners(learners, studentHashes, options);
            if (options.dryRun()) status.setRollbackOnly();
            return result;
        });
    }

    private Result importLearners(List<Learner> learners, List<String> hashes, Options options) {
        if (alreadyImported(learners)) return new Result(true, options.dryRun(), learners.size(), 0, List.of());
        User manager = staff("MANAGER", options.managerEmail());
        User accountant = staff("ACCOUNTANT", options.accountantEmail());
        User it = staff("IT_SUPPORT", options.itEmail());
        Map<String, Course> courses = courses();
        UUID equipmentGroup = equipmentGroup(options.equipmentGroupCode());
        String kitName = d.jdbc.queryForObject("SELECT name FROM m_equipment_group WHERE id=?", String.class, equipmentGroup);
        LocalDate startsOn = options.startsOn() != null ? options.startsOn() : LocalDate.now(ZONE).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        OffsetDateTime now = OffsetDateTime.now(ZONE);
        String domain = options.lecturerDomain() == null || options.lecturerDomain().isBlank() ? "bkvtcms.local" : options.lecturerDomain().strip();

        Map<String, List<Learner>> byMajor = new LinkedHashMap<>();
        for (String prefix : MAJOR_ORDER) {
            var group = learners.stream().filter(learner -> learner.prefix().equals(prefix)).sorted(Comparator.comparing(Learner::code)).toList();
            if (!group.isEmpty()) byMajor.put(prefix, group);
        }
        var kitCodes = kitCodes(learners.size());
        var rooms = d.rows("SELECT id,code,name FROM m_classroom WHERE status='ACTIVE' ORDER BY code,id").stream()
                .map(row -> new Room(UUID.fromString(row.get("id").toString()), row.get("code").toString(), row.get("name").toString())).toList();
        if (rooms.isEmpty()) throw new IllegalStateException("Chưa có phòng học nào đang hoạt động để xếp lớp.");

        List<ClassResult> classes = new ArrayList<>();
        int kit = 0, lecturerIndex = 0;
        for (var entry : byMajor.entrySet()) {
            String prefix = entry.getKey();
            Course course = courses.get(prefix);
            var group = entry.getValue();
            int count = (group.size() + options.classSize() - 1) / options.classSize();
            int offset = 0;
            for (int number = 1; number <= count; number++) {
                // Balanced classes: 125 learners with at most 30 per class become 5 classes of 25.
                int size = group.size() / count + (number <= group.size() % count ? 1 : 0);
                var members = group.subList(offset, offset + size);
                offset += size;
                String intake = members.get(0).code().substring(2, 4);
                String className = course.name() + " - K" + intake + " Lớp " + String.format(Locale.ROOT, "%02d", number);
                String lecturerName = FAMILY[lecturerIndex % FAMILY.length] + " " + MIDDLE[(lecturerIndex * 3) % MIDDLE.length] + " " + GIVEN[lecturerIndex % GIVEN.length];
                lecturerIndex++;
                String lecturerEmail = freeEmail("gv." + prefix.toLowerCase(Locale.ROOT) + String.format(Locale.ROOT, "%02d", number) + ".k" + intake, domain);
                long lecturer = createAccount(lecturerEmail, lecturerName, null, 2, passwords.encode(options.password()), null);
                d.jdbc.update("INSERT INTO course_lecturers(course_id,lecturer_id) SELECT ?,? WHERE NOT EXISTS(SELECT 1 FROM course_lecturers WHERE course_id=? AND lecturer_id=?)",
                        course.id(), lecturer, course.id(), lecturer);
                var slot = freeSlot(rooms, prefix, startsOn, course.months());
                Map<String, Object> plan = new LinkedHashMap<>();
                plan.put("courseId", course.id().toString());
                plan.put("name", className);
                plan.put("capacity", options.classSize());
                plan.put("lecturerId", lecturer);
                plan.put("planYear", slot.first().getYear());
                plan.put("startsOn", slot.first().toString());
                plan.put("endsOn", slot.last().toString());
                plan.put("weekdays", slot.weekdays());
                plan.put("startTime", TIMES.get(prefix)[0].toString());
                plan.put("endTime", TIMES.get(prefix)[1].toString());
                plan.put("classroomId", slot.room().id().toString());
                UUID classId = UUID.fromString(planning.create(plan, manager).get("id").toString());
                var created = d.one("SELECT code,starts_on,ends_on,total_sessions FROM training_classes WHERE id=?", classId);
                LocalDate classEnd = LocalDate.parse(created.get("endsOn").toString());
                for (var learner : members) {
                    enroll(learner, hashes.get(learners.indexOf(learner)), course, classId, slot.first(), classEnd, lecturer,
                            manager, accountant, it, equipmentGroup, kitName, kitCodes.get(kit++), now);
                }
                classes.add(new ClassResult(created.get("code").toString(), className, slot.room().name(), weekdays(slot.weekdays()),
                        TIMES.get(prefix)[0] + "–" + TIMES.get(prefix)[1], slot.first(), classEnd,
                        ((Number) created.get("totalSessions")).intValue(), lecturerName, lecturerEmail, members.size()));
            }
        }
        return new Result(false, options.dryRun(), learners.size(), kit, classes);
    }

    /** True when every learner of the file already exists with the same code; a partial match is an error. */
    private boolean alreadyImported(List<Learner> learners) {
        List<String> conflicts = new ArrayList<>();
        int existing = 0;
        for (var learner : learners) {
            var accounts = d.rows("SELECT user_id,role_id,student_code FROM m_user WHERE LOWER(TRIM(email))=?", learner.email());
            if (!accounts.isEmpty()) {
                var account = accounts.get(0);
                if (((Number) account.get("roleId")).longValue() == 3 && learner.code().equals(account.get("studentCode"))) existing++;
                else conflicts.add("Dòng " + learner.row() + ": email " + learner.email() + " đã thuộc một tài khoản khác trong hệ thống.");
                continue;
            }
            var holder = d.rows("SELECT email FROM m_user WHERE student_code=?", learner.code());
            if (!holder.isEmpty()) conflicts.add("Dòng " + learner.row() + ": mã " + learner.code() + " đã cấp cho " + holder.get(0).get("email") + ".");
            else if (d.count("SELECT COUNT(*) FROM m_user WHERE student_code LIKE ?", "__" + learner.code().substring(2)) > 0)
                conflicts.add("Dòng " + learner.row() + ": số thứ tự " + learner.code().substring(4) + " của năm " + learner.code().substring(2, 4) + " đã dùng cho học viên khác.");
        }
        if (existing == learners.size()) return true;
        if (existing > 0) conflicts.add(0, existing + "/" + learners.size() + " học viên trong file đã có trong hệ thống; file chỉ được nhập một lần.");
        if (!conflicts.isEmpty()) throw new IllegalStateException(report(conflicts));
        return false;
    }

    private User staff(String role, String email) {
        List<Long> ids;
        if (email != null && !email.isBlank()) {
            ids = d.jdbc.queryForList("SELECT u.user_id FROM m_user u JOIN m_role r ON r.role_id=u.role_id WHERE LOWER(u.email)=? AND r.code=? AND u.account_enabled=TRUE AND u.account_locked=FALSE",
                    Long.class, email.strip().toLowerCase(Locale.ROOT), role);
            if (ids.isEmpty()) throw new IllegalStateException("Không có tài khoản " + role + " đang hoạt động với email " + email + ".");
        } else {
            ids = d.jdbc.queryForList("SELECT u.user_id FROM m_user u JOIN m_role r ON r.role_id=u.role_id WHERE r.code=? AND u.account_enabled=TRUE AND u.account_locked=FALSE ORDER BY u.user_id",
                    Long.class, role);
            if (ids.size() != 1) throw new IllegalStateException("Có " + ids.size() + " tài khoản " + role + " đang hoạt động; hãy chỉ định email người phụ trách (--erhms.import."
                    + role.toLowerCase(Locale.ROOT).replace("_support", "") + "-email=...).");
        }
        return users.findWithRoleById(ids.get(0)).orElseThrow();
    }

    private Map<String, Course> courses() {
        Map<String, Course> courses = new HashMap<>();
        for (var row : d.rows("SELECT id,name,duration_months,tuition_fee FROM training_courses WHERE id IN (" + FixedCourseCatalog.ID_SQL + ")")) {
            String prefix = StudentCodes.prefix(row.get("name").toString());
            if (prefix != null) courses.put(prefix, new Course(UUID.fromString(row.get("id").toString()), row.get("name").toString(),
                    ((Number) row.get("durationMonths")).intValue(), new BigDecimal(row.get("tuitionFee").toString())));
        }
        if (courses.size() != 4) throw new IllegalStateException("Không tìm thấy đủ bốn khóa đào tạo cố định (Laptop, PC & máy in, Điện tử, Điện lạnh).");
        return courses;
    }

    private UUID equipmentGroup(String code) {
        var groups = code == null || code.isBlank()
                ? d.jdbc.queryForList("SELECT id FROM m_equipment_group WHERE status='ACTIVE' ORDER BY code", UUID.class)
                : d.jdbc.queryForList("SELECT id FROM m_equipment_group WHERE status='ACTIVE' AND code=?", UUID.class, code.strip());
        if (groups.size() != 1) throw new IllegalStateException(groups.isEmpty()
                ? "Chưa có loại thiết bị đang hoạt động (hoặc không tìm thấy mã " + code + ") để cấp bộ kít."
                : "Có nhiều loại thiết bị; hãy chỉ định mã loại cần cấp (--erhms.import.equipment-group=...).");
        return groups.get(0);
    }

    /** New kit codes continue the existing BK numbering (BK101, BK102, …) and never reuse a code. */
    private List<String> kitCodes(int count) {
        int highest = 0;
        for (String code : d.jdbc.queryForList("SELECT code FROM equipment_assets WHERE code LIKE 'BK%'", String.class)) {
            var match = Pattern.compile("^BK(\\d+)$").matcher(code);
            if (match.matches()) highest = Math.max(highest, Integer.parseInt(match.group(1)));
        }
        var codes = AssetCodes.sequence("BK" + String.format(Locale.ROOT, "%03d", highest + 1), count);
        if (d.count("SELECT COUNT(*) FROM equipment_assets WHERE code IN (" + String.join(",", codes.stream().map(code -> "'" + code + "'").toList()) + ")") > 0)
            throw new IllegalStateException("Mã thiết bị mới bị trùng với thiết bị đã có.");
        return codes;
    }

    private record Slot(Room room, List<Integer> weekdays, LocalDate first, LocalDate last) {}

    /** First room and weekly pattern whose whole timetable is free; classes of this import are already in the database. */
    private Slot freeSlot(List<Room> rooms, String prefix, LocalDate startsOn, int months) {
        LocalTime start = TIMES.get(prefix)[0], end = TIMES.get(prefix)[1];
        for (var room : rooms) {
            for (var pattern : WEEKLY_PATTERNS) {
                LocalDate first = startsOn.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(pattern.get(0))));
                LocalDate last = first.plusMonths(months);
                List<LocalDate> dates = first.datesUntil(last.plusDays(1)).filter(day -> pattern.contains(day.getDayOfWeek().getValue())).toList();
                var busy = d.rows("""
                        SELECT s.starts_at,s.ends_at FROM training_sessions s JOIN training_classes c ON c.id=s.class_id
                        WHERE c.status<>'CANCELLED' AND (s.classroom_id=? OR (s.classroom_id IS NULL AND LOWER(s.room)=LOWER(?)))
                          AND s.ends_at>? AND s.starts_at<?
                        """, room.id(), room.name(), first.atTime(start).atZone(ZONE).toOffsetDateTime(), last.atTime(end).atZone(ZONE).toOffsetDateTime());
                boolean free = dates.stream().noneMatch(day -> {
                    var from = day.atTime(start).atZone(ZONE).toInstant();
                    var to = day.atTime(end).atZone(ZONE).toInstant();
                    return busy.stream().anyMatch(session -> java.time.Instant.parse(session.get("startsAt").toString()).isBefore(to)
                            && java.time.Instant.parse(session.get("endsAt").toString()).isAfter(from));
                });
                if (free) return new Slot(room, pattern, first, last);
            }
        }
        throw new IllegalStateException("Không còn phòng trống cho lớp " + prefix + " vào khung giờ " + start + "–" + end + ". Hãy thêm phòng học hoặc đổi ngày khai giảng.");
    }

    /** gv.lt01.k26@domain, or gv.lt01.k26.2@domain when a previous import already used it. */
    private String freeEmail(String local, String domain) {
        String email = local + "@" + domain;
        for (int suffix = 2; d.count("SELECT COUNT(*) FROM m_user WHERE LOWER(email)=?", email.toLowerCase(Locale.ROOT)) > 0; suffix++)
            email = local + "." + suffix + "@" + domain;
        return email;
    }

    private static String weekdays(List<Integer> days) {
        return String.join(", ", days.stream().map(day -> day == 7 ? "CN" : "Thứ " + (day + 1)).toList());
    }

    private long createAccount(String email, String fullName, String phone, int role, String hash, String studentCode) {
        if (d.count("SELECT COUNT(*) FROM m_user WHERE LOWER(TRIM(email))=?", email.toLowerCase(Locale.ROOT)) > 0)
            throw new IllegalStateException("Email " + email + " đã có tài khoản trong hệ thống.");
        long id = d.count("SELECT nextval('m_user_seq')");
        d.jdbc.update("INSERT INTO m_user(user_id,email,password_hash,full_name,role_id,phone,account_enabled,account_locked,credentials_version,admin_version,student_code) VALUES (?,?,?,?,?,?,TRUE,FALSE,0,1,?)",
                id, email, hash, fullName, role, phone, studentCode);
        return id;
    }

    private void enroll(Learner learner, String hash, Course course, UUID classId, LocalDate classStart, LocalDate classEnd, long lecturer,
                        User manager, User accountant, User it, UUID equipmentGroup, String kitName, String kitCode, OffsetDateTime now) {
        long student = createAccount(learner.email(), learner.fullName(), learner.phone(), 3, hash, learner.code());
        String[] names = learner.fullName().split(" ");
        String[] place = place(learner.address());
        d.jdbc.update("""
                INSERT INTO student_profiles(user_id,date_of_birth,identity_number,address,manager_id,family_name,middle_name,given_name,gender,
                    nationality,province,ward,major,cohort) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, student, learner.dateOfBirth(), learner.identityNumber(), learner.address(), manager.id, names[0],
                names.length > 2 ? String.join(" ", Arrays.copyOfRange(names, 1, names.length - 1)) : null,
                names.length > 1 ? names[names.length - 1] : null, learner.gender(), "Việt Nam", place[1], place[0], course.name(),
                "K" + learner.code().substring(2, 4));

        // The manager's Excel intake, completed: contract signed and account created.
        UUID admission = UUID.randomUUID();
        d.jdbc.update("""
                INSERT INTO consultation_registrations(id,full_name,phone,email,program_name,contact_time,description,created_date,intake_source,imported_by,enrollment_course)
                VALUES (?,?,?,?,?,'any',?,?,'EXCEL',?,?)
                """, admission, learner.fullName(), learner.phone(), learner.email(), course.name(), SOURCE_NOTE, now, manager.id, course.name());
        d.jdbc.update("""
                INSERT INTO consultation_followups(id,consultation_id,status,updated_at,profile_created_at,profile_student_id)
                VALUES (?,?,'PROFILE_CREATED',?,?,?)
                """, UUID.randomUUID(), admission, now, now, student);
        d.jdbc.update("INSERT INTO consultation_notes(id,consultation_id,actor_id,channel,outcome,content) VALUES (?,?,?,'IN_PERSON','PROFILE_CREATED',?)",
                UUID.randomUUID(), admission, manager.id, SOURCE_NOTE + ": đã lập hợp đồng, cấp tài khoản và xếp lớp.");

        UUID contract = UUID.randomUUID();
        String contractCode = "HD-" + contract.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        while (d.count("SELECT COUNT(*) FROM training_contracts WHERE code=?", contractCode) > 0) {
            contract = UUID.randomUUID();
            contractCode = "HD-" + contract.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        }
        Map<String, Object> template = new LinkedHashMap<>();
        template.put("agreementDate", now.toLocalDate().toString());
        template.put("effectiveOn", now.toLocalDate().toString());
        template.put("studentDateOfBirth", learner.dateOfBirth().toString());
        template.put("studentIdentityNumber", learner.identityNumber());
        if (learner.address() != null) template.put("studentAddress", learner.address());
        template.put("endsOn", classEnd.toString());
        template.put("latestOpeningOn", classStart.toString());
        d.jdbc.update("""
                INSERT INTO training_contracts(id,code,student_id,student_email,applicant_name,applicant_phone,consultation_id,course_id,class_id,
                    registered_course_name,registered_duration_months,tuition_due,deposit_due,status,created_at,created_by,manager_id,accountant_id,
                    starts_on,payment_due_on,payment_schedule,signed_on,signature_method,signature_evidence,signature_sent_at,signature_submitted_at,
                    signature_submitted_by,signature_approved_at,signature_approved_by,handed_over_at,template_data)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'ACTIVE',?,?,?,?,?,?,'',?,'PAPER',?,?,?,?,?,?,?,?)
                """, contract, contractCode, student, learner.email(), learner.fullName(), learner.phone(), admission, course.id(), classId,
                course.name(), course.months(), course.tuition(), TrainingWorkflows.FIXED_EQUIPMENT_DEPOSIT, now, manager.id, manager.id, accountant.id,
                classStart, classStart, now.toLocalDate(), SOURCE_NOTE + " – bản giấy đã ký", now, now, manager.id, now, manager.id, now, json(template));

        for (var payment : List.of(Map.entry("TUITION", course.tuition()), Map.entry("DEPOSIT", TrainingWorkflows.FIXED_EQUIPMENT_DEPOSIT))) {
            boolean tuition = payment.getKey().equals("TUITION");
            d.jdbc.update("""
                    INSERT INTO financial_transactions(id,contract_id,kind,amount,status,created_at,bank_reference,payer_name,bank_name,memo,evidence,confirmed_by,confirmed_at)
                    VALUES (?,?,?,?,'CONFIRMED',?,?,?,?,?,?,?,?)
                    """, UUID.randomUUID(), contract, payment.getKey(), payment.getValue(), now,
                    "IMPORT-" + learner.code() + (tuition ? "-HP" : "-COC"), learner.fullName(), PaymentReceivingAccount.destination().get("bankName"),
                    learner.code() + (tuition ? " HOC PHI" : " COC THIET BI"), SOURCE_NOTE, accountant.id, now);
        }
        d.jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status,assignment_status,contract_id,created_at) VALUES (?,?,?,'ACTIVE','CONFIRMED',?,?)",
                UUID.randomUUID(), classId, student, contract, now);

        UUID asset = UUID.randomUUID(), request = UUID.randomUUID();
        d.jdbc.update("INSERT INTO equipment_assets(id,code,name,status,recorded_value,asset_condition,equipment_group_id) VALUES (?,?,?,'ASSIGNED',?,?,?)",
                asset, kitCode, kitName, KIT_VALUE, "Mới", equipmentGroup);
        d.jdbc.update("""
                INSERT INTO equipment_requests(id,requested_by,class_id,title,quantity,status,created_at,student_id,request_type,needed_on,description,equipment_group_id)
                VALUES (?,?,?,'Cấp thiết bị ban đầu',1,'DELIVERED',?,?,'INITIAL',?,?,?)
                """, request, lecturer, classId, now, student, classStart, "Bộ kít thực hành đầu khóa", equipmentGroup);
        d.jdbc.update("""
                INSERT INTO equipment_loans(id,asset_id,student_id,class_id,received_at,return_due_at,deposit_amount,return_status,request_id,contract_id,handed_over_by,receipt_evidence)
                VALUES (?,?,?,?,?,?,0,'ACTIVE',?,?,?,?)
                """, UUID.randomUUID(), asset, student, classId, now, classEnd.atTime(23, 59).atZone(ZONE).toOffsetDateTime(), request, contract, it.id,
                "Biên bản bàn giao đầu khóa – " + SOURCE_NOTE.toLowerCase(Locale.ROOT));
    }

    /** "Phường Hoa Lư, Tỉnh Ninh Bình" -> ward "Phường Hoa Lư", province "Tỉnh Ninh Bình". */
    static String[] place(String address) {
        if (address == null) return new String[]{null, null};
        int comma = address.lastIndexOf(',');
        if (comma < 0) return new String[]{null, null};
        String ward = address.substring(0, comma).strip(), province = address.substring(comma + 1).strip();
        return new String[]{ward.length() > 120 ? null : ward, province.length() > 120 ? null : province};
    }

    private String json(Map<String, Object> value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
