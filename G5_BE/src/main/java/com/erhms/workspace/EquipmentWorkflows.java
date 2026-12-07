package com.erhms.workspace;

import com.erhms.user.StudentCode;
import com.erhms.user.entity.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.erhms.workspace.WorkflowData.*;
import static com.erhms.workspace.TrainingWorkflows.saved;

@Service
public class EquipmentWorkflows {
    private static final int INITIAL_REQUEST_LIMIT = 50;
    private static final int INITIAL_REQUEST_QUANTITY = 1;
    private static final ZoneId EQUIPMENT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter RETURN_DATE_LABEL = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final int CANDIDATE_PAGE_SIZE = 25;
    private static final String STOCK_SHORTAGE = "Không đủ thiết bị để cấp";
    private static final String INITIAL_CANDIDATES = """
            FROM training_enrollments e JOIN m_user student ON student.user_id=e.student_id
            WHERE e.class_id=? AND e.status='ACTIVE' AND e.closed_at IS NULL AND e.academic_completed_at IS NULL AND e.academic_failed_at IS NULL
              AND student.role_id=3 AND student.account_enabled=TRUE AND student.account_locked=FALSE
              AND NOT EXISTS (SELECT 1 FROM equipment_requests r
                    WHERE r.class_id=e.class_id AND r.student_id=e.student_id AND r.request_type='INITIAL' AND r.status<>'REJECTED')
              AND NOT EXISTS (SELECT 1 FROM equipment_loans loan
                    WHERE loan.student_id=e.student_id AND (loan.class_id=e.class_id OR loan.contract_id=e.contract_id))
            """;

    final WorkflowData d;final TrainingWorkflows training;private final EquipmentReplacement replacements;
    public EquipmentWorkflows(WorkflowData d,TrainingWorkflows training,EquipmentReplacement replacements){this.d=d;this.training=training;this.replacements=replacements;}
    List<Map<String,Object>> replacementLoanChoices(User lecturer){return replacements.loanChoices(lecturer);}
    Map<String,Object> previousLoan(UUID id){return replacements.previousLoan(id);}
    public Map<String,Object> asset(String id,Map<String,Object> p,User u){
        role(u,"IT_SUPPORT");
        if(id==null)return createAssets(p);
        UUID key=uuid(id);
        String code=text(p,"code",40,true),name=text(p,"name",160,true),status=choice(p,"status","AVAILABLE","ASSIGNED","MAINTENANCE","RETIRED");
        UUID currentType=equipmentType(d.record("assets",id,u));
        UUID type=assetType(p,name,currentType);
        lockEquipmentTypes(Arrays.asList(currentType,type));
        d.lock("equipment_assets",key,p);
        requireUnchangedAssetType(key,currentType);
        boolean assigned=d.count("SELECT COUNT(*) FROM equipment_loans WHERE asset_id=? AND returned_at IS NULL",key)>0;
        if(assigned&&!status.equals("ASSIGNED"))throw invalid("status","Thiết bị đang bàn giao. Thu hồi trước khi thay đổi trạng thái");
        if(!assigned&&status.equals("ASSIGNED"))throw invalid("status","Trạng thái đang cấp phát được tạo bởi biên bản bàn giao");
        if(d.count("SELECT COUNT(*) FROM equipment_assets WHERE code=? AND id<>?",code,key)>0)throw invalid("code","Mã thiết bị đã tồn tại");
        Object[] fields={code,name,text(p,"serialNumber",120,false),date(p,"purchasedOn",true),money(p,"recordedValue"),
                text(p,"assetCondition",500,true),text(p,"accessories",1000,false),status,type,key};
        d.jdbc.update("UPDATE equipment_assets SET code=?,name=?,serial_number=?,purchased_on=?,recorded_value=?,asset_condition=?,accessories=?,status=?,equipment_group_id=?,version=version+1 WHERE id=?",fields);
        return saved("AssetDetail",key);
    }
    private Map<String,Object> createAssets(Map<String,Object> p){
        String code=text(p,"code",40,true),name=text(p,"name",160,true);
        int quantity=p.containsKey("quantity")?(int)number(p,"quantity",1,500):1;
        // Older clients may still create a single asset with a non-sequential code.
        List<String> codes=p.containsKey("quantity")?AssetCodes.sequence(code,quantity):List.of(code);
        LocalDate purchasedOn=date(p,"purchasedOn",true);
        BigDecimal recordedValue=money(p,"recordedValue");
        String serial=text(p,"serialNumber",120,false),condition=text(p,"assetCondition",500,false),accessories=text(p,"accessories",1000,false);
        var duplicates=d.rows("SELECT code FROM equipment_assets WHERE code IN ("+String.join(",",Collections.nCopies(codes.size(),"?"))+") ORDER BY code",codes.toArray());
        if(!duplicates.isEmpty())throw invalid("code","Mã thiết bị "+duplicates.get(0).get("code")+" đã tồn tại. Vui lòng chọn mã bắt đầu khác.");
        UUID type=assetType(p,name,null);
        UUID first=null;
        for(String next:codes){
            UUID key=UUID.randomUUID();if(first==null)first=key;
            d.jdbc.update("""
                    INSERT INTO equipment_assets(code,name,serial_number,purchased_on,recorded_value,asset_condition,accessories,status,equipment_group_id,id)
                    VALUES (?,?,?,?,?,?,?,'AVAILABLE',?,?)
                    """,next,name,serial,purchasedOn,recordedValue,condition.isEmpty()?null:condition,accessories,type,key);
        }
        return Map.of("screen",quantity==1?"AssetDetail":"ListAsset","id",first.toString(),"createdCount",quantity,
                "notice","Đã thêm "+quantity+" thiết bị ("+codes.get(0)+(quantity>1?" – "+codes.get(codes.size()-1):"")+").");
    }

    List<Map<String,Object>> equipmentTypes(UUID assetId) {
        return d.rows("""
                SELECT id,name FROM m_equipment_group
                WHERE status='ACTIVE' OR id=(SELECT equipment_group_id FROM equipment_assets WHERE id=?)
                ORDER BY name,id
                """,assetId);
    }

    private UUID activeEquipmentType(String selection) {
        UUID id;
        try {
            id=UUID.fromString(selection);
        } catch(IllegalArgumentException invalidId) {
            throw invalid("equipmentGroupId","Chọn loại thiết bị hợp lệ.");
        }
        if(d.count("SELECT COUNT(*) FROM m_equipment_group WHERE id=? AND status='ACTIVE'",id)==0)
            throw invalid("equipmentGroupId","Loại thiết bị không còn được sử dụng.");
        return id;
    }

    private static UUID equipmentType(Map<String,Object> record) {
        Object type=record.get("equipmentGroupId");
        return type==null?null:uuid(type.toString());
    }

    private UUID assetType(Map<String,Object> input,String name,UUID current) {
        String selected=text(input,"equipmentGroupId",100,false);
        if(!selected.isEmpty()&&(current==null||!current.toString().equalsIgnoreCase(selected)))
            return activeEquipmentType(selected);
        if(current!=null)return current;
        UUID newType=UUID.randomUUID();
        d.jdbc.update("""
                INSERT INTO m_equipment_group(id,code,name,name_key) VALUES (?,?,?,LOWER(?))
                ON CONFLICT DO NOTHING
                """,newType,"TB-"+newType.toString().replace("-",""),name,name);
        return uuid(d.one("SELECT id FROM m_equipment_group WHERE name_key=LOWER(?)",name).get("id").toString());
    }

    private void lockEquipmentTypes(Collection<UUID> types) {
        // Stock-changing operations lock types before locking individual equipment rows.
        types.stream().filter(Objects::nonNull).distinct().sorted().forEach(type->
                d.one("SELECT id FROM m_equipment_group WHERE id=? FOR UPDATE",type));
    }

    private void requireUnchangedAssetType(UUID asset,UUID expectedType) {
        var row=d.one("SELECT equipment_group_id FROM equipment_assets WHERE id=?",asset);
        if(!Objects.equals(expectedType,equipmentType(row)))
            throw conflict("Loại thiết bị vừa thay đổi. Hãy tải lại thông tin.");
    }
    @Transactional(readOnly=true)
    public Map<String,Object> initialCandidates(String classId, String q, int page, User actor) {
        role(actor, "LECTURER");
        if (q.length()>200 || page<0 || page>100000) throw invalid("filter", "Bộ lọc không hợp lệ");
        var classes = d.rows("SELECT id,code,name FROM training_classes WHERE lecturer_id=? AND status IN ('PLANNED','ACTIVE') ORDER BY starts_on DESC NULLS LAST,code,id", actor.id);
        List<Map<String,Object>> students = List.of();
        long total = 0;
        if (!classId.isBlank()) {
            UUID key = uuid(classId);
            requireInitialClass(key, actor, false);
            String code = StudentCode.sql("student.user_id");
            String query = INITIAL_CANDIDATES + " AND LOWER(student.full_name||' '||"+code+") LIKE ? ESCAPE '!'";
            String search = "%" + q.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_") + "%";
            total = d.count("SELECT COUNT(*) " + query, key, search);
            students = d.rows("SELECT student.user_id AS id,"+code+" AS student_code,student.full_name AS name,e.created_at AS enrolled_at "
                    + query + " ORDER BY student.full_name,student.user_id LIMIT ? OFFSET ?", key, search, CANDIDATE_PAGE_SIZE, page*CANDIDATE_PAGE_SIZE);
        }
        return Map.of("classes", classes, "equipmentTypes", equipmentTypes(null), "items", students, "total", total, "page", page,
                "totalPages", (total+CANDIDATE_PAGE_SIZE-1)/CANDIDATE_PAGE_SIZE, "size", CANDIDATE_PAGE_SIZE);
    }

    @Transactional
    public Map<String,Object> initialRequests(Map<String,Object> input, User actor) {
        role(actor, "LECTURER");
        UUID classId = uuid(input, "classId");
        var info = requestInfo(input, "INITIAL", null);
        if (!(input.get("studentIds") instanceof List<?> ids) || ids.isEmpty() || ids.size()>INITIAL_REQUEST_LIMIT)
            throw invalid("studentIds", "Chọn từ 1 đến " + INITIAL_REQUEST_LIMIT + " học viên");
        Set<Long> students = new LinkedHashSet<>();
        for (Object id : ids) {
            if (id==null || !students.add(number(Collections.singletonMap("studentIds", id), "studentIds", 1, Long.MAX_VALUE)))
                throw invalid("studentIds", "Danh sách học viên có mã không hợp lệ hoặc bị trùng");
        }
        requireInitialClass(classId, actor, true);
        requireInitialCandidates(classId, students);
        for (long student : students) insertRequest(classId, student, "INITIAL", info, actor);
        return Map.of("classId", classId.toString(), "createdCount", students.size(), "notice",
                "Đã gửi yêu cầu cấp thiết bị ban đầu cho " + students.size() + " học viên.");
    }

    @Transactional
    public Map<String,Object> request(Map<String,Object> input, User actor) {
        role(actor, "LECTURER");
        UUID classId = uuid(input, "classId");
        long student = number(input, "studentId", 1, Long.MAX_VALUE);
        String type = choice(input, "requestType", "INITIAL", "REPLACEMENT", "SUPPLEMENT", EquipmentReplacement.LOST, EquipmentReplacement.DAMAGED);
        if (type.equals("INITIAL")) {
            requireInitialClass(classId, actor, true);
            requireInitialCandidates(classId, Set.of(student));
        } else {
            d.record("classes", classId.toString(), actor);
            d.requireClassStudent(classId, student);
            if(d.count("SELECT COUNT(*) FROM training_enrollments WHERE class_id=? AND student_id=? AND academic_completed_at IS NULL AND academic_failed_at IS NULL",classId,student)==0)
                throw conflict("Học viên đã có kết quả khóa học");
        }
        UUID previousLoan=null, previousType=null;
        if(EquipmentReplacement.linked(type)){
            previousLoan=uuid(input,"previousLoanId");
            previousType=equipmentType(replacements.lockOutstandingLoan(previousLoan,classId,student));
        }
        RequestInfo info=requestInfo(input,type,previousType);
        UUID key=insertRequest(classId,student,type,info,actor);
        if(previousLoan!=null){
            replacements.attachRequest(key,previousLoan);
            return Map.of("screen","EquipmentRequestDetail_Lecturer","id",key.toString(),
                    "notice","Đã gửi báo cáo cho IT để xác nhận thiệt hại.");
        }
        return saved("EquipmentRequestDetail_Lecturer",key);
    }

    private void requireInitialClass(UUID classId, User actor, boolean lock) {
        var classroom = d.one("SELECT status FROM training_classes WHERE id=? AND lecturer_id=?" + (lock ? " FOR UPDATE" : ""), classId, actor.id);
        if (!List.of("PLANNED", "ACTIVE").contains(classroom.get("status")))
            throw conflict("Chỉ lập yêu cầu cấp ban đầu cho lớp đang chuẩn bị hoặc đang học");
    }

    private void requireInitialCandidates(UUID classId, Set<Long> students) {
        List<Object> arguments = new ArrayList<>();
        arguments.add(classId);
        arguments.addAll(students);
        String placeholders = String.join(",", Collections.nCopies(students.size(), "?"));
        Set<Long> eligible = new HashSet<>(d.jdbc.queryForList("SELECT e.student_id " + INITIAL_CANDIDATES
                + " AND e.student_id IN (" + placeholders + ")", Long.class, arguments.toArray()));
        for (long student : students) {
            if (!eligible.contains(student))
                throw conflict("Học viên " + StudentCodes.display(d.jdbc, student) + " đã có yêu cầu, từng nhận thiết bị hoặc không còn đủ điều kiện. Hãy tải lại danh sách.");
        }
    }

    private record RequestInfo(String title, long quantity, LocalDate neededOn, String description, UUID equipmentType) {}

    private RequestInfo requestInfo(Map<String,Object> input, String type, UUID previousType) {
        boolean initial = type.equals("INITIAL");
        long quantity = initial || EquipmentReplacement.linked(type) ? INITIAL_REQUEST_QUANTITY : number(input,"quantity",1,100);
        LocalDate neededOn = date(input,"neededOn",true);
        if (initial && !neededOn.isAfter(LocalDate.now(EQUIPMENT_ZONE)))
            throw invalid("neededOn", "Chọn ngày cần thiết bị từ ngày mai trở đi.");
        if (EquipmentReplacement.linked(type) && neededOn.isBefore(LocalDate.now(EQUIPMENT_ZONE)))
            throw invalid("neededOn","Chọn ngày cần thiết bị từ hôm nay trở đi.");
        String selectedType=text(input,"equipmentGroupId",100,previousType==null);
        if(previousType!=null&&!selectedType.isEmpty()&&!previousType.toString().equalsIgnoreCase(selectedType))
            throw invalid("equipmentGroupId","Thiết bị mới phải cùng loại với thiết bị đang mượn.");
        UUID equipmentType=previousType==null?activeEquipmentType(selectedType):previousType;
        // The purpose of use is optional; a lost or damaged device still has to be described.
        String description = text(input,"description",2000,EquipmentReplacement.linked(type));
        return new RequestInfo(text(input,"title",160,true), quantity, neededOn, description.isEmpty() ? null : description, equipmentType);
    }

    private UUID insertRequest(UUID classId, long student, String type, RequestInfo info, User actor) {
        UUID key = UUID.randomUUID();
        d.jdbc.update("""
                INSERT INTO equipment_requests(id,requested_by,class_id,title,quantity,status,student_id,request_type,needed_on,description,equipment_group_id)
                VALUES (?,?,?,?,?,'NEW',?,?,?,?,?)
                """,key,actor.id,classId,info.title(),info.quantity(),student,type,info.neededOn(),info.description(),info.equipmentType());
        return key;
    }
    private long availableToRequest(UUID type,UUID requestId) {
        String exclusion=requestId==null?"":" AND r.id<>?";
        Object[] args=requestId==null?new Object[]{type,type}:new Object[]{type,type,requestId};
        return Math.max(0,d.count("""
                SELECT (SELECT COUNT(*) FROM equipment_assets a WHERE a.equipment_group_id=? AND %s) - COALESCE((
                    SELECT SUM(%s)
                    FROM equipment_requests r
                    WHERE r.equipment_group_id=? AND %s%s
                ),0)
                """.formatted(AVAILABLE_ASSET,REMAINING_EQUIPMENT_REQUEST_QUANTITY,EQUIPMENT_REQUEST_HOLDS_STOCK,exclusion),args));
    }

    Map<String,Object> requestInventory(Map<String,Object> request) {
        UUID type=equipmentType(request);
        long required=((Number)request.get("quantity")).longValue();
        long available=type==null?0:availableToRequest(type,uuid(request.get("id").toString()));
        boolean enough=available>=required;
        var inventory=new LinkedHashMap<String,Object>();
        inventory.put("hasType",type!=null);
        inventory.put("required",required);
        inventory.put("available",available);
        inventory.put("canAccept",type!=null&&enough&&!Boolean.TRUE.equals(request.get("damageAssessmentPending"))
                &&!Boolean.TRUE.equals(request.get("compensationPaymentPending")));
        if(type!=null&&!enough)inventory.put("automaticRejectionReason",STOCK_SHORTAGE);
        return inventory;
    }

    private List<Map<String,Object>> pendingFolderRequests(UUID classId,boolean lock) {
        return d.rows("""
                SELECT id,student_id,equipment_group_id,quantity,version FROM equipment_requests
                WHERE status='NEW' AND request_type='INITIAL' AND %s ORDER BY id%s
                """.formatted(classId==null?"class_id IS NULL":"class_id=?",lock?" FOR UPDATE":""),
                classId==null?new Object[0]:new Object[]{classId});
    }

    private static String pendingToken(List<Map<String,Object>> requests) {
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            for(var request:requests){
                String row=request.get("id")+":"+request.get("version")+"\n";
                digest.update(row.getBytes(StandardCharsets.US_ASCII));
            }
            return HexFormat.of().formatHex(digest.digest());
        }catch(NoSuchAlgorithmException cause){
            throw new IllegalStateException("SHA-256 unavailable",cause);
        }
    }

    private record FolderStock(Map<UUID,Long> quantities,long missingTypes,long missingStudents) {
        private static FolderStock of(List<Map<String,Object>> requests) {
            var quantities=new TreeMap<UUID,Long>();
            long missingTypes=0,missingStudents=0;
            for(var request:requests){
                UUID type=equipmentType(request);
                if(type==null)missingTypes++;
                else quantities.merge(type,((Number)request.get("quantity")).longValue(),Long::sum);
                if(request.get("studentId")==null)missingStudents++;
            }
            return new FolderStock(quantities,missingTypes,missingStudents);
        }
    }

    Map<String,Object> folderInventory(UUID classId) {
        var pending=pendingFolderRequests(classId,false);
        var stock=FolderStock.of(pending);
        var shortages=new ArrayList<Map<String,Object>>();
        // Stock per equipment type, so the screen can check a partial selection before submitting it.
        var types=new ArrayList<Map<String,Object>>();
        for(var entry:stock.quantities().entrySet()){
            long available=availableToRequest(entry.getKey(),null);
            Object name=d.one("SELECT name FROM m_equipment_group WHERE id=?",entry.getKey()).get("name");
            types.add(Map.of("id",entry.getKey().toString(),"name",name,"required",entry.getValue(),"available",available));
            if(available<entry.getValue())shortages.add(Map.of("name",name,"required",entry.getValue(),"available",available));
        }
        return Map.of("canAccept",classId!=null&&!pending.isEmpty()&&shortages.isEmpty()
                        &&stock.missingTypes()==0&&stock.missingStudents()==0,
                "shortages",shortages,"stock",types,"missingTypeCount",stock.missingTypes(),"missingStudentCount",stock.missingStudents(),
                "pendingCount",pending.size(),"pendingToken",pendingToken(pending));
    }

    @Transactional
    public Map<String,Object> acceptFolder(UUID classId,long expectedPending,String expectedToken,User actor) {
        role(actor,"IT_SUPPORT");
        if(classId==null)throw conflict("Hồ sơ chưa gắn lớp nên chưa thể tiếp nhận theo lớp.");
        d.one("SELECT id FROM training_classes WHERE id=?",classId);
        // All request workflows lock their request rows before locking equipment types.
        var pending=pendingFolderRequests(classId,true);
        if(pending.isEmpty())throw conflict("Lớp không còn yêu cầu chờ tiếp nhận.");
        if(pending.size()!=expectedPending||!pendingToken(pending).equals(expectedToken))
            throw conflict("Danh sách chờ đã thay đổi. Hãy tải lại thư mục lớp.");
        markAccepted(pending,"Không đủ thiết bị để tiếp nhận toàn bộ yêu cầu của lớp.");
        return Map.of("acceptedCount",pending.size(),"notice","Đã tiếp nhận "+pending.size()+" yêu cầu của lớp.");
    }

    /** Accepts only the initial requests the support staff selected in a class folder. */
    @Transactional
    public Map<String,Object> acceptSelected(UUID classId,Map<String,Object> input,User actor) {
        role(actor,"IT_SUPPORT");
        if(classId==null)throw conflict("Hồ sơ chưa gắn lớp nên chưa thể tiếp nhận theo lớp.");
        var items=items(input,"requests");
        if(items.isEmpty()||items.size()>100)throw invalid("requests","Chọn từ 1 đến 100 yêu cầu cần tiếp nhận.");
        var selected=new TreeMap<UUID,Long>();
        for(var item:items){
            UUID id=uuid(item,"id");long version=number(item,"version",0,Long.MAX_VALUE);
            if(selected.putIfAbsent(id,version)!=null)throw invalid("requests","Một yêu cầu chỉ được chọn một lần.");
        }
        d.one("SELECT id FROM training_classes WHERE id=?",classId);
        // Same lock order as accepting the whole folder: the class's pending rows first, then equipment types.
        var chosen=pendingFolderRequests(classId,true).stream()
                .filter(request->selected.containsKey(uuid(request.get("id").toString()))).toList();
        if(chosen.size()!=selected.size())
            throw conflict("Có yêu cầu đã được xử lý hoặc không thuộc lớp này. Hãy tải lại thư mục lớp.");
        for(var request:chosen)
            if(((Number)request.get("version")).longValue()!=selected.get(uuid(request.get("id").toString())))
                throw conflict("Yêu cầu vừa thay đổi. Hãy tải lại thư mục lớp.");
        markAccepted(chosen,"Không đủ thiết bị để tiếp nhận các yêu cầu đã chọn. Hãy bỏ bớt yêu cầu hoặc kiểm tra lại tồn kho.");
        return Map.of("acceptedCount",chosen.size(),"notice","Đã tiếp nhận "+chosen.size()+" yêu cầu đã chọn.");
    }

    /** Moves locked, pending initial requests to "Chờ bàn giao" when every one has a type, a learner and stock. */
    private void markAccepted(List<Map<String,Object>> requests,String shortage) {
        var stock=FolderStock.of(requests);
        if(stock.missingTypes()>0||stock.missingStudents()>0)
            throw conflict("Có yêu cầu chưa chọn loại thiết bị hoặc chưa gắn học viên.");
        lockEquipmentTypes(stock.quantities().keySet());
        for(var entry:stock.quantities().entrySet())
            if(availableToRequest(entry.getKey(),null)<entry.getValue())throw conflict(shortage);
        int[] updated=d.jdbc.batchUpdate("UPDATE equipment_requests SET status='PREPARING',version=version+1 WHERE id=? AND status='NEW' AND request_type='INITIAL'",
                requests.stream().map(request->new Object[]{uuid(request.get("id").toString())}).toList());
        if(Arrays.stream(updated).anyMatch(count->count==0))
            throw conflict("Danh sách chờ đã thay đổi. Hãy tải lại thư mục lớp.");
    }

    private static boolean awaitingHandover(Map<String,Object> request) {
        return List.of("PREPARING","READY").contains(request.get("status"));
    }

    List<Map<String,Object>> handoverAssets(Map<String,Object> request) {
        if(!awaitingHandover(request)||Boolean.TRUE.equals(request.get("damageAssessmentPending"))
                ||Boolean.TRUE.equals(request.get("compensationPaymentPending")))return List.of();
        UUID requestId=uuid(request.get("id").toString());
        UUID type=equipmentType(request);
        String query="SELECT a.id,a.code,a.name,a.equipment_group_id FROM equipment_assets a WHERE "+AVAILABLE_ASSET;
        var assets=type==null?d.rows(query+" ORDER BY a.code"):d.rows(query+" AND a.equipment_group_id=? ORDER BY a.code",type);
        var availableByType=new HashMap<UUID,Long>();
        return assets.stream().filter(asset->{
            UUID assetType=equipmentType(asset);
            return assetType==null||availableByType.computeIfAbsent(assetType,group->availableToRequest(group,requestId))>0;
        }).toList();
    }

    Map<String,Object> handoverLimits(Map<String,Object> request,long delivered) {
        var limits=new LinkedHashMap<String,Object>();
        limits.put("remainingQuantity",handoverRemaining(request,delivered));
        if(request.get("previousLoanId")!=null){
            var paidAt=replacements.paymentConfirmedAt(uuid(request.get("id").toString()));
            if(paidAt!=null)limits.put("earliestHandoverAt",paidAt.truncatedTo(ChronoUnit.MINUTES).toString());
        }
        if(request.get("classId")!=null){
            LocalDate endsOn=handoverCourseEnd(uuid(request.get("classId").toString()));
            if(endsOn!=null){
                limits.put("courseEndsOn",endsOn.toString());
                limits.put("latestReturnDueAt",endsOn.atTime(23,59).atZone(EQUIPMENT_ZONE).toOffsetDateTime().toString());
            }
        }
        return limits;
    }

    private static long handoverRemaining(Map<String,Object> request,long delivered) {
        return Math.max(0,((Number)request.get("quantity")).longValue()-delivered);
    }

    private LocalDate handoverCourseEnd(UUID classId) {
        var schedule=d.one("""
                SELECT cl.ends_on,cl.starts_on,co.duration_months,
                       CASE WHEN cl.ends_on IS NULL THEN
                         (SELECT MAX(s.ends_at) FROM training_sessions s WHERE s.class_id=cl.id)
                       END AS last_session_end
                FROM training_classes cl LEFT JOIN training_courses co ON co.id=cl.course_id
                WHERE cl.id=?
                """,classId);
        if(schedule.get("endsOn")!=null)return LocalDate.parse(schedule.get("endsOn").toString());

        LocalDate lastSession=schedule.get("lastSessionEnd")==null?null
                :OffsetDateTime.parse(schedule.get("lastSessionEnd").toString()).atZoneSameInstant(EQUIPMENT_ZONE).toLocalDate();
        if(schedule.get("startsOn")!=null&&schedule.get("durationMonths") instanceof Number duration){
            LocalDate expectedEnd=LocalDate.parse(schedule.get("startsOn").toString()).plusMonths(duration.longValue());
            return lastSession!=null&&lastSession.isAfter(expectedEnd)?lastSession:expectedEnd;
        }
        return lastSession;
    }

    private OffsetDateTime handoverReturnDue(Map<String,Object> input,OffsetDateTime received,UUID classId) {
        OffsetDateTime due=instant(input,"returnDueAt",true);
        LocalDate endsOn=handoverCourseEnd(classId);
        if(endsOn!=null&&received.atZoneSameInstant(EQUIPMENT_ZONE).toLocalDate().isAfter(endsOn))
            throw invalid("receivedAt","Ngày bàn giao không được sau ngày kết thúc lớp ("+endsOn.format(RETURN_DATE_LABEL)+").");
        if(due.isBefore(received))throw invalid("returnDueAt","Hạn trả không được trước thời điểm bàn giao.");
        if(endsOn!=null&&due.atZoneSameInstant(EQUIPMENT_ZONE).toLocalDate().isAfter(endsOn))
            throw invalid("returnDueAt","Hạn trả không được sau ngày kết thúc lớp ("+endsOn.format(RETURN_DATE_LABEL)+").");
        return due;
    }

    public Map<String,Object> requestState(String id,Map<String,Object> p,User u,String action){
        role(u,"IT_SUPPORT");
        UUID key=uuid(id);
        d.lock("equipment_requests",key,p);
        var request=d.record("requests",id,u);
        if(!"NEW".equals(request.get("status")))throw conflict("Yêu cầu đã được xử lý. Hãy tải lại thông tin.");
        if (EquipmentReplacement.linked(Objects.toString(request.get("requestType"),"")) && "reject".equals(action))
            throw conflict("Yêu cầu đang chờ quy trình xử lý mất hoặc hỏng thiết bị.");
        if(action.equals("prepare"))requireReplacementReady(request);
        UUID type=equipmentType(request);
        if(type!=null)lockEquipmentTypes(List.of(type));
        long required=((Number)request.get("quantity")).longValue();
        boolean shortage=type!=null&&availableToRequest(type,key)<required;
        if(action.equals("prepare")){
            if(type==null)throw conflict("Yêu cầu chưa có loại thiết bị. Giảng viên cần gửi lại yêu cầu có chọn loại thiết bị.");
            if(shortage)throw conflict(STOCK_SHORTAGE+". Hãy kiểm tra lại tồn kho.");
            d.jdbc.update("UPDATE equipment_requests SET status='PREPARING',version=version+1 WHERE id=?",key);
            return Map.of("screen","EquipmentRequestDetail_IT","id",id,"notice","Đã tiếp nhận yêu cầu. Có thể chuẩn bị bàn giao.");
        }
        if(!action.equals("reject"))throw invalid("action","Thao tác không hợp lệ");
        if(!shortage&&Boolean.TRUE.equals(p.get("automaticRejection")))
            throw conflict("Tồn kho đã thay đổi. Hãy đóng hộp thoại và kiểm tra lại tồn kho.");
        String reason=shortage?STOCK_SHORTAGE:text(p,"rejectionReason",1000,false);
        if(reason.isBlank())throw invalid("rejectionReason","Vui lòng ghi lý do từ chối yêu cầu cấp thiết bị.");
        d.jdbc.update("UPDATE equipment_requests SET status='REJECTED',rejection_reason=?,version=version+1 WHERE id=?",reason,key);
        return Map.of("screen","EquipmentRequestDetail_IT","id",id,"notice","Đã từ chối yêu cầu cấp thiết bị.");
    }
    public Map<String,Object> handover(String id,Map<String,Object> p,User u){
        role(u,"IT_SUPPORT");UUID requestId=uuid(id);d.lock("equipment_requests",requestId,p);var request=d.record("requests",id,u);
        requireReplacementReady(request);
        if(!awaitingHandover(request))throw conflict("Cần tiếp nhận yêu cầu trước khi bàn giao thiết bị.");
        if(request.get("studentId")==null||request.get("classId")==null)throw conflict("Yêu cầu chưa có học viên và lớp nhận thiết bị");
        long student = ((Number) request.get("studentId")).longValue();
        UUID classId = uuid(request.get("classId").toString());
        UUID previousLoan = request.get("previousLoanId") == null ? null : uuid(request.get("previousLoanId").toString());
        // Keep historical links for receipts. An active enrollment is sufficient for ordinary handovers.
        String activeEnrollment = "status='ACTIVE' AND closed_at IS NULL AND academic_completed_at IS NULL AND academic_failed_at IS NULL";
        var enrollment = d.rows("SELECT id,contract_id FROM training_enrollments WHERE class_id=? AND student_id=? AND "
                + activeEnrollment
                + (previousLoan == null ? "" : " AND contract_id IS NOT DISTINCT FROM (SELECT contract_id FROM equipment_loans WHERE id=?)")
                + " ORDER BY created_at DESC,id",
                previousLoan == null ? new Object[]{classId, student} : new Object[]{classId, student, previousLoan})
                .stream().findFirst().orElseThrow(() -> conflict("Học viên cần có lượt học đang hoạt động trong lớp để nhận thiết bị."));
        UUID enrollmentId = uuid(enrollment.get("id").toString());
        UUID contractId = enrollment.get("contractId") == null ? null : uuid(enrollment.get("contractId").toString());
        if (contractId != null) d.one("SELECT id FROM training_contracts WHERE id=? FOR UPDATE", contractId);
        // Coordinate with initial requests and course completion before changing stock.
        d.one("SELECT id FROM training_classes WHERE id=? FOR UPDATE", classId);
        if (d.rows("SELECT id FROM training_enrollments WHERE id=? AND " + activeEnrollment + " FOR UPDATE", enrollmentId).isEmpty())
            throw conflict("Lượt học đã kết thúc, vui lòng tải lại yêu cầu bàn giao.");
        if(!flag(p,"equipmentChecked")||!flag(p,"studentChecked"))throw invalid("equipmentChecked","Xác nhận kiểm tra thiết bị và học viên đã kiểm tra trực tiếp");
        // The signed receipt is optional: the handover form no longer asks for it.
        String evidence=text(p,"receiptEvidence",1000,false),signedBy=text(p,"signedBy",120,true);
        String studentName=d.jdbc.queryForObject("SELECT full_name FROM m_user WHERE user_id=?",String.class,student);
        if(!signedBy.equalsIgnoreCase(studentName))throw invalid("signedBy","Tên người ký nhận phải khớp học viên nhận thiết bị");
        OffsetDateTime received=instant(p,"receivedAt",true),due=handoverReturnDue(p,received,classId);
        if(previousLoan!=null){
            var paidAt=replacements.paymentConfirmedAt(requestId);
            if(paidAt!=null&&received.isBefore(paidAt.truncatedTo(ChronoUnit.MINUTES)))
                throw invalid("receivedAt","Ngày giờ bàn giao phải từ mốc thời gian đã ghi nhận trong hồ sơ sự cố.");
        }
        var selected=items(p,"assets");if(selected.isEmpty())throw invalid("assets","Chọn thiết bị bàn giao");
        long remaining=handoverRemaining(request,d.count("SELECT COUNT(*) FROM equipment_loans WHERE request_id=?",requestId));
        if(selected.size()>remaining)throw invalid("assets","Yêu cầu còn "+remaining+" thiết bị cần bàn giao.");
        SortedSet<UUID> assetIds=new TreeSet<>();for(var a:selected)if(!assetIds.add(uuid(a,"id")))throw invalid("assets","Thiết bị bị trùng");
        var selectedTypes=checkHandoverStock(request,requestId,assetIds);
        UUID first=null;
        for(UUID asset:assetIds){
            var available=d.rows("SELECT a.equipment_group_id FROM equipment_assets a WHERE a.id=? AND "+AVAILABLE_ASSET+" FOR UPDATE",asset);
            if(available.isEmpty()||!Objects.equals(selectedTypes.get(asset),equipmentType(available.get(0))))
                throw conflict("Thiết bị đã đổi loại hoặc không còn sẵn sàng cấp phát. Hãy tải lại danh sách.");
            UUID key=UUID.randomUUID();if(first==null)first=key;
            d.jdbc.update("INSERT INTO equipment_loans(id,asset_id,student_id,class_id,received_at,return_due_at,deposit_amount,return_status,request_id,contract_id,handed_over_by,receipt_evidence) VALUES (?,?,?,?,?,?,0,'ACTIVE',?,?,?,?)",key,asset,student,classId,received,due,requestId,contractId,u.id,evidence.isEmpty()?null:evidence);
            d.jdbc.update("UPDATE equipment_assets SET status='ASSIGNED',version=version+1 WHERE id=?",asset);
        }
        d.jdbc.update("UPDATE equipment_requests SET status=?,version=version+1 WHERE id=?",selected.size()==remaining?"DELIVERED":request.get("status"),requestId);
        training.notify(student,"Biên bản bàn giao thiết bị","Thiết bị đã được bàn giao cho học viên.","StudentAssetReceipt",first.toString(),u);
        return saved("AssetHandover_Receipt",first);
    }

    private static void requireReplacementReady(Map<String,Object> request){
        if (Boolean.TRUE.equals(request.get("damageAssessmentPending")) || Boolean.TRUE.equals(request.get("compensationPaymentPending")))
            throw conflict("Yêu cầu đang chờ quy trình xử lý mất hoặc hỏng thiết bị.");
    }

    private Map<UUID,UUID> checkHandoverStock(Map<String,Object> request,UUID requestId,Set<UUID> assets) {
        UUID requestedType=equipmentType(request);
        var selectedTypes=new HashMap<UUID,UUID>();
        var quantities=new HashMap<UUID,Integer>();
        for(UUID asset:assets){
            UUID type=equipmentType(d.one("SELECT equipment_group_id FROM equipment_assets WHERE id=?",asset));
            if(requestedType!=null&&!requestedType.equals(type))
                throw invalid("assets","Chỉ bàn giao thiết bị thuộc loại đã chọn trong yêu cầu.");
            selectedTypes.put(asset,type);
            if(type!=null)quantities.merge(type,1,Integer::sum);
        }
        lockEquipmentTypes(quantities.keySet());
        for(var quantity:quantities.entrySet())
            if(availableToRequest(quantity.getKey(),requestId)<quantity.getValue())
                throw conflict("Tồn kho không còn đủ cho số thiết bị đã chọn. Hãy tải lại danh sách.");
        return selectedTypes;
    }

    public Map<String,Object> maintenance(String id,Map<String,Object> p,User u){
        role(u,"IT_SUPPORT");UUID asset=uuid(p,"assetId");
        UUID type=equipmentType(d.record("assets",asset.toString(),u));
        if(type!=null)lockEquipmentTypes(List.of(type));
        d.one("SELECT id FROM equipment_assets WHERE id=? FOR UPDATE",asset);
        requireUnchangedAssetType(asset,type);
        if(d.count("SELECT COUNT(*) FROM equipment_loans WHERE asset_id=? AND returned_at IS NULL",asset)>0)throw conflict("Thu hồi thiết bị trước khi chuyển vào kho bảo trì");
        long owner=number(p,"ownerId",1,Long.MAX_VALUE);d.requireRoleId(owner,5);UUID key=UUID.randomUUID();
        d.jdbc.update("INSERT INTO asset_maintenance(id,asset_id,reported_by,owner_id,source,maintenance_type,discovered_on,description,due_on,note) VALUES (?,?,?,?,?,?,?,?,?,?)",key,asset,u.id,owner,text(p,"source",120,true),text(p,"maintenanceType",80,true),date(p,"discoveredOn",true),text(p,"description",2000,true),date(p,"dueOn",false),text(p,"note",1000,false));
        d.jdbc.update("UPDATE equipment_assets SET status='MAINTENANCE',version=version+1 WHERE id=?",asset);return saved("AssetDetail",asset);
    }
    public Map<String,Object> completeMaintenance(String id,Map<String,Object> p,User u){
        role(u,"IT_SUPPORT");UUID asset=uuid(id);d.record("assets",id,u);d.lock("equipment_assets",asset,p);
        if(d.count("SELECT COUNT(*) FROM asset_maintenance WHERE asset_id=? AND status='OPEN'",asset)==0)throw conflict("Không có phiếu bảo trì đang mở");
        if(d.count("SELECT COUNT(*) FROM equipment_loans WHERE asset_id=? AND returned_at IS NULL",asset)>0)throw conflict("Thiết bị vẫn đang cấp phát");
        String condition=text(p,"assetCondition",500,true);d.jdbc.update("UPDATE asset_maintenance SET status='COMPLETED',version=version+1 WHERE asset_id=? AND status='OPEN'",asset);d.jdbc.update("UPDATE equipment_assets SET status='AVAILABLE',asset_condition=?,version=version+1 WHERE id=?",condition,asset);return saved("AssetDetail",asset);
    }
    public Map<String,Object> recover(String id,Map<String,Object> p,User u){
        role(u,"IT_SUPPORT");UUID key=uuid(id);var loan=d.record("loans",id,u);
        if(loan.get("contractId")!=null)d.one("SELECT id FROM training_contracts WHERE id=? FOR UPDATE",uuid(loan.get("contractId").toString()));
        else if(loan.get("classId")!=null)d.rows("""
                SELECT id FROM training_contracts WHERE id IN (SELECT contract_id FROM training_enrollments
                    WHERE class_id=? AND student_id=?) ORDER BY id FOR UPDATE
                """,uuid(loan.get("classId").toString()),loan.get("studentId"));
        d.lock("equipment_loans",key,p);
        loan=d.record("loans",id,u);
        if(loan.get("returnedAt")!=null)throw conflict("Biên bản đã được xác nhận thu hồi");
        if(!flag(p,"identityChecked")||!flag(p,"receivedChecked"))throw invalid("receivedChecked","Chỉ xác nhận khi đã thực nhận đúng thiết bị");
        OffsetDateTime when=instant(p,"returnedAt",true);if(loan.get("receivedAt")!=null&&when.toInstant().isBefore(Instant.parse(loan.get("receivedAt").toString())))throw invalid("returnedAt","Thời điểm trả trước ngày bàn giao");
        String condition=text(p,"returnCondition",1000,true),evidence=text(p,"returnEvidence",1000,true);boolean incident=flag(p,"hasIncident");UUID asset=uuid(loan.get("assetId").toString());d.one("SELECT id FROM equipment_assets WHERE id=? FOR UPDATE",asset);
        d.jdbc.update("UPDATE equipment_loans SET returned_at=?,return_status='RETURNED',return_condition=?,return_evidence=?,version=version+1 WHERE id=?",when,condition,evidence,key);
        d.jdbc.update("UPDATE equipment_assets SET status=?,asset_condition=?,version=version+1 WHERE id=?",incident?"MAINTENANCE":"AVAILABLE",condition.length()>500?condition.substring(0,500):condition,asset);
        if(incident){UUID incidentId=UUID.randomUUID();d.jdbc.update("INSERT INTO equipment_incidents(id,asset_id,reported_by,description,status,loan_id,evidence) VALUES (?,?,?,?,'OPEN',?,?)",incidentId,asset,u.id,condition,key,evidence);return saved("AssetIncidentDetail",incidentId);}
        return saved("ListAssetDetail",key);
    }
    public Map<String,Object> incident(String id,Map<String,Object> p,User u){
        role(u,"IT_SUPPORT");UUID key=id==null?UUID.randomUUID():uuid(id),asset;
        Map<String,Object> existing=id==null?null:d.record("incidents",id,u);
        asset=existing==null?uuid(p,"assetId"):uuid(existing.get("assetId").toString());d.record("assets",asset.toString(),u);
        UUID loan=existing!=null&&existing.get("loanId")!=null?uuid(existing.get("loanId").toString()):null;
        if(loan==null&&p.get("loanId")!=null&&!p.get("loanId").toString().isBlank())loan=uuid(p,"loanId");
        if(loan!=null){var found=d.record("loans",loan.toString(),u);if(!found.get("assetId").equals(asset.toString()))throw invalid("loanId","Biên bản không thuộc tài sản này");
            if(found.get("contractId")!=null){var contract=d.one("SELECT status FROM training_contracts WHERE id=? FOR UPDATE",uuid(found.get("contractId").toString()));if(List.of("COMPLETED","CANCELLED").contains(contract.get("status")))throw conflict("Hồ sơ đào tạo đã đóng; không thêm hoặc sửa sự cố của lượt bàn giao này");}
            if(d.count("SELECT COUNT(*) FROM equipment_incidents WHERE loan_id=? AND replacement_request_id IS NOT NULL",loan)>0)
                throw conflict("Thiệt hại đã được xác nhận qua yêu cầu cấp lại hoặc đổi thiết bị.");
        }
        if(id!=null){d.lock("equipment_incidents",key,p);if(existing.get("approvalReference")!=null||existing.get("settledAt")!=null)throw conflict("Hồ sơ đã chuyển tài chính; không sửa đánh giá kỹ thuật");
            if("RESOLVED".equals(existing.get("status")))throw conflict("Thiết bị đã được xác nhận thu hồi; không sửa đánh giá kỹ thuật.");}
        String description=text(p,"description",1000,true),technical=text(p,"technicalNote",2000,true),evidence=text(p,"evidence",1000,true);

        if(id==null)d.jdbc.update("INSERT INTO equipment_incidents(id,asset_id,reported_by,description,status,compensation_due,loan_id,technical_note,evidence) VALUES (?,?,?,?,'IN_PROGRESS',0,?,?,?)",key,asset,u.id,description,loan,technical,evidence);
        else d.jdbc.update("UPDATE equipment_incidents SET description=?,technical_note=?,evidence=?,loan_id=COALESCE(loan_id,?),status='IN_PROGRESS',version=version+1 WHERE id=?",description,technical,evidence,loan,key);
        return saved("AssetIncidentDetail",key);
    }
    static final Set<String> RECOVERED_ASSET_STATES=Set.of("AVAILABLE","MAINTENANCE");
    /**
     * Confirms, right after the technical assessment, that the device of an incident is back with IT: the loan is closed
     * when the learner still had it, the device goes back to stock or stays in maintenance, and the incident is resolved.
     */
    public Map<String,Object> confirmIncidentRecovery(String id,Map<String,Object> p,User u){
        role(u,"IT_SUPPORT");UUID key=uuid(id);var incident=d.record("incidents",id,u);
        if(incident.get("loanId")==null)throw conflict("Sự cố không gắn với biên bản bàn giao nên không có thiết bị cần thu hồi.");
        UUID loanId=uuid(incident.get("loanId").toString()),asset=uuid(incident.get("assetId").toString());
        var loan=d.record("loans",loanId.toString(),u);
        // Same lock order as a normal return: training records, loan, incident, device.
        if(loan.get("contractId")!=null)d.one("SELECT id FROM training_contracts WHERE id=? FOR UPDATE",uuid(loan.get("contractId").toString()));
        d.one("SELECT id FROM equipment_loans WHERE id=? FOR UPDATE",loanId);
        d.lock("equipment_incidents",key,p);
        incident=d.record("incidents",id,u);loan=d.record("loans",loanId.toString(),u);
        if("RESOLVED".equals(incident.get("status")))throw conflict("Thiết bị của sự cố này đã được xác nhận thu hồi.");
        if(incident.get("approvalReference")!=null||incident.get("replacementRequestId")!=null)
            throw conflict("Sự cố đang được xử lý qua yêu cầu cấp lại hoặc đổi thiết bị.");
        Object technical=incident.get("technicalNote");
        if(technical==null||technical.toString().isBlank())throw conflict("Lưu đánh giá kỹ thuật trước khi xác nhận thu hồi.");
        boolean outstanding=loan.get("returnedAt")==null;
        if(outstanding&&!Boolean.TRUE.equals(p.get("receivedChecked")))throw invalid("receivedChecked","Chỉ xác nhận khi đã thực nhận thiết bị từ học viên.");
        String next=text(p,"assetStatus",20,true);
        if(!RECOVERED_ASSET_STATES.contains(next))throw invalid("assetStatus","Chọn tình trạng thiết bị sau thu hồi.");
        d.one("SELECT id FROM equipment_assets WHERE id=? FOR UPDATE",asset);
        String condition=technical.toString().length()>1000?technical.toString().substring(0,1000):technical.toString();
        if(outstanding){
            Object evidence=incident.get("evidence");
            d.jdbc.update("UPDATE equipment_loans SET returned_at=CURRENT_TIMESTAMP,return_status='RETURNED',return_condition=?,return_evidence=?,version=version+1 WHERE id=?",
                    condition,evidence==null||evidence.toString().isBlank()?"Theo đánh giá kỹ thuật sự cố":evidence.toString(),loanId);
        }
        d.jdbc.update("UPDATE equipment_assets SET status=?,asset_condition=?,version=version+1 WHERE id=?",next,condition.length()>500?condition.substring(0,500):condition,asset);
        d.jdbc.update("UPDATE equipment_incidents SET status='RESOLVED',version=version+1 WHERE id=?",key);
        return Map.of("screen","AssetIncidentDetail","id",key.toString(),"notice",
                "Đã xác nhận thu hồi thiết bị. "+("AVAILABLE".equals(next)?"Thiết bị đã nhập lại kho, sẵn sàng cấp phát.":"Thiết bị được chuyển sang bảo trì."));
    }
}
