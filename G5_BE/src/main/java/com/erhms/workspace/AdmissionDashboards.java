package com.erhms.workspace;

import com.erhms.user.entity.User;
import java.util.*;
import org.springframework.stereotype.Service;
import static com.erhms.workspace.WorkflowData.*;

@Service
public class AdmissionDashboards {
    private final WorkflowData data;
    public AdmissionDashboards(WorkflowData data){this.data=data;}

    public Map<String,Object> list(User actor,String query,String status,int page,String tab,boolean canManage){
        role(actor,"HR");
        String queueStatus=switch(tab){
            case "appointments"->"DOCUMENT_APPOINTMENT";
            case "follow-up"->"NEEDS_COUNSELING";
            case "cancelled"->AdmissionDeletion.CANCELLED;
            default->"";
        };
        boolean intake="intake".equals(tab),dedicated=!queueStatus.isEmpty();
        boolean canForward=canManage&&!dedicated;
        var filters=List.of(filter("NEW","Mới tiếp nhận"),filter("NEEDS_COUNSELING","Cần tư vấn thêm"),
                        filter("DOCUMENT_APPOINTMENT","Hẹn nộp hồ sơ"),filter("DOCUMENTS_INCOMPLETE","Hồ sơ còn thiếu"),filter("NOT_PROCEEDING","Không tiếp tục đăng ký"),
                        filter("DOCUMENTS_COMPLETE","Đủ giấy tờ"),filter("FORWARDED","Đã chuyển học vụ"));
        boolean legacyStage=Set.of("PROFILE_PENDING","CONTRACTED","PROFILE_CREATED","CONTACTED").contains(status);
        if(!status.isEmpty()&&!legacyStage&&filters.stream().noneMatch(filter->status.equals(filter.get("value"))))throw invalid("status","Bộ lọc không thuộc dashboard này.");
        var args=new ArrayList<Object>();
        String searchCondition="";
        if(!query.isBlank()){
            searchCondition=" AND LOWER(COALESCE(full_name,'')||' '||COALESCE(email,'')||' '||COALESCE(phone,'')||' '||COALESCE(program_name,'')||' '||COALESCE(enrollment_course,'')) LIKE ? ESCAPE '!'";
            args.add("%"+query.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");
        }
        String scoped="SELECT * FROM ("+data.base("admissions",actor)+") dashboard WHERE 1=1"+searchCondition;
        var searchArgs=args.toArray();
        String selected=scoped;
        if(intake){
            // Cancelled dossiers have their own "Hồ sơ hủy" list.
            selected+=" AND status NOT IN ('DOCUMENT_APPOINTMENT','NEEDS_COUNSELING','NOT_PROCEEDING')";
            filters=filters.stream().filter(filter->!Set.of("DOCUMENT_APPOINTMENT","NEEDS_COUNSELING","NOT_PROCEEDING").contains(filter.get("value"))).toList();
        }
        if(dedicated){
            selected+=" AND status=?";args.add(queueStatus);
            filters=List.of();
        }else if("FORWARDED".equals(status))selected+=" AND forwarded_at IS NOT NULL";
        else if(!status.isEmpty()){
            String field=Set.of("DOCUMENTS_INCOMPLETE","DOCUMENTS_COMPLETE").contains(status)?"document_status":"status";
            selected+=" AND "+field+"=?";args.add(status);
            if("DOCUMENTS_COMPLETE".equals(status))selected+=" AND forwarded_at IS NULL";
        }
        long total=data.count("SELECT COUNT(*) FROM ("+selected+") selected",args.toArray());
        var pageArgs=new ArrayList<>(args);pageArgs.add(page*25);
        String dateOrder=switch(queueStatus){
            case "DOCUMENT_APPOINTMENT"->"document_due_on ASC NULLS LAST,";
            case "NEEDS_COUNSELING"->"appointment_at ASC NULLS LAST,";
            default->"";
        };
        var rows=data.rows(selected+" ORDER BY "+dateOrder+"created_date DESC,id LIMIT 25 OFFSET ?",pageArgs.toArray());
        for(var row:rows){
            row.put("canForward",canForward&&row.get("forwardedAt")==null&&"DOCUMENTS_COMPLETE".equals(row.get("documentStatus"))&&AdmissionProfiles.ENROLLMENT_COURSES.contains(Objects.toString(row.get("enrollmentCourse"),"")));
            row.put("canManageDocuments",canManage&&(AdmissionProfiles.canSubmit(row)||AdmissionProfiles.submitted(row)));
            row.put("canDelete",canManage&&AdmissionDeletion.deletable(row));
        }
        String metrics="COUNT(*) AS total_count,SUM(CASE WHEN status IN ('NEW','CONTACTED','NEEDS_COUNSELING') THEN 1 ELSE 0 END) AS first_count,SUM(CASE WHEN status='DOCUMENT_APPOINTMENT' THEN 1 ELSE 0 END) AS second_count,SUM(CASE WHEN document_status='DOCUMENTS_INCOMPLETE' THEN 1 ELSE 0 END) AS third_count";
        // Intake stats cover every active dossier of the queues, never the cancelled ones.
        var counts=data.one("SELECT "+metrics+" FROM ("+(intake?scoped+" AND status<>'"+AdmissionDeletion.CANCELLED+"'":selected)+") metrics",intake?searchArgs:args.toArray());
        var stats=List.of(metric("Tổng hồ sơ tiếp nhận",counts.get("totalCount")),
                metric("Cần tư vấn",counts.get("firstCount")),
                metric("Hẹn nộp hồ sơ",counts.get("secondCount")),
                metric("Cần bổ sung giấy tờ",counts.get("thirdCount")));
        var result=new LinkedHashMap<String,Object>();
        result.put("resource","admissions");result.put("phase","COUNSELING");result.put("items",rows);result.put("filters",filters);
        result.put("total",total);result.put("page",page);result.put("totalPages",(total+24)/25);result.put("canImport",!dedicated);result.put("canImportConsulted",canManage&&"appointments".equals(tab));result.put("canForward",canForward);result.put("canDelete",canManage&&"cancelled".equals(tab));result.put("canWrite",false);
        result.put("stats",stats);return result;
    }
    private static Map<String,String> filter(String value,String label){return Map.of("value",value,"label",label);}
    private static Map<String,Object> metric(String label,Object value){return Map.of("label",label,"value",value==null?0:value);}
}
