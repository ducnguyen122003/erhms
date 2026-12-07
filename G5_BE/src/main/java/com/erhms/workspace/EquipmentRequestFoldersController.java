package com.erhms.workspace;

import com.erhms.admin.service.ScreenPermissionsService;
import com.erhms.user.entity.User;
import com.erhms.user.service.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
    private static final MediaType DOCX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    private final EquipmentRequestFolders folders;
    private final EquipmentWorkflows equipment;
    private final EquipmentHandoverDocuments documents;
    private final CurrentUser current;
    private final ScreenPermissionsService permissions;

    public EquipmentRequestFoldersController(EquipmentRequestFolders folders,EquipmentWorkflows equipment,EquipmentHandoverDocuments documents,CurrentUser current,
                                             ScreenPermissionsService permissions) {
        this.folders=folders;
        this.equipment=equipment;
        this.documents=documents;
        this.current=current;
        this.permissions=permissions;
    }

    @GetMapping
    public Map<String,Object> list(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page) {
        support();
        return folders.list(q,page);
    }

    @GetMapping("/handover-folders")
    public Map<String,Object> handoverFolders(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page) {
        support();
        return folders.handoverFolders(q,page);
    }

    @GetMapping("/other-requests")
    public Map<String,Object> otherRequests(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String status,
                                            @RequestParam(defaultValue="") String type,@RequestParam(defaultValue="0") int page) {
        return folders.otherRequests(q,status,type,page,support());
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

    @PostMapping("/{id}/handover-documents")
    public ResponseEntity<byte[]> handoverDocuments(@PathVariable String id,@RequestParam(defaultValue="") String q,
                                                    @RequestParam(defaultValue="HANDOVER") String stage,HttpServletRequest request) {
        User actor=support();
        permissions.require(actor,"AssetHandover");
        request.setAttribute("workflow.action","EQUIPMENT_HANDOVER_DOCUMENT_EXPORT");
        request.setAttribute("workflow.label","Tạo biên bản bàn giao thiết bị theo lớp");
        request.setAttribute("admin.targetId",id);
        return attachment(documents.export(id,q,stage,actor),MediaType.parseMediaType("application/zip"));
    }

    @PostMapping("/requests/{id}/handover-document")
    public ResponseEntity<byte[]> requestHandoverDocument(@PathVariable String id,HttpServletRequest request) {
        User actor=current.get();
        role(actor,"IT_SUPPORT");
        permissions.require(actor,"EquipmentRequestDetail_IT");
        permissions.require(actor,"AssetHandover");
        request.setAttribute("workflow.action","EQUIPMENT_HANDOVER_DOCUMENT_EXPORT");
        request.setAttribute("workflow.label","Tải biên bản bàn giao thiết bị theo yêu cầu");
        request.setAttribute("admin.targetId",id);
        return attachment(documents.exportRequest(id,actor),DOCX);
    }

    private static ResponseEntity<byte[]> attachment(EquipmentHandoverDocuments.ExportFile file,MediaType type) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.filename()).build().toString())
                .body(file.bytes());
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

    @PostMapping("/{id}/accept-requests")
    public Map<String,Object> acceptRequests(@PathVariable String id,@RequestBody Map<String,Object> input,HttpServletRequest request) {
        User actor=support();
        permissions.require(actor,"EquipmentRequestDetail_IT");
        request.setAttribute("workflow.action","EQUIPMENT_REQUEST_FOLDER_ACCEPT");
        request.setAttribute("workflow.label","Tiếp nhận các yêu cầu thiết bị đã chọn");
        request.setAttribute("admin.targetId",id);
        return equipment.acceptSelected(classKey(id),input,actor);
    }

    private User support() {
        User actor=current.get();
        role(actor,"IT_SUPPORT");
        permissions.require(actor,"ListEquipmentRequest_IT");
        return actor;
    }
}
