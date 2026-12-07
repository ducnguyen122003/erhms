package db.migration;

import com.erhms.workspace.EnrollmentCourses;
import com.erhms.workspace.FixedCourseCatalog;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Puts the four fixed programs back to their hard-coded code, duration and base tuition:
 * LT Laptop 4 months 14,200,000; PC 4 months 13,000,000; DT Điện tử 6 months 11,480,000; DL Điện lạnh 6 months 21,900,000.
 * A fixed course missing from the database is inserted again with the default gradebook.
 */
public class V60__hardcode_fixed_courses extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        for (int index = 0; index < EnrollmentCourses.CATALOG.size(); index++) {
            var course = EnrollmentCourses.CATALOG.get(index);
            var id = FixedCourseCatalog.IDS.get(index);
            String code = FixedCourseCatalog.CODES.get(index);
            // The code column is unique: move any other course off the fixed code first.
            try (var free = connection.prepareStatement(
                    "UPDATE training_courses SET code=? WHERE code=? AND id<>?")) {
                free.setString(1, "OLD-" + code + "-" + id.toString().substring(0, 8));
                free.setString(2, code);
                free.setObject(3, id);
                free.executeUpdate();
            }
            int updated;
            try (var update = connection.prepareStatement(
                    "UPDATE training_courses SET code=?,name=?,duration_months=?,tuition_fee=?,fixed_catalog=TRUE WHERE id=?")) {
                update.setString(1, code);
                update.setString(2, course.name());
                update.setInt(3, course.durationMonths());
                update.setBigDecimal(4, course.tuitionFee());
                update.setObject(5, id);
                updated = update.executeUpdate();
            }
            if (updated == 0) {
                try (var insert = connection.prepareStatement(
                        "INSERT INTO training_courses(id,code,name,profession,duration_months,total_sessions,tuition_fee,objectives,status,manager_id,class_capacity,fixed_catalog) VALUES (?,?,?,?,?,1,?,?,'OPEN',NULL,20,TRUE)")) {
                    insert.setObject(1, id);
                    insert.setString(2, code);
                    insert.setString(3, course.name());
                    insert.setString(4, course.name());
                    insert.setInt(5, course.durationMonths());
                    insert.setBigDecimal(6, course.tuitionFee());
                    insert.setString(7, "Đào tạo kiến thức và thực hành " + course.name());
                    insert.executeUpdate();
                }
            }
        }
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO course_assessments(id, course_id, title, weight)
                    SELECT gen_random_uuid(), course.id, preset.title, preset.weight
                    FROM training_courses course
                    CROSS JOIN (VALUES
                        ('Điểm kiểm tra lần 1', 30),
                        ('Điểm kiểm tra lần 2', 30),
                        ('Điểm kiểm tra cuối kỳ', 40)
                    ) AS preset(title, weight)
                    WHERE course.fixed_catalog = TRUE
                      AND NOT EXISTS (SELECT 1 FROM course_assessments a WHERE a.course_id = course.id)
                    """);
        }
    }
}
