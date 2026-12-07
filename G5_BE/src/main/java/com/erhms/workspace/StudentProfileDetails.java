package com.erhms.workspace;

import com.erhms.user.validation.GmailAddress;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.erhms.workspace.WorkflowData.date;
import static com.erhms.workspace.WorkflowData.invalid;
import static com.erhms.workspace.WorkflowData.text;

final class StudentProfileDetails {
    private record Field(String key, String column, int length) {}

    private static final List<Field> TEXT_FIELDS = List.of(
            new Field("familyName", "family_name", 120), new Field("middleName", "middle_name", 120),
            new Field("givenName", "given_name", 120), new Field("gender", "gender", 40),
            new Field("ethnicity", "ethnicity", 100), new Field("religion", "religion", 100),
            new Field("nationality", "nationality", 100), new Field("alternateEmail", "alternate_email", 190),
            new Field("homePhone", "home_phone", 20), new Field("province", "province", 120),
            new Field("ward", "ward", 120), new Field("identityIssuePlace", "identity_issue_place", 255),
            new Field("passportNumber", "passport_number", 40), new Field("parentName", "parent_name", 120),
            new Field("parentOccupation", "parent_occupation", 120), new Field("parentWorkplace", "parent_workplace", 255),
            new Field("parentPhone", "parent_phone", 20), new Field("parentEmail", "parent_email", 190),
            new Field("parentAddress", "parent_address", 500), new Field("campus", "campus", 120),
            new Field("major", "major", 160), new Field("cohort", "cohort", 40));
    private static final String COLUMNS = TEXT_FIELDS.stream().map(Field::column).collect(Collectors.joining(","))
            + ",identity_issued_on,passport_expires_on";

    private StudentProfileDetails() {}

    static void attach(WorkflowData data, Map<String,Object> record) {
        var rows = data.rows("SELECT " + COLUMNS + " FROM student_profiles WHERE user_id=?", record.get("id"));
        if (!rows.isEmpty()) record.putAll(rows.get(0));
    }

    static String fullName(Map<String,Object> input) {
        if (!input.containsKey("givenName") && !input.containsKey("familyName") && !input.containsKey("middleName"))
            return text(input, "fullName", 120, true);
        String name = List.of(text(input, "familyName", 120, false), text(input, "middleName", 120, false),
                text(input, "givenName", 120, true)).stream().filter(part -> !part.isBlank()).collect(Collectors.joining(" "));
        if (name.length() > 120) throw invalid("givenName", "Họ và tên tối đa 120 ký tự.");
        return name;
    }

    static Map<String,Object> changes(Map<String,Object> input) {
        var changes = new LinkedHashMap<String,Object>();
        for (Field field : TEXT_FIELDS) {
            if (!input.containsKey(field.key())) continue;
            String value = text(input, field.key(), field.length(), false);
            if (!value.isEmpty() && (field.key().equals("alternateEmail") || field.key().equals("parentEmail"))
                    && !GmailAddress.isValid(value))
                throw invalid(field.key(), GmailAddress.MESSAGE);
            if (!value.isEmpty() && (field.key().equals("homePhone") || field.key().equals("parentPhone"))
                    && !value.replaceAll("[ .()-]", "").matches("\\+?[0-9]{7,15}"))
                throw invalid(field.key(), "Số điện thoại không hợp lệ.");
            changes.put(field.column(), value.isEmpty() ? null : value);
        }
        if (input.containsKey("identityIssuedOn")) {
            LocalDate issued = date(input, "identityIssuedOn", false);
            if (issued != null && issued.isAfter(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))))
                throw invalid("identityIssuedOn", "Ngày cấp không được ở tương lai.");
            changes.put("identity_issued_on", issued);
        }
        if (input.containsKey("passportExpiresOn"))
            changes.put("passport_expires_on", date(input, "passportExpiresOn", false));
        return changes;
    }

    static void save(WorkflowData data, long studentId, Map<String,Object> changes) {
        if (changes.isEmpty()) return;
        String assignments = changes.keySet().stream().map(column -> column + "=?").collect(Collectors.joining(","));
        var arguments = new ArrayList<>(changes.values());
        arguments.add(studentId);
        data.jdbc.update("UPDATE student_profiles SET " + assignments + " WHERE user_id=?", arguments.toArray());
    }
}
