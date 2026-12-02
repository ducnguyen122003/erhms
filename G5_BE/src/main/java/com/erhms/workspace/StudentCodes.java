package com.erhms.workspace;

import com.erhms.user.StudentCode;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Student code rule: two letters for the major, two digits for the intake year and a four-digit number from 0001
 * to 9999, e.g. LT260001. Numbers are shared by all majors of the same intake year (LT260011 and PC260011 cannot
 * both exist), which matches the codes the centre already hands out. The first free number is used, so codes
 * imported from older lists never exhaust the year.
 */
public final class StudentCodes {
    public static final Pattern FORMAT = Pattern.compile("^(LT|PC|DT|DL)(\\d{2})(\\d{4})$");
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    /** Major prefix of each fixed course, keyed by its current catalogue name. */
    private static final Map<String, String> PREFIXES = Map.of(
            "Sửa chữa máy tính Laptop chuyên nghiệp", "LT",
            "Sửa chữa máy tính PC & máy in", "PC",
            "Sửa chữa Điện tử", "DT",
            "Sửa chữa Điện lạnh & Inverter", "DL");

    private StudentCodes() {}

    /** LT, PC, DT or DL for a course name (current or former catalogue name), otherwise null. */
    public static String prefix(String courseName) {
        var course = EnrollmentCourses.find(courseName);
        return course == null ? null : PREFIXES.get(course.name());
    }

    /** The course name of a prefix, e.g. LT -> "Sửa chữa máy tính Laptop chuyên nghiệp". */
    public static String course(String prefix) {
        return PREFIXES.entrySet().stream().filter(entry -> entry.getValue().equals(prefix)).map(Map.Entry::getKey)
                .findFirst().orElse(null);
    }

    public static boolean valid(String code) {
        Matcher match = code == null ? null : FORMAT.matcher(code);
        return match != null && match.matches() && !match.group(3).equals("0000");
    }

    /** Two-digit intake year of a valid code, e.g. 26 for LT261234. */
    public static int year(String code) {
        Matcher match = FORMAT.matcher(code);
        if (!match.matches()) throw new IllegalArgumentException("Mã học viên không đúng định dạng");
        return Integer.parseInt(match.group(2));
    }

    /** Number part of a valid code, e.g. 1234 for LT261234. */
    public static int number(String code) {
        Matcher match = FORMAT.matcher(code);
        if (!match.matches()) throw new IllegalArgumentException("Mã học viên không đúng định dạng");
        return Integer.parseInt(match.group(3));
    }

    /** Serializes code assignment for an intake year; call before reading the numbers already in use. */
    static void lockYear(JdbcTemplate jdbc, int twoDigitYear) {
        jdbc.update("INSERT INTO student_code_years(code_year) VALUES (?) ON CONFLICT DO NOTHING", twoDigitYear);
        jdbc.queryForObject("SELECT code_year FROM student_code_years WHERE code_year=? FOR UPDATE", Integer.class, twoDigitYear);
    }

    /** Numbers already used in an intake year, by any major. */
    static BitSet usedNumbers(JdbcTemplate jdbc, int twoDigitYear) {
        String year = String.format(Locale.ROOT, "%02d", twoDigitYear);
        BitSet used = new BitSet(10_000);
        for (String code : jdbc.queryForList("SELECT student_code FROM m_user WHERE student_code LIKE ?", String.class, "__" + year + "____")) {
            if (valid(code) && year(code) == twoDigitYear) used.set(number(code));
        }
        return used;
    }

    /**
     * Gives a student the first free code of the intake year unless they already have one, and returns the code.
     * Returns null when the major is unknown; such accounts keep showing their legacy code.
     */
    public static String assign(JdbcTemplate jdbc, long studentId, String prefix, int intakeYear) {
        String existing = jdbc.queryForObject("SELECT student_code FROM m_user WHERE user_id=? FOR UPDATE", String.class, studentId);
        if (existing != null) return existing;
        if (prefix == null || !PREFIXES.containsValue(prefix)) return null;
        int year = Math.floorMod(intakeYear, 100);
        lockYear(jdbc, year);
        int next = usedNumbers(jdbc, year).nextClearBit(1);
        if (next > 9999) throw WorkflowData.conflict("Đã dùng hết mã học viên của năm 20" + String.format(Locale.ROOT, "%02d", year) + ".");
        String code = String.format(Locale.ROOT, "%s%02d%04d", prefix, year, next);
        jdbc.update("UPDATE m_user SET student_code=? WHERE user_id=? AND student_code IS NULL", code, studentId);
        return code;
    }

    /**
     * Assigns the code of a student from their contract: the major of the registered course and the year the class
     * (or the contract) starts. Used when the manager creates the student's account from a signed contract.
     */
    static String assignFromContracts(JdbcTemplate jdbc, long studentId, List<Map<String, Object>> contracts) {
        for (var contract : contracts) {
            String prefix = prefix(contract.get("registeredCourseName") == null ? null : contract.get("registeredCourseName").toString());
            if (prefix == null) continue;
            Object starts = contract.get("startsOn");
            int year = starts == null ? LocalDate.now(ZONE).getYear() : LocalDate.parse(starts.toString()).getYear();
            return assign(jdbc, studentId, prefix, year);
        }
        return null;
    }

    /** Contracts of an admission with the fields {@link #assignFromContracts} needs, newest first. */
    static List<Map<String, Object>> admissionContracts(WorkflowData data, UUID admission) {
        return data.rows("""
                SELECT c.registered_course_name,COALESCE(cl.starts_on,c.starts_on) AS starts_on FROM training_contracts c
                LEFT JOIN training_classes cl ON cl.id=c.class_id
                WHERE c.consultation_id=? AND c.status<>'CANCELLED' ORDER BY c.created_at DESC,c.id
                """, admission);
    }

    /** The code shown for an account: stored, or the legacy code when none was assigned. */
    public static String display(JdbcTemplate jdbc, long userId) {
        var stored = jdbc.queryForList("SELECT student_code FROM m_user WHERE user_id=?", String.class, userId);
        return StudentCode.of(stored.isEmpty() ? null : stored.get(0), userId);
    }
}
