package com.erhms;

import com.erhms.role.repository.RoleRepository;
import com.erhms.user.StudentCode;
import com.erhms.user.entity.User;
import com.erhms.user.repository.UserRepository;
import com.erhms.workspace.FixedCourseCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import java.util.zip.ZipInputStream;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:initial_equipment_requests;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "logging.level.root=WARN", "debug=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EquipmentInitialRequestsIntegrationTest {
    private static final String API = "/api/workspace/equipment-initial-requests";
    private static final String FOLDERS = "/api/workspace/equipment-request-folders";
    private static final String SCREENS = "/api/workspace/screens/";
    private static final String TITLE = "Bộ thực hành cho khóa mới";
    private static final String DESCRIPTION = "Dùng trong các buổi thực hành đầu khóa";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;

    private User lecturer;
    private User otherLecturer;
    private User it;
    private UUID classId;
    private UUID otherClassId;
    private UUID equipmentType;
    private LocalDate neededOn;

    @BeforeEach
    void setup() {
        lecturer = actor("LECTURER", "Giảng viên lớp mới");
        otherLecturer = actor("LECTURER", "Giảng viên lớp khác");
        it = actor("IT_SUPPORT", "Bộ phận thiết bị");
        classId = classroom(lecturer, "PLANNED");
        otherClassId = classroom(otherLecturer, "ACTIVE");
        equipmentType = equipmentType("Bộ dụng cụ");
        neededOn = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(3);
    }

    @Test
    void rosterListsOnlyEligibleStudentsInTheChosenClassAndSupportsSearch() throws Exception {
        User eligible = student("An", classId, "ACTIVE");
        User retry = student("Bình", classId, "ACTIVE");
        User alreadyRequested = student("Chi", classId, "ACTIVE");
        User alreadyReceived = student("Duy", classId, "ACTIVE");
        User disabled = student("Giang", classId, "ACTIVE");
        User locked = student("Hà", classId, "ACTIVE");
        User closedEnrollment = student("Hùng", classId, "ACTIVE");
        User pendingEnrollment = student("Khánh", classId, "PENDING");
        student("Lan", otherClassId, "ACTIVE");
        classroom(lecturer, "COMPLETED");

        existingRequest(classId, retry, "INITIAL", "REJECTED");
        existingRequest(classId, alreadyRequested, "INITIAL", "PREPARING");
        existingRequest(classId, alreadyReceived, "INITIAL", "REJECTED");
        returnedEquipment(alreadyReceived, classId);
        returnedEquipment(eligible, otherClassId);
        jdbc.update("UPDATE m_user SET account_enabled=FALSE WHERE user_id=?", disabled.id);
        jdbc.update("UPDATE m_user SET account_locked=TRUE WHERE user_id=?", locked.id);
        jdbc.update("UPDATE training_enrollments SET closed_at=CURRENT_TIMESTAMP WHERE class_id=? AND student_id=?", classId, closedEnrollment.id);
        existingRequest(classId, pendingEnrollment, "SUPPLEMENT", "REJECTED");

        read(lecturer, null).andExpect(jsonPath("$.classes.length()").value(1))
                .andExpect(jsonPath("$.classes[0].id").value(classId.toString()))
                .andExpect(jsonPath("$.items.length()").value(0));

        JsonNode data = body(read(lecturer, classId));
        assertEquals(Set.of(eligible.id, retry.id), studentIds(data));
        assertEquals(2, data.path("total").asInt());
        assertEquals(25, data.path("size").asInt());
        assertEquals(1, data.path("totalPages").asInt());

        mvc.perform(asActor(get(API).param("classId", classId.toString()).param("q", StudentCode.fromId(retry.id)), lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].studentCode").value(StudentCode.fromId(retry.id)))
                .andExpect(jsonPath("$.items[0].name").value(retry.fullName));
    }

    @Test
    void thePurposeOfUseIsOptionalButALostDeviceMustStillBeDescribed() throws Exception {
        User first = student("An", classId, "ACTIVE");
        User second = student("Bình", classId, "ACTIVE");
        var withoutPurpose = new LinkedHashMap<>(input(classId, List.of(first.id)));
        withoutPurpose.remove("description");
        submit(lecturer, withoutPurpose).andExpect(status().isOk()).andExpect(jsonPath("$.createdCount").value(1));
        var blank = new LinkedHashMap<>(input(classId, List.of(second.id)));
        blank.put("description", "   ");
        submit(lecturer, blank).andExpect(status().isOk());
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*) FROM equipment_requests WHERE class_id=? AND request_type='INITIAL' AND description IS NULL
                """, Integer.class, classId));

        // A lost device is reported through the same field, which stays required there.
        UUID asset = UUID.randomUUID(), loan = UUID.randomUUID();
        jdbc.update("INSERT INTO equipment_assets(id,code,name,status,equipment_group_id) VALUES (?,?,'Thiết bị đang mượn','ASSIGNED',?)",
                asset, asset.toString(), equipmentType);
        jdbc.update("INSERT INTO equipment_loans(id,asset_id,student_id,class_id,received_at,return_status) VALUES (?,?,?,?,?,'ACTIVE')",
                loan, asset, first.id, classId, OffsetDateTime.now().minusDays(1));
        var lost = new LinkedHashMap<String, Object>(Map.of("requestType", "LOST_REPLACEMENT", "classId", classId.toString(), "studentId", first.id,
                "previousLoanId", loan.toString(), "title", "Báo mất thiết bị", "neededOn", LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).toString()));
        mvc.perform(asActor(post(SCREENS + "AddEquipmentRequest"), lecturer).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(lost))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.description").exists());
        lost.put("description", "Mất trong giờ thực hành");
        mvc.perform(asActor(post(SCREENS + "AddEquipmentRequest"), lecturer).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(lost))).andExpect(status().isOk());
        assertEquals("Mất trong giờ thực hành", jdbc.queryForObject(
                "SELECT description FROM equipment_requests WHERE previous_loan_id=?", String.class, loan));
    }

    @Test
    void batchCreatesAnInitialRequestPerStudentAndHidesItFromTheRoster() throws Exception {
        User first = student("An", classId, "ACTIVE");
        User retry = student("Bình", classId, "ACTIVE");
        User single = student("Chi", classId, "ACTIVE");
        existingRequest(classId, retry, "INITIAL", "REJECTED");

        submit(lecturer, input(classId, List.of(first.id, retry.id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.createdCount").value(2));
        assertEquals(Set.of(single.id), studentIds(body(read(lecturer, classId))));
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*) FROM equipment_requests WHERE class_id=? AND requested_by=?
                AND status='NEW' AND request_type='INITIAL' AND quantity=1 AND title=? AND needed_on=? AND description=?
                AND equipment_group_id=?
                """, Integer.class, classId, lecturer.id, TITLE, neededOn, DESCRIPTION, equipmentType));
        assertEquals(Set.of(first.id, retry.id), new HashSet<>(jdbc.queryForList("""
                SELECT student_id FROM equipment_requests WHERE class_id=? AND status='NEW'
                """, Long.class, classId)));
        for (UUID requestId : jdbc.queryForList("""
                SELECT id FROM equipment_requests WHERE class_id=? AND status='NEW'
                """, UUID.class, classId)) {
            mvc.perform(asActor(get(SCREENS + "EquipmentRequestDetail_IT/" + requestId), it))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.record.requestType").value("INITIAL"))
                    .andExpect(jsonPath("$.record.quantity").value(1));
        }

        submit(lecturer, input(classId, List.of(first.id, retry.id))).andExpect(status().isConflict());
        submitSingle(first, "INITIAL").andExpect(status().isConflict());
        submitSingle(single, "INITIAL").andExpect(status().isOk());
        submit(lecturer, input(classId, List.of(single.id))).andExpect(status().isConflict());
        submitSingle(first, "REPLACEMENT").andExpect(status().isOk());
        assertTrue(studentIds(body(read(lecturer, classId))).isEmpty());
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM equipment_requests WHERE class_id=? AND status='NEW' AND request_type='INITIAL' AND quantity=1
                """, Integer.class, classId));
        assertEquals(2, jdbc.queryForObject("SELECT quantity FROM equipment_requests WHERE class_id=? AND student_id=? AND request_type='REPLACEMENT'",
                Integer.class, classId, first.id));
    }

    @Test
    void initialRequestsDoNotRequireAQuantityInThePayload() throws Exception {
        User batchStudent = student("An", classId, "ACTIVE");
        User singleStudent = student("Bình", classId, "ACTIVE");

        var batchInput = new LinkedHashMap<>(input(classId, List.of(batchStudent.id)));
        batchInput.remove("quantity");
        submit(lecturer, batchInput).andExpect(status().isOk()).andExpect(jsonPath("$.createdCount").value(1));

        var singleInput = new LinkedHashMap<>(batchInput);
        singleInput.remove("studentIds");
        singleInput.put("studentId", singleStudent.id);
        singleInput.put("requestType", "INITIAL");
        mvc.perform(asActor(post(SCREENS + "AddEquipmentRequest"), lecturer).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(singleInput))).andExpect(status().isOk());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM equipment_requests WHERE class_id=? AND quantity=1 AND request_type='INITIAL'",
                Integer.class, classId));
    }

    @Test
    void rejectingARequestRequiresAReasonAndShowsItToTheAssignedLecturer() throws Exception {
        User learner = student("An", classId, "ACTIVE");
        asset(equipmentType,"AVAILABLE");
        String requestId = body(submitSingle(learner, "INITIAL").andExpect(status().isOk())).path("id").asText();
        String itDetail = SCREENS + "EquipmentRequestDetail_IT/" + requestId;
        String lecturerDetail = SCREENS + "EquipmentRequestDetail_Lecturer/" + requestId;
        String reason = "Kho chưa có đủ bộ thực hành.";

        equipmentAction(it, itDetail, "reject", Map.of("version", 0))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.rejectionReason").exists());
        equipmentAction(it, itDetail, "reject", Map.of("version", 0, "rejectionReason", " \n\t "))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.rejectionReason").exists());
        equipmentAction(lecturer, itDetail, "reject", Map.of("version", 0, "rejectionReason", reason))
                .andExpect(status().isForbidden());
        mvc.perform(asActor(get(itDetail), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.record.status").value("NEW")).andExpect(jsonPath("$.record.version").value(0));

        equipmentAction(it, itDetail, "reject", Map.of("version", 0, "rejectionReason", "a".repeat(1001)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.rejectionReason").exists());
        equipmentAction(it, itDetail, "reject", Map.of("version", 0, "rejectionReason", "  " + reason + "  "))
                .andExpect(status().isOk());

        mvc.perform(asActor(get(itDetail), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.record.status").value("REJECTED"))
                .andExpect(jsonPath("$.record.version").value(1))
                .andExpect(jsonPath("$.record.rejectionReason").value(reason));
        mvc.perform(asActor(get(lecturerDetail), lecturer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.record.rejectionReason").value(reason));
        mvc.perform(asActor(get(lecturerDetail), otherLecturer)).andExpect(status().isNotFound());
    }

    @Test
    void eachRequestNeedsAnActiveEquipmentType() throws Exception {
        User learner = student("An", classId, "ACTIVE");
        var batch = new LinkedHashMap<>(input(classId, List.of(learner.id)));
        batch.remove("equipmentGroupId");
        submit(lecturer,batch).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.equipmentGroupId").exists());
        batch.put("equipmentGroupId",UUID.randomUUID().toString());
        submit(lecturer,batch).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.equipmentGroupId").exists());
        batch.put("equipmentGroupId",equipmentType.toString());
        jdbc.update("UPDATE m_equipment_group SET status='INACTIVE' WHERE id=?",equipmentType);
        submit(lecturer,batch).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.equipmentGroupId").exists());
        assertEquals(0,requestCount());
    }

    @Test
    void acceptanceReservesTheSelectedTypeAndShortageSuppliesTheReason() throws Exception {
        User first = student("An", classId, "ACTIVE");
        User second = student("Bình", classId, "ACTIVE");
        asset(equipmentType,"AVAILABLE");
        asset(equipmentType,"MAINTENANCE");
        asset(equipmentType("Bộ khác"),"AVAILABLE");
        UUID borrowed=asset(equipmentType,"AVAILABLE");
        jdbc.update("INSERT INTO equipment_loans(id,asset_id,student_id) VALUES (?,?,?)",UUID.randomUUID(),borrowed,first.id);

        String acceptedId=body(submitSingle(first,"REPLACEMENT").andExpect(status().isOk())).path("id").asText();
        assertEquals(2,jdbc.queryForObject("SELECT quantity FROM equipment_requests WHERE id=?",Integer.class,UUID.fromString(acceptedId)));
        String detail=SCREENS+"EquipmentRequestDetail_IT/"+acceptedId;
        mvc.perform(asActor(get(detail),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.related.inventory.available").value(1))
                .andExpect(jsonPath("$.related.inventory.required").value(2))
                .andExpect(jsonPath("$.related.inventory.canAccept").value(false));
        equipmentAction(it,detail,"prepare",Map.of("version",0)).andExpect(status().isConflict());
        asset(equipmentType,"AVAILABLE");
        equipmentAction(it,detail,"prepare",Map.of("version",0)).andExpect(status().isOk());
        mvc.perform(asActor(get(detail),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.record.status").value("PREPARING"))
                .andExpect(jsonPath("$.related.inventory").doesNotExist());
        equipmentAction(it,detail,"ready",Map.of("version",1)).andExpect(status().isForbidden());
        equipmentAction(it,detail,"reject",Map.of("version",1,"rejectionReason","Từ chối sau khi tiếp nhận"))
                .andExpect(status().isConflict());

        String pending=body(submitSingle(second,"INITIAL").andExpect(status().isOk())).path("id").asText();
        String pendingDetail=SCREENS+"EquipmentRequestDetail_IT/"+pending;
        mvc.perform(asActor(get(pendingDetail),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.related.inventory.available").value(0))
                .andExpect(jsonPath("$.related.inventory.automaticRejectionReason").value("Không đủ thiết bị để cấp"));
        equipmentAction(it,pendingDetail,"prepare",Map.of("version",0)).andExpect(status().isConflict());
        UUID restocked=asset(equipmentType,"AVAILABLE");
        equipmentAction(it,pendingDetail,"reject",Map.of("version",0,"automaticRejection",true))
                .andExpect(status().isConflict());
        jdbc.update("UPDATE equipment_assets SET status='MAINTENANCE' WHERE id=?",restocked);
        equipmentAction(it,pendingDetail,"reject",Map.of("version",0,"automaticRejection",true)).andExpect(status().isOk());
        mvc.perform(asActor(get(SCREENS+"EquipmentRequestDetail_Lecturer/"+pending),lecturer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.record.rejectionReason").value("Không đủ thiết bị để cấp"));
    }

    @Test
    void inventoryCardsCountFreeStockHeldStockAndHandedOverDevices() throws Exception {
        User learner=student("An",classId,"ACTIVE");
        UUID ready=asset(equipmentType,"AVAILABLE");
        asset(equipmentType,"AVAILABLE");
        asset(equipmentType,"AVAILABLE");
        asset(equipmentType("Bộ khác"),"AVAILABLE");
        UUID delivered=asset(equipmentType,"ASSIGNED");
        asset(equipmentType,"MAINTENANCE");
        asset(equipmentType,"RETIRED");
        UUID accepted=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO equipment_requests(id,requested_by,class_id,title,quantity,status,student_id,equipment_group_id)
                VALUES (?,?,?,'Yêu cầu đã tiếp nhận',2,'PREPARING',?,?),
                       (?,?,?,'Yêu cầu chưa tiếp nhận',10,'NEW',?,?)
                """,accepted,lecturer.id,classId,learner.id,equipmentType,
                UUID.randomUUID(),lecturer.id,classId,learner.id,equipmentType);
        jdbc.update("INSERT INTO equipment_loans(id,asset_id,student_id,request_id) VALUES (?,?,?,?)",
                UUID.randomUUID(),delivered,learner.id,accepted);

        String path=SCREENS+"ListAsset";
        mvc.perform(asActor(get(path),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stats[*].label",contains("Tổng số lượng","Sẵn sàng bàn giao","Pending","Đã bàn giao")))
                .andExpect(jsonPath("$.stats[*].value",contains(6,3,2,1)));
        mvc.perform(asActor(get(path).param("status","AVAILABLE"),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stats[*].value",contains(4,3,1,0)));
        mvc.perform(asActor(get(path).param("q",ready.toString()),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stats[*].value",contains(1,1,0,0)));
        mvc.perform(asActor(get(path).param("status","RETIRED"),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stats[*].value",contains(1,0,0,0)));
        mvc.perform(asActor(get(path).param("q","không tìm thấy"),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stats[*].value",contains(0,0,0,0)));

        jdbc.update("UPDATE equipment_requests SET quantity=10 WHERE id=?",accepted);
        mvc.perform(asActor(get(path),it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.stats[*].value",contains(6,1,4,1)));
    }

    @Test
    void requestListsShowCreationTimeAndSortNewestFirstBeforePagination() throws Exception {
        User learner = student("An", classId, "ACTIVE");
        OffsetDateTime first = OffsetDateTime.parse("2026-11-25T08:30:00Z");
        long idPrefix = UUID.randomUUID().getMostSignificantBits();
        for (int i = 1; i <= 27; i++) {
            jdbc.update("""
                    INSERT INTO equipment_requests(id,requested_by,class_id,title,quantity,status,student_id,created_at)
                    VALUES (?,?,?,'Cấp thiết bị',1,?,?,?)
                    """, new UUID(idPrefix, i), lecturer.id, classId, i % 2 == 0 ? "REJECTED" : "NEW", learner.id,
                    first.plusMinutes(i == 26 ? 27 : i));
        }
        String newest = new UUID(idPrefix, 26).toString();
        String itList = SCREENS + "ListEquipmentRequest_IT";
        mvc.perform(asActor(get(itList), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(25))
                .andExpect(jsonPath("$.items[0].id").value(newest))
                .andExpect(jsonPath("$.items[0].createdAt").value(first.plusMinutes(27).toInstant().toString()))
                .andExpect(jsonPath("$.items[1].id").value(new UUID(idPrefix, 27).toString()));
        mvc.perform(asActor(get(itList).param("page", "1"), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(new UUID(idPrefix, 2).toString()));
        mvc.perform(asActor(get(itList).param("status", "REJECTED"), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(newest))
                .andExpect(jsonPath("$.items[1].id").value(new UUID(idPrefix, 24).toString()));
        mvc.perform(asActor(get(SCREENS + "ListEquipmentRequest"), lecturer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(newest));
    }

    @Test
    void equipmentFoldersGroupLearnersByClassAndKeepUnassignedHistoryVisible() throws Exception {
        User first = student("An trong lớp", classId, "ACTIVE");
        User second = student("Bình trong lớp", classId, "ACTIVE");
        User other = student("Chi lớp khác", otherClassId, "ACTIVE");
        UUID firstRequest = folderRequest(classId, first, equipmentType, "NEW", "Yêu cầu cho An");
        folderRequest(classId, second, equipmentType, "PREPARING", "Yêu cầu cho Bình");
        folderRequest(classId, second, equipmentType, "READY", "Yêu cầu đã chuẩn bị");
        folderRequest(classId, second, equipmentType, "DELIVERED", "Yêu cầu đã bàn giao");
        folderRequest(classId, second, equipmentType, "REJECTED", "Yêu cầu đã từ chối");
        folderRequest(otherClassId, other, equipmentType, "NEW", "Yêu cầu lớp khác");
        UUID legacy = folderRequest(null, first, null, "NEW", "Yêu cầu chưa có lớp");

        mvc.perform(asActor(get(FOLDERS), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
        mvc.perform(asActor(get(FOLDERS).param("q", classId.toString()), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(classId.toString()))
                .andExpect(jsonPath("$.items[0].classCode").value(classId.toString()))
                .andExpect(jsonPath("$.items[0].className").value("Lớp thực hành"))
                .andExpect(jsonPath("$.items[0].total").value(5))
                .andExpect(jsonPath("$.items[0].pending").value(1))
                .andExpect(jsonPath("$.items[0].accepted").value(2))
                .andExpect(jsonPath("$.items[0].delivered").value(1))
                .andExpect(jsonPath("$.items[0].rejected").value(1));
        mvc.perform(asActor(get(FOLDERS + "/" + classId).param("q", first.fullName), it))
                .andExpect(status().isOk()).andExpect(jsonPath("$.folder.id").value(classId.toString()))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(firstRequest.toString()))
                .andExpect(jsonPath("$.items[0].studentName").value(first.fullName))
                .andExpect(jsonPath("$.items[0].studentId").value(first.id));
        mvc.perform(asActor(get(FOLDERS + "/" + classId).param("status", "ACCEPTED"), it))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2));
        mvc.perform(asActor(get(FOLDERS + "/" + classId + "/learners").param("stage", "ALL").param("q", "Yêu cầu đã chuẩn bị"), it))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].studentId").value(second.id))
                .andExpect(jsonPath("$.items[0].studentCode").value(StudentCode.fromId(second.id)))
                .andExpect(jsonPath("$.items[0].requests.length()").value(3));
        mvc.perform(asActor(get(FOLDERS + "/unassigned"), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.folder.id").value("unassigned"))
                .andExpect(jsonPath("$.items[0].id").value(legacy.toString()))
                .andExpect(jsonPath("$.inventory.canAccept").value(false));
        acceptFolder(it, "unassigned", 1).andExpect(status().isConflict());
        mvc.perform(asActor(get(FOLDERS + "/" + UUID.randomUUID()), it)).andExpect(status().isNotFound());
        mvc.perform(asActor(get(FOLDERS), lecturer)).andExpect(status().isForbidden());
        mvc.perform(asActor(get(FOLDERS + "/" + classId), lecturer)).andExpect(status().isForbidden());
        mvc.perform(asActor(get(FOLDERS + "/" + classId + "/learners"), lecturer)).andExpect(status().isForbidden());
        acceptFolder(lecturer, classId.toString(), 1, folderToken(classId.toString())).andExpect(status().isForbidden());
    }

    @Test
    void classIntakeOnlyAcceptsInitialRequestsAndOtherTypesJoinTheSeparateHandoverDashboard() throws Exception {
        User first = student("An", classId, "ACTIVE");
        User second = student("Bình", classId, "ACTIVE");
        User third = student("Chi", otherClassId, "ACTIVE");
        UUID initial = folderRequest(classId, first, equipmentType, "NEW", "Cấp đầu theo lớp");
        UUID supplement = folderRequest(classId, first, equipmentType, "NEW", "Bổ sung theo yêu cầu riêng");
        UUID replacement = folderRequest(classId, second, equipmentType("Thiết bị đổi"), "READY", "Đổi thiết bị hỏng");
        UUID otherOnly = folderRequest(otherClassId, third, equipmentType, "NEW", "Yêu cầu cũ");
        jdbc.update("UPDATE equipment_requests SET request_type='SUPPLEMENT' WHERE id=?", supplement);
        jdbc.update("UPDATE equipment_requests SET request_type='DAMAGED_EXCHANGE' WHERE id=?", replacement);
        jdbc.update("UPDATE equipment_requests SET request_type=NULL WHERE id=?", otherOnly);
        asset(equipmentType, "AVAILABLE");

        String folder = FOLDERS + "/" + classId;
        mvc.perform(asActor(get(FOLDERS), it)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(asActor(get(folder), it)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(initial.toString()))
                .andExpect(jsonPath("$.inventory.pendingCount").value(1));
        acceptFolder(it, classId.toString(), 1).andExpect(status().isOk()).andExpect(jsonPath("$.acceptedCount").value(1));
        assertEquals("NEW", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, supplement));

        mvc.perform(asActor(get(FOLDERS + "/other-requests"), it)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3));
        mvc.perform(asActor(get(FOLDERS + "/other-requests").param("type", "SUPPLEMENT").param("status", "NEW"), it))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(supplement.toString()));
        mvc.perform(asActor(get(FOLDERS + "/other-requests").param("type", "LEGACY"), it))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(otherOnly.toString()));
        mvc.perform(asActor(get(FOLDERS + "/other-requests").param("type", "INITIAL"), it)).andExpect(status().isBadRequest());
        mvc.perform(asActor(get(FOLDERS + "/handover-folders"), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(classId.toString()))
                .andExpect(jsonPath("$.items[0].accepted").value(2));
        mvc.perform(asActor(get(folder + "/learners").param("stage", "HANDOVER"), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.folder.pending").value(0));
        mvc.perform(asActor(get(FOLDERS + "/other-requests"), lecturer)).andExpect(status().isForbidden());
        mvc.perform(asActor(get(FOLDERS + "/handover-folders"), lecturer)).andExpect(status().isForbidden());
    }

    @Test
    void bulkHandoverDocumentsLeaveTheEquipmentDetailsBlankAndReuseTheirAnnualNumbers() throws Exception {
        User first = student("Nguyễn Văn An", classId, "ACTIVE");
        User second = student("Trần Thị Bình", classId, "ACTIVE");
        activateContract(first);
        activateContract(second);
        String firstContract = jdbc.queryForObject("SELECT code FROM training_contracts WHERE class_id=? AND student_id=?", String.class, classId, first.id);
        String secondContract = jdbc.queryForObject("SELECT code FROM training_contracts WHERE class_id=? AND student_id=?", String.class, classId, second.id);
        jdbc.update("INSERT INTO training_contracts(id,code,student_id,class_id,status) VALUES (?,'HD-OTHER-CLASS',?,?,'ACTIVE')",
                UUID.randomUUID(), first.id, otherClassId);
        jdbc.update("INSERT INTO student_profiles(user_id,identity_number,address) VALUES (?,'012345678901','Địa chỉ học viên An')", first.id);
        jdbc.update("UPDATE training_contracts SET applicant_phone=?,template_data=? WHERE code=?", "0912345678",
                json.writeValueAsString(Map.of("studentIdentityNumber", "001200000008", "studentAddress", "Địa chỉ trên hợp đồng của Bình")), secondContract);
        jdbc.update("UPDATE training_classes SET ends_on=DATE '2027-03-30' WHERE id=?", classId);
        for (String end : List.of("2027-03-17T17:00:00Z", "2027-03-03T10:00:00Z")) {
            OffsetDateTime sessionEnd = OffsetDateTime.parse(end);
            jdbc.update("INSERT INTO training_sessions(id,class_id,title,starts_at,ends_at) VALUES (?,?, 'Thực hành',?,?)",
                    UUID.randomUUID(), classId, sessionEnd.minusHours(1), sessionEnd);
        }
        UUID handover = folderRequest(classId, first, equipmentType, "DELIVERED", "Đã giao cho An");
        UUID pending = folderRequest(classId, second, equipmentType, "PREPARING", "Chuẩn bị cho Bình");
        jdbc.update("UPDATE equipment_requests SET description='Nội dung chỉ dùng để kiểm thử' WHERE id=?", pending);
        UUID device = asset(equipmentType, "ASSIGNED");
        jdbc.update("UPDATE equipment_assets SET code='BK-001',serial_number='SN-001',accessories='Dây nguồn',recorded_value=1500000 WHERE id=?", device);
        jdbc.update("""
                INSERT INTO equipment_loans(id,request_id,asset_id,student_id,class_id,contract_id,handed_over_by,received_at)
                VALUES (?,?,?,?,?,?,?,?)
                """, UUID.randomUUID(), handover, device, first.id, classId, UUID.fromString(firstContract), it.id,
                OffsetDateTime.parse("2027-03-01T09:00:00+07:00"));
        String export = FOLDERS + "/" + classId + "/handover-documents";
        mvc.perform(asActor(post(export), it)).andExpect(status().isForbidden());
        mvc.perform(asActor(post(export).with(csrf()), lecturer)).andExpect(status().isForbidden());
        int year = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).getYear();
        String prefix = String.format(Locale.ROOT, "%02d", year % 100);
        User historical = student("Học viên năm trước", otherClassId, "ACTIVE");
        UUID oldRequest = folderRequest(otherClassId, historical, equipmentType, "PREPARING", "Biên bản của năm trước");
        jdbc.update("INSERT INTO equipment_handover_document_counters(issued_year,last_number) VALUES (?,4)", year - 1);
        jdbc.update("UPDATE equipment_requests SET handover_document_year=?,handover_document_number=4 WHERE id=?", year - 1, oldRequest);
        String individual = FOLDERS + "/requests/" + handover + "/handover-document";
        mvc.perform(asActor(post(individual), it)).andExpect(status().isForbidden());
        mvc.perform(asActor(post(individual).with(csrf()), lecturer)).andExpect(status().isForbidden());
        UUID notAccepted = folderRequest(classId, first, equipmentType, "NEW", "Chưa tiếp nhận");
        mvc.perform(asActor(post(FOLDERS + "/requests/" + notAccepted + "/handover-document").with(csrf()), it))
                .andExpect(status().isConflict());
        assertNull(jdbc.queryForObject("SELECT handover_document_number FROM equipment_requests WHERE id=?", Integer.class, notAccepted));
        mvc.perform(asActor(post(individual).with(csrf()), it)).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"bien-ban-" + StudentCode.fromId(first.id) + "-" + prefix + "0001.docx\""));
        byte[] archive = mvc.perform(asActor(post(export).param("stage", "ALL").with(csrf()), it))
                .andExpect(status().isOk()).andExpect(content().contentType("application/zip"))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse().getContentAsByteArray();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            var deliveredEntry = zip.getNextEntry();
            assertEquals("bien-ban-" + StudentCode.fromId(first.id) + "-" + prefix + "0001.docx", deliveredEntry.getName());
            try (var word = new XWPFDocument(new ByteArrayInputStream(zip.readAllBytes()))) {
                String text = String.join("\n", word.getParagraphs().stream().map(p -> p.getText()).toList());
                for (String expected : List.of(first.fullName, StudentCode.fromId(first.id), firstContract, "46A Phố Vọng, Hà Nội",
                        "Hạn hoàn trả: 18/03/2027", "012345678901", "Số: " + prefix + "0001/BBBG-BK"))
                    assertTrue(text.contains(expected), expected);
                for (String omitted : List.of("HD-OTHER-CLASS", "${", "HOÀN TRẢ THIẾT BỊ", "ĐỐI SOÁT TIỀN CỌC", it.fullName,
                        lecturer.fullName, "01/03/2027")) assertFalse(text.contains(omitted), omitted);
                assertEquals(2, word.getTables().size());
                assertTrue(word.getTables().get(0).getRows().stream().skip(1)
                        .flatMap(row -> row.getTableCells().stream().skip(1)).allMatch(cell -> cell.getText().isBlank()));
            }
            var pendingEntry = zip.getNextEntry();
            assertEquals("bien-ban-" + StudentCode.fromId(second.id) + "-" + prefix + "0002.docx", pendingEntry.getName());
            try (var word = new XWPFDocument(new ByteArrayInputStream(zip.readAllBytes()))) {
                String text = String.join("\n", word.getParagraphs().stream().map(p -> p.getText()).toList());
                assertTrue(text.contains(second.fullName));assertTrue(text.contains(secondContract));
                assertTrue(text.contains("Địa chỉ trên hợp đồng của Bình"));assertTrue(text.contains("001200000008"));assertTrue(text.contains("0912345678"));
                assertFalse(text.contains("Nội dung chỉ dùng để kiểm thử"));
                assertEquals("", word.getTables().get(0).getRow(1).getCell(2).getText());
            }
            assertNull(zip.getNextEntry());
        }
        mvc.perform(asActor(post(export).param("q", "không có yêu cầu").with(csrf()), it)).andExpect(status().isConflict());
        byte[] reprint = mvc.perform(asActor(post(export).with(csrf()), it)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(reprint))) {
            assertEquals("bien-ban-" + StudentCode.fromId(second.id) + "-" + prefix + "0002.docx", zip.getNextEntry().getName());
            assertNull(zip.getNextEntry());
        }
        assertEquals(1, jdbc.queryForObject("SELECT handover_document_number FROM equipment_requests WHERE id=?", Integer.class, handover));
        assertEquals("PREPARING", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, pending));

        User other = student("Chi", otherClassId, "ACTIVE");
        String otherContract = "HD-CAP-LAI";
        jdbc.update("INSERT INTO training_contracts(id,code,student_id,class_id,status) VALUES (?,?,?,?,'ACTIVE')",
                UUID.randomUUID(), otherContract, other.id, otherClassId);
        UUID next = folderRequest(otherClassId, other, equipmentType, "PREPARING", "Yêu cầu lớp khác");
        jdbc.update("UPDATE equipment_requests SET request_type='SUPPLEMENT' WHERE id=?", next);
        String nextFilename = "bien-ban-" + StudentCode.fromId(other.id) + "-" + prefix + "0003.docx";
        byte[] wordBytes = mvc.perform(asActor(post(FOLDERS + "/requests/" + next + "/handover-document").with(csrf()), it))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"" + nextFilename + "\""))
                .andReturn().getResponse().getContentAsByteArray();
        try (var word = new XWPFDocument(new ByteArrayInputStream(wordBytes))) {
            String text = String.join("\n", word.getParagraphs().stream().map(p -> p.getText()).toList());
            for (String expected : List.of(other.fullName, StudentCode.fromId(other.id), otherContract, "Số: " + prefix + "0003/BBBG-BK"))
                assertTrue(text.contains(expected), expected);
            assertFalse(text.contains(first.fullName));
        }
        byte[] otherFolder = mvc.perform(asActor(post(FOLDERS + "/" + otherClassId + "/handover-documents").with(csrf()), it))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(otherFolder))) {
            assertEquals(nextFilename, zip.getNextEntry().getName());
            assertEquals("bien-ban-" + StudentCode.fromId(historical.id) + "-" + String.format(Locale.ROOT, "%02d0004", (year - 1) % 100) + ".docx",
                    zip.getNextEntry().getName());
            assertNull(zip.getNextEntry());
        }
        assertEquals(3, jdbc.queryForObject("SELECT handover_document_number FROM equipment_requests WHERE id=?", Integer.class, next));
        assertEquals(3, jdbc.queryForObject("SELECT last_number FROM equipment_handover_document_counters WHERE issued_year=?", Integer.class, year));
    }

    @Test
    void folderAcceptanceChecksTheCombinedStockAndLeavesHandoverPerLearner() throws Exception {
        User first = student("An", classId, "ACTIVE");
        User second = student("Bình", classId, "ACTIVE");
        User third = student("Chi", classId, "ACTIVE");
        User other = student("Duy", otherClassId, "ACTIVE");
        UUID otherType = equipmentType("Bộ thiết bị khác");
        UUID firstRequest = folderRequest(classId, first, equipmentType, "NEW", "Yêu cầu 1");
        UUID secondRequest = folderRequest(classId, second, equipmentType, "NEW", "Yêu cầu 2");
        UUID thirdRequest = folderRequest(classId, third, otherType, "NEW", "Yêu cầu 3");
        UUID rejected = folderRequest(classId, first, equipmentType, "REJECTED", "Yêu cầu cũ");
        folderRequest(otherClassId, other, equipmentType, "NEW", "Yêu cầu lớp khác");
        UUID firstAsset = asset(equipmentType, "AVAILABLE");
        asset(otherType, "AVAILABLE");

        String folder = FOLDERS + "/" + classId;
        mvc.perform(asActor(get(folder), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.folder.pending").value(3))
                .andExpect(jsonPath("$.inventory.canAccept").value(false))
                .andExpect(jsonPath("$.inventory.shortages.length()").value(1))
                .andExpect(jsonPath("$.inventory.shortages[0].name").value("Bộ dụng cụ"))
                .andExpect(jsonPath("$.inventory.shortages[0].required").value(2))
                .andExpect(jsonPath("$.inventory.shortages[0].available").value(1));
        acceptFolder(it, classId.toString(), 3).andExpect(status().isConflict());
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM equipment_requests WHERE class_id=? AND status='NEW' AND version=0",
                Integer.class, classId));

        UUID secondAsset = asset(equipmentType, "AVAILABLE");
        mvc.perform(asActor(get(folder), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.inventory.canAccept").value(true));
        acceptFolder(it, classId.toString(), 2).andExpect(status().isConflict());
        acceptFolder(it, classId.toString(), 3).andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(3));
        acceptFolder(it, classId.toString(), 3).andExpect(status().isConflict());
        assertEquals("REJECTED", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, rejected));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM equipment_loans", Integer.class));
        mvc.perform(asActor(get(FOLDERS + "/" + otherClassId), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.folder.pending").value(1))
                .andExpect(jsonPath("$.inventory.canAccept").value(false));
        for (var entry : Map.of(firstRequest, first, secondRequest, second, thirdRequest, third).entrySet()) {
            mvc.perform(asActor(get(SCREENS + "AssetHandover/" + entry.getKey()), it)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.record.studentId").value(entry.getValue().id))
                    .andExpect(jsonPath("$.record.status").value("PREPARING"))
                    .andExpect(jsonPath("$.record.version").value(1))
                    .andExpect(jsonPath("$.related.handover.remainingQuantity").value(1));
        }
        activateContract(first);
        activateContract(second);
        String firstReceipt = handover(firstRequest, first, firstAsset, 1);
        // The handover form no longer asks for a signed receipt file.
        assertNull(jdbc.queryForObject("SELECT receipt_evidence FROM equipment_loans WHERE id=?", String.class, UUID.fromString(firstReceipt)));
        mvc.perform(asActor(get(folder + "/learners").param("stage", "DELIVERED"), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].studentId").value(first.id))
                .andExpect(jsonPath("$.items[0].requests[0].deliveredQuantity").value(1))
                .andExpect(jsonPath("$.items[0].requests[0].receiptId").value(firstReceipt));
        mvc.perform(asActor(get(folder + "/learners").param("stage", "HANDOVER"), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        assertEquals("PREPARING", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, secondRequest));
        String secondReceipt = handover(secondRequest, second, secondAsset, 1);
        mvc.perform(asActor(get(SCREENS + "AssetHandover_Receipt/" + secondReceipt), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.record.studentId").value(second.id))
                .andExpect(jsonPath("$.record.classId").value(classId.toString()))
                .andExpect(jsonPath("$.record.assetId").value(secondAsset.toString()));
        assertEquals("PREPARING", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, thirdRequest));
    }

    @Test
    void supportAcceptsOnlyTheSelectedRequestsOfAFolderWithinTheStockForThem() throws Exception {
        User first = student("An", classId, "ACTIVE");
        User second = student("Bình", classId, "ACTIVE");
        User third = student("Chi", classId, "ACTIVE");
        User other = student("Duy", otherClassId, "ACTIVE");
        UUID firstRequest = folderRequest(classId, first, equipmentType, "NEW", "Yêu cầu 1");
        UUID secondRequest = folderRequest(classId, second, equipmentType, "NEW", "Yêu cầu 2");
        UUID thirdRequest = folderRequest(classId, third, equipmentType, "NEW", "Yêu cầu 3");
        UUID foreign = folderRequest(otherClassId, other, equipmentType, "NEW", "Yêu cầu lớp khác");
        asset(equipmentType, "AVAILABLE");
        asset(equipmentType, "AVAILABLE");

        // The whole folder needs 3 devices but the stock has 2: a selection of 2 can still be accepted.
        mvc.perform(asActor(get(FOLDERS + "/" + classId), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.inventory.canAccept").value(false))
                .andExpect(jsonPath("$.inventory.stock[0].required").value(3))
                .andExpect(jsonPath("$.inventory.stock[0].available").value(2));
        acceptSelected(it, classId, firstRequest, secondRequest, thirdRequest).andExpect(status().isConflict());
        acceptSelected(it, classId, firstRequest, foreign).andExpect(status().isConflict());
        acceptSelected(lecturer, classId, firstRequest).andExpect(status().isForbidden());
        acceptSelected(it, classId).andExpect(status().isBadRequest());
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM equipment_requests WHERE status='NEW'", Integer.class));

        acceptSelected(it, classId, firstRequest, thirdRequest).andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(2))
                .andExpect(jsonPath("$.notice").value("Đã tiếp nhận 2 yêu cầu đã chọn."));
        for (UUID accepted : List.of(firstRequest, thirdRequest))
            assertEquals("PREPARING", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, accepted));
        assertEquals("NEW", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, secondRequest));
        assertEquals("NEW", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, foreign));
        // An already accepted request cannot be accepted twice.
        acceptSelected(it, classId, firstRequest).andExpect(status().isConflict());
        mvc.perform(asActor(get(FOLDERS + "/" + classId), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.folder.pending").value(1))
                .andExpect(jsonPath("$.inventory.stock[0].available").value(0));
    }

    private ResultActions acceptSelected(User actor, UUID folder, UUID... requests) throws Exception {
        var selected = new ArrayList<Map<String, Object>>();
        for (UUID request : requests)
            selected.add(Map.of("id", request.toString(), "version",
                    jdbc.queryForObject("SELECT version FROM equipment_requests WHERE id=?", Long.class, request)));
        return mvc.perform(asActor(post(FOLDERS + "/" + folder + "/accept-requests"), actor).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("requests", selected))));
    }

    @Test
    void folderAcceptanceRejectsAChangedSelectionEvenWhenPendingCountIsUnchanged() throws Exception {
        User first = student("An", classId, "ACTIVE");
        User second = student("Bình", classId, "ACTIVE");
        UUID firstRequest = folderRequest(classId, first, equipmentType, "NEW", "Yêu cầu trước khi xác nhận");
        asset(equipmentType, "AVAILABLE");
        String token = folderToken(classId.toString());
        equipmentAction(it, SCREENS + "EquipmentRequestDetail_IT/" + firstRequest, "reject",
                Map.of("version", 0, "rejectionReason", "Giảng viên gửi yêu cầu thay thế")).andExpect(status().isOk());
        UUID replacement = folderRequest(classId, second, equipmentType, "NEW", "Yêu cầu thay thế");

        acceptFolder(it, classId.toString(), 1, token).andExpect(status().isConflict());
        assertEquals("NEW", jdbc.queryForObject("SELECT status FROM equipment_requests WHERE id=?", String.class, replacement));
        acceptFolder(it, classId.toString(), 1).andExpect(status().isOk());
    }

    @Test
    void pendingRowsWithoutATypeCanBeRejectedBeforeReceivingTheRestOfTheFolder() throws Exception {
        User learner = student("An", classId, "ACTIVE");
        UUID legacy = folderRequest(classId, learner, null, "NEW", "Yêu cầu chưa chọn loại");
        folderRequest(classId, learner, equipmentType, "NEW", "Yêu cầu đã chọn loại");
        asset(equipmentType, "AVAILABLE");
        mvc.perform(asActor(get(FOLDERS + "/" + classId), it)).andExpect(status().isOk())
                .andExpect(jsonPath("$.inventory.canAccept").value(false))
                .andExpect(jsonPath("$.inventory.missingTypeCount").value(1));
        acceptFolder(it, classId.toString(), 2).andExpect(status().isConflict());
        equipmentAction(it, SCREENS + "EquipmentRequestDetail_IT/" + legacy, "reject",
                Map.of("version", 0, "rejectionReason", "Cần chọn loại thiết bị")).andExpect(status().isOk());
        acceptFolder(it, classId.toString(), 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1));
    }

    @Test
    void initialRequestsRequireTomorrowOrLaterInTheTrainingCentersTimeZone() throws Exception {
        User batchStudent = student("An", classId, "ACTIVE");
        User singleStudent = student("Bình", classId, "ACTIVE");
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        var batchInput = new LinkedHashMap<>(input(classId, List.of(batchStudent.id)));

        for (LocalDate invalidDate : List.of(today.minusDays(1), today)) {
            batchInput.put("neededOn", invalidDate.toString());
            submit(lecturer, batchInput).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.neededOn").exists());
            submitSingle(singleStudent, "INITIAL", invalidDate).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fields.neededOn").exists());
        }
        assertEquals(0, requestCount());

        LocalDate tomorrow = today.plusDays(1);
        batchInput.put("neededOn", tomorrow.toString());
        submit(lecturer, batchInput).andExpect(status().isOk());
        submitSingle(singleStudent, "INITIAL", tomorrow).andExpect(status().isOk());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM equipment_requests WHERE class_id=? AND needed_on=?",
                Integer.class, classId, tomorrow));
        submitSingle(singleStudent, "REPLACEMENT", today).andExpect(status().isOk());
    }

    @Test
    void rejectsInvalidOrOutOfScopeBatchesWithoutCreatingAnyRequests() throws Exception {
        User eligible = student("An", classId, "ACTIVE");
        User taken = student("Bình", classId, "ACTIVE");
        User otherStudent = student("Chi", otherClassId, "ACTIVE");
        existingRequest(classId, taken, "INITIAL", "NEW");
        assertEquals(1, requestCount());

        submit(lecturer, input(classId, List.of(eligible.id, taken.id))).andExpect(status().isConflict());
        submit(lecturer, input(classId, List.of(eligible.id, otherStudent.id))).andExpect(status().isConflict());
        submit(lecturer, input(classId, List.of(eligible.id, eligible.id))).andExpect(status().isBadRequest());
        submit(lecturer, input(classId, List.of())).andExpect(status().isBadRequest());
        submit(lecturer, input(classId, LongStream.rangeClosed(1, 51).boxed().toList())).andExpect(status().isBadRequest());

        mvc.perform(asActor(get(API).param("classId", otherClassId.toString()), lecturer)).andExpect(status().isNotFound());
        submit(lecturer, input(otherClassId, List.of(otherStudent.id))).andExpect(status().isNotFound());
        mvc.perform(asActor(get(API), it)).andExpect(status().isForbidden());
        submit(it, input(classId, List.of(eligible.id))).andExpect(status().isForbidden());

        jdbc.update("DELETE FROM role_function WHERE role_id=? AND function_code='AddEquipmentRequest'", lecturer.getRoleId());
        mvc.perform(asActor(get(API), lecturer)).andExpect(status().isForbidden());
        submit(lecturer, input(classId, List.of(eligible.id))).andExpect(status().isForbidden());
        assertEquals(1, requestCount());
    }

    private User actor(String role, String name) {
        var account = new User();
        account.email = UUID.randomUUID() + "@equipment-initial.test";
        account.fullName = name;
        account.passwordHash = "test-only";
        account.role = roles.findByCode(role).orElseThrow();
        return users.saveAndFlush(account);
    }

    private UUID classroom(User teacher, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO training_classes(id,code,name,lecturer_id,status,course_id) VALUES (?,?,?,?,?,?)",
                id, id.toString(), "Lớp thực hành", teacher.id, status, FixedCourseCatalog.IDS.get(0));
        return id;
    }

    private User student(String name, UUID classroom, String status) {
        User student = actor("STUDENT", name);
        jdbc.update("INSERT INTO training_enrollments(id,class_id,student_id,status) VALUES (?,?,?,?)",
                UUID.randomUUID(), classroom, student.id, status);
        return student;
    }

    private void existingRequest(UUID classroom, User student, String type, String status) {
        jdbc.update("""
                INSERT INTO equipment_requests(id,requested_by,class_id,title,quantity,status,student_id,request_type)
                VALUES (?,?,?,'Yêu cầu cũ',1,?,?,?)
                """, UUID.randomUUID(), lecturer.id, classroom, status, student.id, type);
    }

    private UUID folderRequest(UUID classroom, User learner, UUID group, String status, String title) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO equipment_requests(id,requested_by,class_id,title,quantity,status,student_id,equipment_group_id,request_type)
                VALUES (?,?,?,?,1,?,?,?,'INITIAL')
                """, id, lecturer.id, classroom, title, status, learner.id, group);
        return id;
    }

    private ResultActions acceptFolder(User actor, String folder, int pendingCount) throws Exception {
        return acceptFolder(actor, folder, pendingCount, folderToken(folder));
    }

    private String folderToken(String folder) throws Exception {
        return body(mvc.perform(asActor(get(FOLDERS + "/" + folder), it)).andExpect(status().isOk()))
                .path("inventory").path("pendingToken").asText();
    }

    private ResultActions acceptFolder(User actor, String folder, int pendingCount, String token) throws Exception {
        return mvc.perform(asActor(post(FOLDERS + "/" + folder + "/accept"), actor).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("pendingCount", pendingCount, "pendingToken", token))));
    }

    private void activateContract(User learner) {
        UUID contract = UUID.randomUUID();
        jdbc.update("INSERT INTO training_contracts(id,code,student_id,class_id,course_id,status) VALUES (?,?,?,?,?,'ACTIVE')",
                contract, contract.toString(), learner.id, classId, FixedCourseCatalog.IDS.get(0));
        jdbc.update("UPDATE training_enrollments SET contract_id=? WHERE class_id=? AND student_id=?", contract, classId, learner.id);
    }

    private String handover(UUID requestId, User learner, UUID asset, int version) throws Exception {
        OffsetDateTime now = OffsetDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        var input = Map.of("version", version, "assets", List.of(Map.of("id", asset)), "equipmentChecked", true,
                "studentChecked", true, "signedBy", learner.fullName,
                "receivedAt", now.toString(), "returnDueAt", now.plusDays(1).toString());
        return body(mvc.perform(asActor(post(SCREENS + "AssetHandover/" + requestId), it).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(input))).andExpect(status().isOk())).path("id").asText();
    }

    private UUID equipmentType(String name) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO m_equipment_group(id,code,name,name_key) VALUES (?,?,?,LOWER(?))",id,id.toString(),name,name);
        return id;
    }

    private UUID asset(UUID type,String status) {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO equipment_assets(id,code,name,status,equipment_group_id) VALUES (?,?,'Thiết bị thử',?,?)",
                id,id.toString(),status,type);
        return id;
    }

    private void returnedEquipment(User student, UUID classroom) {
        UUID asset = UUID.randomUUID();
        jdbc.update("INSERT INTO equipment_assets(id,code,name,status) VALUES (?,?,'Thiết bị đã trả','AVAILABLE')",
                asset, asset.toString());
        jdbc.update("""
                INSERT INTO equipment_loans(id,asset_id,student_id,class_id,received_at,returned_at,return_status)
                VALUES (?,?,?,?,?,?,'RETURNED')
                """, UUID.randomUUID(), asset, student.id, classroom, OffsetDateTime.now().minusDays(2), OffsetDateTime.now().minusDays(1));
    }

    private ResultActions read(User actor, UUID classroom) throws Exception {
        var request = get(API);
        if (classroom != null) request.param("classId", classroom.toString());
        return mvc.perform(asActor(request, actor)).andExpect(status().isOk());
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private Set<Long> studentIds(JsonNode data) {
        Set<Long> ids = new HashSet<>();
        data.path("items").forEach(item -> ids.add(item.path("id").asLong()));
        return ids;
    }

    private Map<String, Object> input(UUID classroom, List<Long> students) {
        return Map.of("classId", classroom.toString(), "studentIds", students, "title", TITLE,
                "quantity", 2, "neededOn", neededOn.toString(), "description", DESCRIPTION, "equipmentGroupId", equipmentType.toString());
    }

    private ResultActions submit(User actor, Map<String, Object> input) throws Exception {
        return mvc.perform(asActor(post(API), actor).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(input)));
    }

    private ResultActions equipmentAction(User actor, String detail, String action, Map<String, Object> input) throws Exception {
        return mvc.perform(asActor(post(detail + "/actions/" + action), actor).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(input)));
    }

    private ResultActions submitSingle(User student, String type) throws Exception {
        return submitSingle(student, type, neededOn);
    }

    private ResultActions submitSingle(User student, String type, LocalDate requestedDate) throws Exception {
        var data = new LinkedHashMap<>(input(classId, List.of(student.id)));
        data.remove("studentIds");
        data.put("studentId", student.id);
        data.put("requestType", type);
        data.put("neededOn", requestedDate.toString());
        return mvc.perform(asActor(post(SCREENS + "AddEquipmentRequest"), lecturer).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(data)));
    }

    private MockHttpServletRequestBuilder asActor(MockHttpServletRequestBuilder request, User actor) {
        return request.with(user(actor.email).roles(actor.getRoleCode()));
    }

    private int requestCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM equipment_requests WHERE class_id=?", Integer.class, classId);
    }
}
