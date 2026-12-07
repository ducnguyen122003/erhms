package com.erhms.workspace;

import com.erhms.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/** Face registration, face check-in and end-of-course attendance statistics. */
@RestController
@RequestMapping("/api/workspace")
public class FaceAttendanceController {
    static final String ENROLLMENT = "FaceEnrollment";
    static final String CHECK_IN = "FaceAttendance";
    static final String REPORT = "AttendanceReport";
    static final String SESSION_ATTENDANCE = "ClassAttendance";
    static final String SELF_CHECK_IN = "StudentCheckIn";
    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final WorkspaceService workspace;
    private final FaceRecognitionService faces;
    private final AttendanceReportService reports;
    private final SelfCheckInService selfCheckIn;

    public FaceAttendanceController(WorkspaceService workspace, FaceRecognitionService faces, AttendanceReportService reports,
                                    SelfCheckInService selfCheckIn) {
        this.workspace = workspace;
        this.faces = faces;
        this.reports = reports;
        this.selfCheckIn = selfCheckIn;
    }

    // ----------------------------------------------------------------- registration

    @GetMapping("/face/students")
    @Transactional(readOnly = true)
    public Map<String, Object> students(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String status,
                                        @RequestParam(defaultValue = "") String classId, @RequestParam(defaultValue = "0") int page) {
        return faces.students(workspace.access(ENROLLMENT), q, status, classId, page);
    }

    @GetMapping("/face/students/{id}")
    @Transactional(readOnly = true)
    public Map<String, Object> student(@PathVariable String id, @RequestParam(required = false) UUID admissionId) {
        return faces.student(id, enrollmentActor(id, admissionId));
    }

    @PostMapping("/face/students/{id}/samples")
    @Transactional
    public Map<String, Object> addSamples(@PathVariable String id, @RequestParam(required = false) UUID admissionId,
                                           @RequestBody Map<String, Object> input, HttpServletRequest request) {
        User actor = enrollmentActor(id, admissionId);
        audit(request, ENROLLMENT, "Đăng ký mẫu khuôn mặt", id);
        return faces.addSamples(id, input, actor);
    }

    private User enrollmentActor(String studentId, UUID admissionId) {
        User actor = workspace.access(ENROLLMENT);
        if (admissionId != null) {
            workspace.access("ListAdmissionApplicationDetail");
            faces.requireAdmissionStudent(admissionId, studentId, actor);
        }
        return actor;
    }

    /** Registered face crops are shown on the registration screen and on the check-in kiosk. */
    @GetMapping("/face/samples/{id}/photo")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> photo(@PathVariable String id) {
        User viewer;
        try {
            viewer = workspace.access(ENROLLMENT);
        } catch (AccessDeniedException denied) {
            viewer = workspace.access(CHECK_IN);
        }
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(faces.photo(id, viewer));
    }

    // ----------------------------------------------------------------- check-in kiosk

    @GetMapping("/face/sessions")
    @Transactional(readOnly = true)
    public Map<String, Object> sessions(@RequestParam(defaultValue = "") String date) {
        return faces.sessions(workspace.access(CHECK_IN), date);
    }

    @GetMapping("/face/sessions/{id}")
    @Transactional(readOnly = true)
    public Map<String, Object> session(@PathVariable String id) {
        return faces.session(id, workspace.access(CHECK_IN));
    }

    @PostMapping("/face/sessions/{id}/check-in")
    @Transactional
    public Map<String, Object> checkIn(@PathVariable String id, @RequestBody Map<String, Object> input, HttpServletRequest request) {
        audit(request, CHECK_IN, "Điểm danh bằng khuôn mặt", id);
        return faces.checkIn(id, input, workspace.access(CHECK_IN));
    }

    // ----------------------------------------------------------------- daily session code (lecturer)

    @GetMapping("/face/sessions/{id}/code")
    @Transactional(readOnly = true)
    public Map<String, Object> code(@PathVariable String id) {
        return selfCheckIn.code(id, workspace.access(SESSION_ATTENDANCE));
    }

    @PostMapping("/face/sessions/{id}/code")
    @Transactional
    public Map<String, Object> ensureCode(@PathVariable String id, HttpServletRequest request) {
        audit(request, SESSION_ATTENDANCE, "Hiện mã điểm danh buổi học", id);
        return selfCheckIn.ensureCode(id, workspace.access(SESSION_ATTENDANCE), false);
    }

    @PostMapping("/face/sessions/{id}/code/regenerate")
    @Transactional
    public Map<String, Object> regenerateCode(@PathVariable String id, HttpServletRequest request) {
        audit(request, SESSION_ATTENDANCE, "Đổi mã điểm danh buổi học", id);
        return selfCheckIn.ensureCode(id, workspace.access(SESSION_ATTENDANCE), true);
    }

    // ----------------------------------------------------------------- learner self check-in

    @GetMapping("/self-check-in")
    @Transactional(readOnly = true)
    public Map<String, Object> selfOverview() {
        return selfCheckIn.overview(workspace.access(SELF_CHECK_IN));
    }

    @PostMapping("/self-check-in/code")
    @Transactional
    public Map<String, Object> selfVerify(@RequestBody Map<String, Object> input, HttpServletRequest request) {
        audit(request, SELF_CHECK_IN, "Học viên nhập mã điểm danh", null);
        return selfCheckIn.verify(input, workspace.access(SELF_CHECK_IN));
    }

    @PostMapping("/self-check-in")
    @Transactional
    public Map<String, Object> selfCheckIn(@RequestBody Map<String, Object> input, HttpServletRequest request) {
        audit(request, SELF_CHECK_IN, "Học viên tự điểm danh bằng khuôn mặt", null);
        return selfCheckIn.checkIn(input, workspace.access(SELF_CHECK_IN));
    }

    // ----------------------------------------------------------------- statistics

    @GetMapping("/attendance-report")
    @Transactional(readOnly = true)
    public Map<String, Object> classes(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page) {
        return reports.classes(workspace.access(REPORT), q, page);
    }

    @GetMapping("/attendance-report/{classId}")
    @Transactional(readOnly = true)
    public Map<String, Object> report(@PathVariable String classId) {
        return reports.report(classId, workspace.access(REPORT));
    }

    @GetMapping("/attendance-report/{classId}/export")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> export(@PathVariable String classId) {
        var file = reports.export(classId, workspace.access(REPORT));
        return ResponseEntity.ok().contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename(), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(file.content());
    }

    private static void audit(HttpServletRequest request, String code, String label, String target) {
        request.setAttribute("workflow.action", "WORKFLOW_" + code.toUpperCase(java.util.Locale.ROOT));
        request.setAttribute("workflow.label", label);
        if (target != null && target.length() <= 100) request.setAttribute("admin.targetId", target);
    }
}
