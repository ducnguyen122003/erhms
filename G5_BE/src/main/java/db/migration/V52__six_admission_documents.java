package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Admission files now need six papers: CCCD, birth certificate copy, curriculum vitae, ID photo, health certificate
 * and high-school diploma. The former application form (APPLICATION_FORM) and old scans stay valid for files
 * already submitted, so nothing a learner sent is lost. The original check constraint was declared inline, so its
 * generated name differs between databases; it is found by its definition and replaced by a named one.
 */
public class V52__six_admission_documents extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        List<String> constraints = new ArrayList<>();
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("""
                     SELECT tc.constraint_name FROM information_schema.table_constraints tc
                     JOIN information_schema.check_constraints cc ON cc.constraint_name=tc.constraint_name AND cc.constraint_schema=tc.constraint_schema
                     WHERE LOWER(tc.table_name)='admission_profile_documents' AND tc.constraint_type='CHECK' AND cc.check_clause LIKE '%APPLICATION_FORM%'
                     """)) {
            while (result.next()) constraints.add(result.getString(1));
        }
        try (var statement = connection.createStatement()) {
            for (String name : constraints) statement.execute("ALTER TABLE admission_profile_documents DROP CONSTRAINT \"" + name.replace("\"", "\"\"") + "\"");
            statement.execute("""
                    ALTER TABLE admission_profile_documents ADD CONSTRAINT ck_admission_document_type CHECK (document_type IN (
                        'IDENTITY_CARD','BIRTH_CERTIFICATE','CURRICULUM_VITAE','ID_PHOTO','HEALTH_CERTIFICATE','HIGH_SCHOOL_DIPLOMA',
                        'APPLICATION_FORM','LEGACY_SCAN'))
                    """);
        }
    }
}
