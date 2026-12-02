package com.erhms.workspace;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

final class AttendanceDay {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private AttendanceDay() {}

    static String restriction(Map<String, Object> session) {
        if (Boolean.TRUE.equals(session.get("attendanceFinalized"))) return "Buổi học đã chốt điểm danh.";
        return restriction(session.get("startsAt"), LocalDate.now(ZONE));
    }

    static String restriction(Object startsAt, LocalDate today) {
        LocalDate lessonDay = Instant.parse(startsAt.toString()).atZone(ZONE).toLocalDate();
        return lessonDay.equals(today) ? null : "Chỉ được điểm danh trong ngày diễn ra buổi học (" + lessonDay.format(DATE) + ").";
    }
}
