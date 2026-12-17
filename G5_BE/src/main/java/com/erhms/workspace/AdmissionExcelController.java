package com.erhms.workspace;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/workspace/admissions")
public class AdmissionExcelController {
    private final AdmissionExcelService service;
    private final AdmissionConsultedImportService consulted;

    public AdmissionExcelController(AdmissionExcelService service, AdmissionConsultedImportService consulted) {
        this.service = service;
        this.consulted = consulted;
    }

    @GetMapping("/import-template")
    public ResponseEntity<byte[]> template() {
        return workbook("mau-nhap-hoc-sinh.xlsx", service.template());
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> importFile(@RequestParam(value = "file", required = false) MultipartFile file, HttpServletRequest request) {
        request.setAttribute("workflow.action", "WORKFLOW_ADMISSIONS_IMPORT");
        request.setAttribute("workflow.label", "Nhập hồ sơ tư vấn từ Excel");
        int count = service.importFile(file);
        request.setAttribute("admin.changeNote", "Đã nhập " + count + " hồ sơ từ Excel");
        return Map.of("importedCount", count, "notice",
                "Đã nhập " + count + " hồ sơ học sinh từ Excel. Trạng thái: Mới tiếp nhận.");
    }

    /** Learners already counselled, with their course chosen: they skip the consultation step. */
    @GetMapping("/consulted/import-template")
    public ResponseEntity<byte[]> consultedTemplate() {
        return workbook("mau-nhap-hoc-vien-da-chot-khoa.xlsx", consulted.template());
    }

    @PostMapping(value = "/consulted/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> importConsulted(@RequestParam(value = "file", required = false) MultipartFile file, HttpServletRequest request) {
        request.setAttribute("workflow.action", "WORKFLOW_ADMISSIONS_CONSULTED_IMPORT");
        request.setAttribute("workflow.label", "Nhập học viên đã chốt khóa học từ Excel");
        int count = consulted.importFile(file);
        request.setAttribute("admin.changeNote", "Đã nhập " + count + " học viên đã chốt khóa học từ Excel");
        return Map.of("importedCount", count, "notice",
                "Đã nhập " + count + " học viên đã chốt khóa học vào Hẹn nộp hồ sơ. Tiếp theo: tải giấy tờ hồ sơ rồi tạo tài khoản học viên.");
    }

    private static ResponseEntity<byte[]> workbook(String filename, byte[] content) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(content);
    }
}
