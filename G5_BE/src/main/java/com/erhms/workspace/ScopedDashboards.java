package com.erhms.workspace;

import com.erhms.dashboard.dto.DashboardView;
import com.erhms.dashboard.dto.DashboardView.*;
import com.erhms.user.entity.User;
import org.springframework.stereotype.Service;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.function.Function;

/** Dashboard summaries use the same ownership predicates as the corresponding screens. */
@Service
public class ScopedDashboards {
    final WorkflowData d;static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    public ScopedDashboards(WorkflowData d){this.d=d;}
    String scope(String resource,User user){return "("+d.base(resource,user)+") records";}
    long count(String resource,User user,String condition,Object...args){return d.count("SELECT COUNT(*) FROM "+scope(resource,user)+" WHERE "+condition,args);}
    Metric metric(String key,String label,Number value,String unit){return new Metric(key,label,value,unit,"Trong phạm vi được phân công","green");}
    Task task(String key,String label,long count){return new Task(key,label,"Kiểm tra hồ sơ được giao",count,"amber");}
    Panel panel(String key,String title,List<String> columns,List<Map<String,Object>> rows,Function<Map<String,Object>,List<String>> cells){return new Panel(key,title,"Dữ liệu theo quyền và phạm vi được phân công.",columns,rows.stream().map(r->new Row(r.get("id").toString(),cells.apply(r),s(r,"status"),"neutral",null)).toList());}
    static String s(Map<String,Object> row,String key){return Objects.toString(row.get(key),"");}
    List<Map<String,Object>> recent(String resource,User user,String condition,String order){return d.rows("SELECT * FROM "+scope(resource,user)+" WHERE "+condition+" ORDER BY "+order+" LIMIT 6");}
    OffsetDateTime at(LocalDate day){return day.atStartOfDay(ZONE).toOffsetDateTime();}
    Chart chart(User u,String resource,String timeColumn,String condition,String title){
        List<Point> points=new ArrayList<>();LocalDate today=LocalDate.now(ZONE);
        for(int i=6;i>=0;i--){LocalDate day=today.minusDays(i);points.add(new Point(day.format(DateTimeFormatter.ofPattern("dd/MM")),count(resource,u,condition+" AND "+timeColumn+">=? AND "+timeColumn+"<?",at(day),at(day.plusDays(1)))));}
        return new Chart(title,"Dữ liệu trong phạm vi phân công theo ngày.",points);
    }
    public DashboardView manager(User u){
        String records=scope("classes",u);
        String enrollmentJoin="training_enrollments e JOIN m_user student ON student.user_id=e.student_id AND student.role_id=3";
        String activeLearner="e.class_id=records.id AND e.status='ACTIVE' AND "
                +WorkflowData.classRosterScope(u,"records","e.student_id","e.contract_id");
        long classes=d.count("SELECT COUNT(*) FROM "+records+" WHERE status='ACTIVE'");
        long students=d.count("SELECT COUNT(DISTINCT e.student_id) FROM "+records+", "+enrollmentJoin
                +" WHERE records.status='ACTIVE' AND "+activeLearner);
        var rows=d.rows("SELECT records.id,records.name,records.course_name,records.lecturer_name,"
                +"(SELECT COUNT(*) FROM "+enrollmentJoin+" WHERE "+activeLearner+") AS active_students FROM "+records
                +" WHERE status='ACTIVE' ORDER BY starts_on DESC NULLS LAST,code LIMIT 6");
        var activeClasses=new Panel("classes","Lớp đang hoạt động","",
                List.of("Lớp học","Khóa học","Giảng viên","Học viên đang học"),
                rows.stream().map(row->new Row(s(row,"id"),
                        List.of(s(row,"name"),s(row,"courseName"),s(row,"lecturerName"),s(row,"activeStudents")),
                        "",null,null)).toList());
        return new DashboardView("MANAGER",Instant.now(),
                List.of(metric("classes","Lớp đang hoạt động",classes,""),metric("students","Học viên đang học",students,"")),
                List.of(),List.of(activeClasses),List.of(),null,null);
    }
    public DashboardView hr(User u){
        LocalDate today=LocalDate.now(ZONE),week=today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        long registrations=count("admissions",u,"created_date>=? AND created_date<?",at(week),at(week.plusWeeks(1))),consulting=count("admissions",u,"status IN ('NEEDS_COUNSELING','DOCUMENT_APPOINTMENT')"),contacted=count("admissions",u,"status='NEEDS_COUNSELING'"),fresh=count("admissions",u,"status='NEW'"),appointments=count("admissions",u,"status='DOCUMENT_APPOINTMENT' AND document_due_on=?",today);
        var applications=panel("registrations","Đăng ký tư vấn mới từ website",List.of("Người đăng ký","Khóa quan tâm","Điện thoại / email","Ngày đăng ký"),recent("admissions",u,"1=1","created_date DESC"),r->List.of(s(r,"fullName"),s(r,"programName"),s(r,"phone")+" · "+s(r,"email"),s(r,"createdDate")));
        return new DashboardView("HR",Instant.now(),List.of(metric("registrations","Đăng ký mới tuần này",registrations,""),metric("consulting","Đang tư vấn",consulting,""),metric("contacted","Cần tư vấn thêm",contacted,"")),List.of(metric("fresh","Tiếp nhận",fresh,""),metric("consulting","Tư vấn",consulting,""),metric("contacted","Cần tư vấn thêm",contacted,"")),List.of(applications),List.of(task("appointments","Lịch hẹn nộp hồ sơ hôm nay",appointments),task("contacted","Hồ sơ cần tư vấn thêm",contacted),task("fresh","Đăng ký mới cần tiếp nhận",fresh)),chart(u,"admissions","created_date","1=1","Đăng ký tư vấn trong tuần"),null);
    }
}
