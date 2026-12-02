package db.migration;

import com.erhms.workspace.StudentCodes;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Stores student codes in the new format: major (LT, PC, DT, DL) + two-digit intake year + four-digit number shared
 * by all majors of that year (0001–9999). Existing students get a code from their latest contract (or class) when
 * the major is known; the others keep showing the legacy HV code until a contract gives them a major.
 */
public class V51__student_codes extends BaseJavaMigration {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE m_user ADD COLUMN student_code VARCHAR(8)");
            statement.execute("CREATE UNIQUE INDEX uq_m_user_student_code ON m_user(student_code)");
            statement.execute("CREATE TABLE student_code_years (code_year INTEGER PRIMARY KEY)");
        }
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        for (Long student : jdbc.queryForList("SELECT user_id FROM m_user WHERE role_id=3 ORDER BY user_id", Long.class)) {
            var sources = jdbc.queryForList("""
                    SELECT c.registered_course_name AS course_name,COALESCE(cl.starts_on,c.starts_on) AS starts_on,c.created_at AS created_at
                    FROM training_contracts c LEFT JOIN training_classes cl ON cl.id=c.class_id
                    WHERE c.student_id=? AND c.status<>'CANCELLED'
                    UNION ALL
                    SELECT co.name AS course_name,cl.starts_on AS starts_on,e.created_at AS created_at
                    FROM training_enrollments e JOIN training_classes cl ON cl.id=e.class_id LEFT JOIN training_courses co ON co.id=cl.course_id
                    WHERE e.student_id=?
                    ORDER BY created_at DESC
                    """, student, student);
            for (var source : sources) {
                String prefix = StudentCodes.prefix(source.get("course_name") == null ? null : source.get("course_name").toString());
                if (prefix == null) continue;
                StudentCodes.assign(jdbc, student, prefix, intakeYear(source.get("starts_on"), source.get("created_at")));
                break;
            }
        }
    }

    private static int intakeYear(Object startsOn, Object createdAt) {
        if (startsOn instanceof Date date) return date.toLocalDate().getYear();
        if (startsOn instanceof LocalDate date) return date.getYear();
        if (createdAt instanceof Timestamp stamp) return stamp.toInstant().atZone(ZONE).getYear();
        if (createdAt instanceof java.time.OffsetDateTime stamp) return stamp.atZoneSameInstant(ZONE).getYear();
        return LocalDate.now(ZONE).getYear();
    }
}
