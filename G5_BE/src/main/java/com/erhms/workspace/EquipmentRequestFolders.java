package com.erhms.workspace;

import com.erhms.user.entity.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static com.erhms.workspace.WorkflowData.invalid;
import static com.erhms.workspace.WorkflowData.uuid;

@Service
public class EquipmentRequestFolders {
    private static final int PAGE_SIZE=25;
    private static final Set<String> STATUSES=Set.of("NEW","ACCEPTED","PREPARING","READY","DELIVERED","REJECTED");
    static final String INITIAL_REQUEST="r.request_type='INITIAL'";
    static final String OTHER_REQUEST="(r.request_type IS NULL OR r.request_type<>'INITIAL')";
    private static final String HANDOVER_SCOPE="r.class_id IS NOT NULL AND r.student_id IS NOT NULL AND ";
    private static final String FOLDER_COLUMNS="""
            SELECT COALESCE(CAST(r.class_id AS VARCHAR),'unassigned') AS id,
                   COALESCE(c.code,'') AS class_code, COALESCE(c.name,'Chưa gắn lớp') AS class_name,
                   COUNT(*) AS total, COUNT(CASE WHEN r.status='NEW' THEN 1 END) AS pending,
                   COUNT(CASE WHEN r.status IN ('PREPARING','READY') THEN 1 END) AS accepted,
                   COUNT(CASE WHEN r.status='DELIVERED' THEN 1 END) AS delivered,
                   COUNT(CASE WHEN r.status='REJECTED' THEN 1 END) AS rejected,
                   COUNT(CASE WHEN r.handover_document_number IS NOT NULL THEN 1 END) AS documents,
                   MAX(r.created_at) AS created_at
            FROM equipment_requests r
            LEFT JOIN training_classes c ON c.id=r.class_id
            """;
    private static final String FOLDER_GROUP=" GROUP BY r.class_id,c.code,c.name";
    private static final String REQUEST_SEARCH=" AND LOWER(r.title||' '||COALESCE(r.student_name,'')||' '||COALESCE(r.student_code,'')||' '||COALESCE(r.class_code,'')) LIKE ? ESCAPE '!'";

    private final WorkflowData data;
    private final EquipmentWorkflows equipment;

    public EquipmentRequestFolders(WorkflowData data,EquipmentWorkflows equipment) {
        this.data=data;
        this.equipment=equipment;
    }

    @Transactional(readOnly=true)
    public Map<String,Object> list(String q,int page) {
        return folderList(q,page,INITIAL_REQUEST,false);
    }

    @Transactional(readOnly=true)
    public Map<String,Object> handoverFolders(String q,int page) {
        return folderList(q,page,HANDOVER_SCOPE+handoverStageCondition("ALL"),true);
    }

    private Map<String,Object> folderList(String q,int page,String scope,boolean handover) {
        validatePage(q,page);
        String grouped=FOLDER_COLUMNS;
        var args=new ArrayList<Object>();
        if(!q.isBlank()){
            grouped+="""
                    LEFT JOIN m_user student ON student.user_id=r.student_id
                    """+" WHERE "+scope+FOLDER_GROUP+"""
                     HAVING MAX(CASE WHEN LOWER(COALESCE(c.code,'')||' '||COALESCE(c.name,'')||' '||
                                  r.title||' '||COALESCE(student.full_name,'')) LIKE ? ESCAPE '!' THEN 1 ELSE 0 END)=1
                    """;
            args.add(searchPattern(q));
        }else grouped+=" WHERE "+scope+FOLDER_GROUP;
        String folders=" FROM ("+grouped+") folders";
        var metrics=data.one("""
                SELECT COUNT(*) AS folder_count,COALESCE(SUM(total),0) AS total,COALESCE(SUM(pending),0) AS pending,
                       COALESCE(SUM(accepted),0) AS accepted,COALESCE(SUM(delivered),0) AS delivered,
                       COALESCE(SUM(documents),0) AS documents
                """+folders,args.toArray());
        long total=((Number)metrics.get("folderCount")).longValue();
        var stats=handover?List.of(Map.of("label","Lớp có lượt bàn giao","value",total),
                Map.of("label","Chờ bàn giao","value",metrics.get("accepted")),
                Map.of("label","Đã bàn giao","value",metrics.get("delivered")),
                Map.of("label","Biên bản đã cấp số","value",metrics.get("documents"))):
                List.of(Map.of("label","Tổng yêu cầu cấp ban đầu","value",metrics.get("total")),
                Map.of("label","Chờ tiếp nhận","value",metrics.get("pending")),
                Map.of("label","Chờ bàn giao","value",metrics.get("accepted")),
                Map.of("label","Đã bàn giao","value",metrics.get("delivered")));
        args.add(PAGE_SIZE);
        args.add(PAGE_SIZE*page);
        var items=data.rows("SELECT folders.*"+folders+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?",args.toArray());
        return Map.of("items",items,"total",total,"page",page,"totalPages",pages(total),"stats",stats);
    }

    @Transactional(readOnly=true)
    public Map<String,Object> detail(String id,String q,String status,int page,User actor) {
        validatePage(q,page);
        if(!status.isBlank()&&!STATUSES.contains(status))throw invalid("status","Trạng thái không hợp lệ.");
        UUID classId=classKey(id);
        String classScope=(classId==null?"r.class_id IS NULL":"r.class_id=?")+" AND "+INITIAL_REQUEST;
        var args=new ArrayList<Object>();
        if(classId!=null)args.add(classId);
        var folder=data.one(FOLDER_COLUMNS+" WHERE "+classScope+FOLDER_GROUP,args.toArray());
        String requests=" FROM ("+data.base("requests",actor)+") r WHERE "+classScope;
        requests+=requestSearch(q,args);
        if(status.equals("ACCEPTED"))requests+=" AND r.status IN ('PREPARING','READY')";
        else if(!status.isBlank()){
            requests+=" AND r.status=?";
            args.add(status);
        }
        long total=data.count("SELECT COUNT(*)"+requests,args.toArray());
        args.add(PAGE_SIZE);
        args.add(PAGE_SIZE*page);
        var items=data.rows("SELECT r.*"+requests+" ORDER BY r.created_at DESC,r.id LIMIT ? OFFSET ?",args.toArray());
        return Map.of("folder",folder,"items",items,"total",total,"page",page,"totalPages",pages(total),
                "inventory",equipment.folderInventory(classId));
    }

    @Transactional(readOnly=true)
    public Map<String,Object> otherRequests(String q,String status,String type,int page,User actor) {
        validatePage(q,page);
        boolean awaitingPayment=status.equals("COMPENSATION_PAYMENT_PENDING");
        if(!status.isBlank()&&!awaitingPayment&&!STATUSES.contains(status))throw invalid("status","Trạng thái không hợp lệ.");
        if(!Set.of("","SUPPLEMENT","REPLACEMENT","LOST_REPLACEMENT","DAMAGED_EXCHANGE","LEGACY").contains(type))
            throw invalid("type","Loại yêu cầu không hợp lệ.");
        var args=new ArrayList<Object>();
        String requests=" FROM ("+data.base("requests",actor)+") r WHERE "+OTHER_REQUEST+requestSearch(q,args);
        if(type.equals("LEGACY"))requests+=" AND r.request_type IS NULL";
        else if(!type.isEmpty()){requests+=" AND r.request_type=?";args.add(type);}
        if(awaitingPayment)requests+=" AND r.compensation_payment_pending=TRUE";
        else if(status.equals("ACCEPTED"))requests+=" AND r.status IN ('PREPARING','READY')";
        else if(!status.isBlank()){requests+=" AND r.status=?";args.add(status);}
        long total=data.count("SELECT COUNT(*)"+requests,args.toArray());
        args.add(PAGE_SIZE*page);
        var items=data.rows("SELECT r.*"+requests+" ORDER BY r.created_at DESC,r.id LIMIT "+PAGE_SIZE+" OFFSET ?",args.toArray());
        return Map.of("items",items,"total",total,"page",page,"size",PAGE_SIZE,"totalPages",pages(total));
    }

    @Transactional(readOnly=true)
    public Map<String,Object> learners(String id,String q,String stage,int page,User actor) {
        validatePage(q,page);
        UUID classId=classKey(id);
        if(classId==null)throw invalid("id","Chọn thư mục lớp để xem học viên bàn giao.");
        String stageCondition=handoverStageCondition(stage);
        var folder=data.one(FOLDER_COLUMNS+" WHERE r.class_id=? AND "+HANDOVER_SCOPE+handoverStageCondition("ALL")+FOLDER_GROUP,classId);
        var args=new ArrayList<Object>();
        args.add(classId);
        String requests=" FROM ("+data.base("requests",actor)+") r WHERE r.class_id=? AND r.student_id IS NOT NULL AND "+stageCondition;
        var pageArgs=new ArrayList<>(args);
        String matching=requests+requestSearch(q,pageArgs);
        long total=data.count("SELECT COUNT(DISTINCT r.student_id)"+matching,pageArgs.toArray());
        pageArgs.add(PAGE_SIZE);
        pageArgs.add(PAGE_SIZE*page);
        var pageLearners=data.rows("SELECT r.student_id,MAX(r.created_at) AS latest"+matching
                +" GROUP BY r.student_id ORDER BY latest DESC,r.student_id LIMIT ? OFFSET ?",pageArgs.toArray());
        var items=learnerRequests(requests,args,pageLearners);
        return Map.of("folder",folder,"items",items,"total",total,"page",page,"size",PAGE_SIZE,"totalPages",pages(total));
    }

    private List<Map<String,Object>> learnerRequests(String scope,List<Object> args,List<Map<String,Object>> learners) {
        if(learners.isEmpty())return List.of();
        var grouped=new LinkedHashMap<Long,List<Map<String,Object>>>();
        for(var learner:learners)grouped.put(studentId(learner),new ArrayList<>());
        args.addAll(grouped.keySet());
        String placeholders=String.join(",",Collections.nCopies(learners.size(),"?"));
        var requests=data.rows("""
                SELECT r.*,(SELECT COUNT(*) FROM equipment_loans l WHERE l.request_id=r.id) AS delivered_quantity,
                  (SELECT l.id FROM equipment_loans l WHERE l.request_id=r.id
                   ORDER BY l.received_at DESC NULLS LAST,l.id DESC LIMIT 1) AS receipt_id
                """+scope+" AND r.student_id IN ("+placeholders+") ORDER BY r.created_at DESC,r.id",args.toArray());
        for(var request:requests)grouped.get(studentId(request)).add(request);
        return grouped.values().stream().filter(rows->!rows.isEmpty()).map(rows->{
            var first=rows.get(0);
            return Map.of("studentId",studentId(first),"studentName",Objects.toString(first.get("studentName"),""),
                    "studentCode",first.get("studentCode"),"requests",rows);
        }).toList();
    }

    private static long studentId(Map<String,Object> request) {
        return ((Number)request.get("studentId")).longValue();
    }

    static String handoverStageCondition(String stage) {
        return switch(stage){
            case "HANDOVER"->"r.status IN ('PREPARING','READY')";
            case "DELIVERED"->"r.status='DELIVERED'";
            case "ALL"->"r.status IN ('PREPARING','READY','DELIVERED')";
            default->throw invalid("stage","Giai đoạn bàn giao không hợp lệ.");
        };
    }

    static String requestSearch(String q,List<Object> args) {
        if(q.isBlank())return "";
        args.add(searchPattern(q));
        return REQUEST_SEARCH;
    }

    static UUID classKey(String id) {
        return id.equals("unassigned")?null:uuid(id);
    }

    static void validatePage(String q,int page) {
        if(q.length()>200||page<0||page>100000)throw invalid("filter","Bộ lọc không hợp lệ.");
    }

    private static long pages(long total) {
        return (total+PAGE_SIZE-1)/PAGE_SIZE;
    }

    private static String searchPattern(String q) {
        return "%"+q.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
    }
}
