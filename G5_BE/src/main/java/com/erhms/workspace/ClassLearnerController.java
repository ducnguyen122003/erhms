package com.erhms.workspace;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ClassLearnerController {
    private final WorkspaceService workspace;

    public ClassLearnerController(WorkspaceService workspace) {
        this.workspace = workspace;
    }

    @GetMapping("/api/workspace/classes/{classId}/students/{studentId}")
    public Map<String,Object> view(@PathVariable String classId,@PathVariable String studentId) {
        return workspace.classLearner(classId,studentId);
    }
}
