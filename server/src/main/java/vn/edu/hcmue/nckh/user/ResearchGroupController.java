package vn.edu.hcmue.nckh.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.dto.ApiResponse;
import vn.edu.hcmue.nckh.user.dto.ResearchGroupResponse;
import vn.edu.hcmue.nckh.user.dto.UpsertResearchGroupRequest;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/groups")
@Tag(name = "Research Groups", description = "Quản lý nhóm nghiên cứu khoa học (chỉ chủ sở hữu được xem/sửa/xóa)")
public class ResearchGroupController {

    private final ResearchGroupService groupService;

    public ResearchGroupController(ResearchGroupService groupService) {
        this.groupService = groupService;
    }

    @GetMapping
    @Operation(summary = "Lấy danh sách nhóm nghiên cứu do người dùng hiện tại sở hữu")
    public ResponseEntity<ApiResponse<List<ResearchGroupResponse>>> listMyGroups(
            @AuthenticationPrincipal User currentUser
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        List<ResearchGroupResponse> groups = groupService.listOwnedBy(principal)
                .stream()
                .map(group -> ResearchGroupResponse.from(group, principal.getId()))
                .toList();
        return ResponseEntity.ok(ApiResponse.ok(groups));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Lấy chi tiết nhóm nghiên cứu thuộc quyền sở hữu của người dùng hiện tại")
    public ResponseEntity<ApiResponse<ResearchGroupResponse>> getGroup(
            @AuthenticationPrincipal User currentUser,
            @PathVariable Long id
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        ResearchGroup group = groupService.getOwnedById(principal, id);
        return ResponseEntity.ok(ApiResponse.ok(ResearchGroupResponse.from(group, principal.getId())));
    }

    @PostMapping
    @Operation(summary = "Tạo mới nhóm nghiên cứu với chủ sở hữu lấy từ phiên đăng nhập")
    public ResponseEntity<ApiResponse<ResearchGroupResponse>> createGroup(
            @AuthenticationPrincipal User currentUser,
            @Valid @RequestBody UpsertResearchGroupRequest request
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        ResearchGroup created = groupService.create(principal, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(
                        ResearchGroupResponse.from(created, principal.getId()),
                        "Đã tạo nhóm nghiên cứu mới."
                ));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Cập nhật nhóm nghiên cứu (chỉ chủ sở hữu)")
    public ResponseEntity<ApiResponse<ResearchGroupResponse>> updateGroup(
            @AuthenticationPrincipal User currentUser,
            @PathVariable Long id,
            @Valid @RequestBody UpsertResearchGroupRequest request
    ) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        ResearchGroup updated = groupService.update(principal, id, request);
        return ResponseEntity.ok(ApiResponse.ok(
                ResearchGroupResponse.from(updated, principal.getId()),
                "Đã cập nhật thông tin nhóm nghiên cứu."
        ));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Xóa nhóm nghiên cứu (chỉ chủ sở hữu)")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deleteGroup(
            @AuthenticationPrincipal User currentUser,
            @PathVariable Long id
    ) {
        groupService.delete(currentUser, id);
        return ResponseEntity.ok(ApiResponse.ok(
                Map.of("deleted", true, "id", id),
                "Đã xóa nhóm nghiên cứu."
        ));
    }
}
