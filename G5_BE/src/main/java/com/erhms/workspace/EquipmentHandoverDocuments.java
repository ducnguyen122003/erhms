package com.erhms.workspace;

import com.erhms.user.entity.User;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.erhms.workspace.EquipmentRequestFolders.*;
import static com.erhms.workspace.WorkflowData.conflict;
import static com.erhms.workspace.WorkflowData.invalid;
import static com.erhms.workspace.WorkflowData.uuid;

@Service
public class EquipmentHandoverDocuments {
    private static final String ADDRESS = "46A Phố Vọng, Hà Nội";
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final Pattern FIELD = Pattern.compile("\\$\\{([a-zA-Z]+)\\|([^}]+)}");

    private final WorkflowData data;
    private final ObjectMapper json;
    private final byte[] template;

    public EquipmentHandoverDocuments(WorkflowData data, ObjectMapper json) throws IOException {
        this.data = data;
        this.json = json;
        try (var input = new ClassPathResource("equipment/equipment-handover-template.docx").getInputStream()) {
            template = input.readAllBytes();
        }
    }

    public record ExportFile(String filename, byte[] bytes) {}

    @Transactional
    public ExportFile export(String id, String query, String stage, User actor) {
        validatePage(query, 0);
        UUID classId = classKey(id);
        if (classId == null) throw invalid("id", "Chọn thư mục lớp để tạo biên bản bàn giao.");

        var folder = folder(classId);
        var args = new ArrayList<Object>(List.of(classId));
        String search = requestSearch(query, args);
        String stageCondition = documentStageCondition(stage);
        var requests = documentRequests(actor, "r.class_id=? AND " + stageCondition + search, args);
        if (requests.isEmpty()) throw conflict("Không có yêu cầu bàn giao phù hợp để tạo biên bản.");

        var documentNumbers = assignNumbers(classId, stageCondition, requests);
        String folderCode = safeFilePart(value(folder, "code"));
        try (var bytes = new ByteArrayOutputStream(); var zip = new ZipOutputStream(bytes)) {
            for (var request : requests) {
                String number = documentNumbers.get(value(request, "id"));
                zip.putNextEntry(new ZipEntry(documentFilename(request, number)));
                zip.write(document(folder, request, number));
                zip.closeEntry();
            }
            zip.finish();
            return new ExportFile("bien-ban-thiet-bi-" + folderCode + ".zip", bytes.toByteArray());
        } catch (IOException failure) {
            throw new IllegalStateException("Không thể tạo biên bản thiết bị từ mẫu Word.", failure);
        }
    }

    @Transactional
    public ExportFile exportRequest(String id, User actor) {
        var target = data.record("requests", id, actor);
        if (target.get("classId") == null || target.get("studentId") == null)
            throw conflict("Yêu cầu cần gắn với lớp và học viên để tạo biên bản bàn giao.");
        UUID classId = uuid(value(target, "classId"));
        if (Boolean.TRUE.equals(target.get("damageAssessmentPending")))
            throw conflict("Cần IT xác nhận tỷ lệ thiệt hại trước khi tải biên bản bàn giao thiết bị mới.");
        if (Boolean.TRUE.equals(target.get("compensationPaymentPending")))
            throw conflict("Cần kế toán xác nhận đã nhận đủ tiền bồi thường trước khi tải biên bản bàn giao.");
        String stageCondition = documentStageCondition("ALL");
        var requests = documentRequests(actor, "r.class_id=? AND r.id=? AND " + stageCondition, List.of(classId, uuid(id)));
        if (requests.isEmpty()) throw conflict("Chỉ tải được biên bản của yêu cầu đã tiếp nhận hoặc đã bàn giao.");

        var request = requests.get(0);
        String number = assignNumbers(classId, stageCondition, requests).get(value(request, "id"));
        try {
            return new ExportFile(documentFilename(request, number), document(folder(classId), request, number));
        } catch (IOException failure) {
            throw new IllegalStateException("Không thể tạo biên bản thiết bị từ mẫu Word.", failure);
        }
    }

    private Map<String,Object> folder(UUID classId) {
        return data.one("""
                SELECT c.code,c.name,(SELECT MAX(s.ends_at) FROM training_sessions s WHERE s.class_id=c.id) AS last_session_end
                FROM training_classes c WHERE c.id=?
                """, classId);
    }

    private static String documentStageCondition(String stage) {
        return handoverStageCondition(stage)
                +" AND NOT COALESCE(("+EquipmentReplacement.PENDING_ASSESSMENT+"),FALSE)"
                +" AND NOT ("+EquipmentReplacement.PENDING_PAYMENT+")";
    }

    private List<Map<String,Object>> documentRequests(User actor, String scope, List<Object> args) {
        return data.rows("""
                SELECT r.id,r.student_name,r.student_code,c.code AS contract_code,c.template_data AS contract_template_data,
                       COALESCE(NULLIF(student.phone,''),c.applicant_phone) AS student_phone,
                       COALESCE(NULLIF(p.identity_number,''),p.passport_number) AS student_identity,p.address AS student_address
                FROM (%s) r JOIN m_user student ON student.user_id=r.student_id
                LEFT JOIN student_profiles p ON p.user_id=r.student_id
                LEFT JOIN training_enrollments e ON e.class_id=r.class_id AND e.student_id=r.student_id
                LEFT JOIN training_contracts c ON c.student_id=r.student_id AND c.status IN ('SIGNED','ACTIVE','COMPLETED')
                    AND c.id=COALESCE(
                        (SELECT l.contract_id FROM equipment_loans l WHERE l.request_id=r.id AND l.student_id=r.student_id
                         AND l.class_id=r.class_id AND l.contract_id IS NOT NULL ORDER BY l.received_at DESC NULLS LAST,l.id LIMIT 1),
                        (SELECT old.contract_id FROM equipment_loans old WHERE old.id=r.previous_loan_id
                         AND old.class_id=r.class_id AND old.student_id=r.student_id),
                        e.contract_id,
                        (SELECT same_class.id FROM training_contracts same_class WHERE same_class.class_id=r.class_id
                         AND same_class.student_id=r.student_id AND same_class.status IN ('SIGNED','ACTIVE','COMPLETED')
                         ORDER BY same_class.created_at DESC,same_class.id LIMIT 1))
                WHERE %s
                ORDER BY r.student_name,r.student_id,r.created_at,r.id
                """.formatted(data.base("requests", actor), scope), args.toArray());
    }

    private Map<String,String> assignNumbers(UUID classId, String stageCondition, List<Map<String,Object>> requests) {
        int year = LocalDate.now(VIETNAM).getYear();
        data.jdbc.update("INSERT INTO equipment_handover_document_counters(issued_year) VALUES (?) ON CONFLICT DO NOTHING", year);
        int lastNumber = data.jdbc.queryForObject("SELECT last_number FROM equipment_handover_document_counters WHERE issued_year=? FOR UPDATE", Integer.class, year);

        var args = new ArrayList<Object>(List.of(classId));
        var requestIds = requests.stream().map(request -> value(request, "id")).toList();
        requestIds.forEach(id -> args.add(uuid(id)));
        String placeholders = String.join(",", Collections.nCopies(requestIds.size(), "?"));
        // Lock requests in a stable order, including reprints, so batches spanning New Year's Eve also agree on the assigned number.
        var lockedRequests = data.rows("""
                SELECT r.id,r.handover_document_year,r.handover_document_number FROM equipment_requests r
                WHERE r.class_id=? AND %s AND r.id IN (%s) ORDER BY r.id FOR UPDATE
                """.formatted(stageCondition, placeholders), args.toArray());
        if (lockedRequests.size() != requests.size()) throw conflict("Danh sách bàn giao vừa thay đổi. Hãy tải lại thư mục lớp.");

        Map<String,String> numbers = new LinkedHashMap<>();
        for (var request : lockedRequests) {
            if (request.get("handoverDocumentNumber") instanceof Number number) {
                int issuedYear = ((Number)request.get("handoverDocumentYear")).intValue();
                numbers.put(value(request, "id"), formatNumber(issuedYear, number.intValue()));
            }
        }
        int newCount = requests.size() - numbers.size();
        if (newCount > 9999 - lastNumber) throw conflict("Đã hết số biên bản bàn giao trong năm " + year + ".");
        int nextNumber = lastNumber;
        for (String id : requestIds) {
            if (numbers.containsKey(id)) continue;
            nextNumber++;
            data.jdbc.update("UPDATE equipment_requests SET handover_document_year=?,handover_document_number=? WHERE id=?",
                    year, nextNumber, uuid(id));
            numbers.put(id, formatNumber(year, nextNumber));
        }
        if (nextNumber != lastNumber)
            data.jdbc.update("UPDATE equipment_handover_document_counters SET last_number=? WHERE issued_year=?", nextNumber, year);
        return numbers;
    }

    private static String formatNumber(int year, int number) {
        return String.format(Locale.ROOT, "%02d%04d", year % 100, number);
    }

    private static String documentFilename(Map<String,Object> request, String number) {
        return "bien-ban-" + safeFilePart(value(request, "studentCode")) + "-" + number + ".docx";
    }

    private byte[] document(Map<String,Object> folder, Map<String,Object> request, String number) throws IOException {
        Map<String,String> fields = new LinkedHashMap<>();
        for (String key : List.of("studentName", "studentCode", "studentIdentity", "studentPhone", "studentAddress",
                "contractCode")) fields.put(key, value(request, key));
        fillContractProfile(fields, value(request, "contractTemplateData"));
        fields.put("documentNumber", number);
        fields.put("className", combine(value(folder, "code"), value(folder, "name"), " - "));
        fields.put("centerAddress", ADDRESS);
        fields.put("returnDueOn", formattedDate(localDate(folder.get("lastSessionEnd"))));

        try (var document = new XWPFDocument(new ByteArrayInputStream(template))) {
            for (var paragraph : document.getParagraphs()) for (var run : paragraph.getRuns()) {
                String text = run.getText(0);
                if (text == null || !text.contains("${")) continue;
                run.setText(FIELD.matcher(text).replaceAll(match -> {
                    String value = fields.getOrDefault(match.group(1), "");
                    return Matcher.quoteReplacement(value.isBlank() ? match.group(2) : value);
                }), 0);
            }
            var output = new ByteArrayOutputStream();
            document.write(output);
            return output.toByteArray();
        }
    }

    private void fillContractProfile(Map<String,String> fields, String snapshot) {
        if (snapshot.isBlank()) return;
        try {
            var saved = json.readTree(snapshot);
            if (fields.get("studentIdentity").isBlank()) fields.put("studentIdentity", saved.path("studentIdentityNumber").asText(""));
            if (fields.get("studentAddress").isBlank()) fields.put("studentAddress", saved.path("studentAddress").asText(""));
        } catch (JsonProcessingException ignored) {
            // Legacy snapshots can be incomplete. Leave the paper fields available for manual completion.
        }
    }

    private static String value(Map<String,Object> record, String key) {
        return Objects.toString(record.get(key), "").strip();
    }

    private static LocalDate localDate(Object stored) {
        return stored == null ? null : OffsetDateTime.parse(stored.toString()).atZoneSameInstant(VIETNAM).toLocalDate();
    }

    private static String formattedDate(LocalDate date) {
        return date == null ? "" : date.format(DATE);
    }

    private static String combine(String first, String second, String separator) {
        return first.isBlank() ? second : second.isBlank() || first.equals(second) ? first : first + separator + second;
    }

    private static String safeFilePart(String value) {
        return value.replaceAll("[^a-zA-Z0-9._-]", "-");
    }
}
