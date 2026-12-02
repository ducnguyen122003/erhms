package com.erhms.workspace;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** The learner's course completion certificates, plus the public verification used by the QR code printed on them. */
@RestController
public class TrainingCertificatesController {
    private final WorkspaceService workspace;
    private final TrainingCertificates certificates;

    public TrainingCertificatesController(WorkspaceService workspace, TrainingCertificates certificates) {
        this.workspace = workspace;
        this.certificates = certificates;
    }

    @GetMapping("/api/workspace/certificates")
    public Map<String, Object> overview() {
        return certificates.overview(workspace.access(TrainingCertificates.SCREEN));
    }

    @GetMapping("/api/workspace/certificates/{id}")
    public Map<String, Object> certificate(@PathVariable String id) {
        return certificates.certificate(id, workspace.access(TrainingCertificates.SCREEN));
    }

    @GetMapping("/api/public/certificates/{code}")
    public Map<String, Object> verify(@PathVariable String code) {
        return certificates.verify(code);
    }
}
