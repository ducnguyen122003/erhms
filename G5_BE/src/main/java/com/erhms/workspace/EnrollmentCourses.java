package com.erhms.workspace;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The registered programs and their base prices, independent of negotiated contract tuition. */
public final class EnrollmentCourses {
    public record Course(String name,int durationMonths,BigDecimal tuitionFee) {}

    private static final String ELECTRONICS = "Sửa chữa Điện tử";
    private static final String REFRIGERATION = "Sửa chữa Điện lạnh & Inverter";
    private static final Map<String,String> FORMER_NAMES = Map.of(
            ELECTRONICS,"Sửa chữa Điện tử - Điện gia dụng",
            REFRIGERATION,"Sửa chữa Điện lạnh, Điện gia dụng & Inverter");

    public static final List<Course> CATALOG=List.of(
            new Course("Sửa chữa máy tính Laptop chuyên nghiệp",4,new BigDecimal("14200000")),
            new Course("Sửa chữa máy tính PC & máy in",4,new BigDecimal("13000000")),
            new Course(ELECTRONICS,6,new BigDecimal("11480000")),
            new Course(REFRIGERATION,6,new BigDecimal("21900000")));
    public static final List<String> NAMES=CATALOG.stream().map(Course::name).toList();

    private EnrollmentCourses() {}

    public static String normalized(String name) {
        return Normalizer.normalize(name==null?"":name,Normalizer.Form.NFC).strip().replaceAll("(?U)\\s+"," ").toLowerCase(Locale.ROOT);
    }

    public static Course find(Object name) {
        String key=normalized(name instanceof String value?value:null);
        if(key.isEmpty())return null;
        return CATALOG.stream().filter(course->normalized(course.name()).equals(key)
                ||normalized(formerName(course.name())).equals(key)).findFirst().orElse(null);
    }

    public static String currentName(String name) {
        Course course=find(name);
        return course==null?name:course.name();
    }

    static String formerName(String name) {
        return name==null?null:FORMER_NAMES.get(name);
    }
}
