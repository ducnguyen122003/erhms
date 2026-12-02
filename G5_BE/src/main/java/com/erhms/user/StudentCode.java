package com.erhms.user;

import java.util.Locale;

/**
 * Student codes shown across the workspace. Students carry a stored code in {@code m_user.student_code}
 * (major + intake year + number, e.g. LT260001, see {@code StudentCodes}); accounts created before that rule,
 * or without a known major, fall back to the legacy code derived from the immutable account key (HV000123).
 */
public final class StudentCode {
    private StudentCode() {}

    /** Legacy code derived from the account key; used only when no stored code exists. */
    public static String fromId(Long id) {
        if (id == null) return null;
        if (id <= 0) throw new IllegalArgumentException("Student account ID must be positive");
        return String.format(Locale.ROOT, "HV%06d", id);
    }

    /** The displayed code: the stored one when present, otherwise the legacy code. */
    public static String of(String stored, Long id) {
        return stored != null && !stored.isBlank() ? stored : fromId(id);
    }

    /** The expression is an application constant, never input received from a request. */
    public static String sql(String idExpression) {
        String digits = "CAST(" + idExpression + " AS VARCHAR)";
        String legacy = "CASE WHEN " + idExpression + " IS NULL THEN NULL ELSE 'HV'||LPAD("
                + digits + ",GREATEST(6,LENGTH(" + digits + ")),'0') END";
        return "COALESCE((SELECT student_code_user.student_code FROM m_user student_code_user WHERE student_code_user.user_id="
                + idExpression + ")," + legacy + ")";
    }
}
