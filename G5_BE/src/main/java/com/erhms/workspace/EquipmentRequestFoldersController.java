package com.erhms.workspace;

import com.erhms.admin.service.ScreenPermissionsService;
import com.erhms.user.entity.User;
import com.erhms.user.service.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static com.erhms.workspace.EquipmentRequestFolders.classKey;
import static com.erhms.workspace.WorkflowData.invalid;
import static com.erhms.workspace.WorkflowData.number;
import static com.erhms.workspace.WorkflowData.role;
import static com.erhms.workspace.WorkflowData.text;

@RestController
@RequestMapping("/api/workspace/equipment-request-folders")
public class EquipmentRequestFoldersController {
    private final EquipmentRequestFolders folders;
    private final EquipmentWorkflows equipment;
    private final CurrentUser current;
    private final ScreenPermissionsService permissions;

    public EquipmentRequestFoldersController(EquipmentRequestFolders folders,EquipmentWorkflows equipment,CurrentUser current,
                                             ScreenPermissionsService permissions) {
        this.folders=folders;
        this.equipment=equipment;
        this.current=current;
        this.permissions=permissions;
    }

    @GetMapping
    public Map<String,Object> list(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page) {
        support();
        return folders.list(q,page);
    }

    @GetMapping("/{id}")
    public Map<String,Object> detail(@PathVariable String id,@RequestParam(defaultValue="") String q,
                                     @RequestParam(defaultValue="") String status,@RequestParam(defaultValue="0") int page) {
        return folders.detail(id,q,status,page,support());
    }

    @GetMapping("/{id}/learners")
    public Map<String,Object> learners(@PathVariable String id,@RequestParam(defaultValue="") String q,
                                       @RequestParam(defaultValue="ALL") String stage,@RequestParam(defaultValue="0") int page) {
        return folders.learners(id,q,stage,page,support());
    }

    @PostMapping("/{id}/accept")
    public Map<String,Object> accept(@PathVariable String id,@RequestBody Map<String,Object> input,HttpServletRequest request) {
        User actor=support();
        permissions.require(actor,"EquipmentRequestDetail_IT");
        String token=text(input,"pendingToken",64,true);
        if(!token.matches("[0-9a-f]{64}"))throw invalid("pendingToken","Hãy tải lại thư mục lớp.");
        request.setAttribute("workflow.action","EQUIPMENT_REQUEST_FOLDER_ACCEPT");
        request.setAttribute("workflow.label","Tiếp nhận yêu cầu thiết bị theo lớp");
        request.setAttribute("admin.targetId",id);
        return equipment.acceptFolder(classKey(id),number(input,"pendingCount",0,Long.MAX_VALUE),token,actor);
    }

    private User support() {
        User actor=current.get();
        role(actor,"IT_SUPPORT");
        permissions.require(actor,"ListEquipmentRequest_IT");
        return actor;
    }
}
