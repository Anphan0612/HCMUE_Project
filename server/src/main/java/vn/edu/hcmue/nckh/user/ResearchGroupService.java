package vn.edu.hcmue.nckh.user;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.user.dto.UpsertResearchGroupRequest;

import java.time.Instant;
import java.util.List;

@Service
public class ResearchGroupService {

    private final ResearchGroupRepository groupRepository;

    public ResearchGroupService(ResearchGroupRepository groupRepository) {
        this.groupRepository = groupRepository;
    }

    @Transactional(readOnly = true)
    public List<ResearchGroup> listOwnedBy(User currentUser) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        return groupRepository.findByOwnerUserIdOrderByCreatedAtDesc(principal.getId());
    }

    @Transactional(readOnly = true)
    public ResearchGroup getOwnedById(User currentUser, Long groupId) {
        return loadOwnedGroup(currentUser, groupId);
    }

    @Transactional
    public ResearchGroup create(User currentUser, UpsertResearchGroupRequest request) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        ResearchGroup group = new ResearchGroup();
        group.setOwnerUserId(principal.getId());
        Instant now = Instant.now();
        group.setCreatedAt(now);
        group.setUpdatedAt(now);
        applyGroupFields(group, request);
        return groupRepository.saveAndFlush(group);
    }

    @Transactional
    public ResearchGroup update(User currentUser, Long groupId, UpsertResearchGroupRequest request) {
        ResearchGroup group = loadOwnedGroup(currentUser, groupId);
        applyGroupFields(group, request);
        group.setUpdatedAt(Instant.now());
        return groupRepository.saveAndFlush(group);
    }

    @Transactional
    public void delete(User currentUser, Long groupId) {
        ResearchGroup group = loadOwnedGroup(currentUser, groupId);
        groupRepository.delete(group);
    }

    private ResearchGroup loadOwnedGroup(User currentUser, Long groupId) {
        User principal = PrincipalAssertions.requireAuthenticated(currentUser);
        ResearchGroup group = groupRepository.findById(groupId)
                .orElseThrow(() -> new BusinessException(
                        "Không tìm thấy nhóm nghiên cứu",
                        HttpStatus.NOT_FOUND,
                        "GROUP_NOT_FOUND"
                ));
        PrincipalAssertions.requireSameUser(principal, group.getOwnerUserId());
        return group;
    }

    private void applyGroupFields(ResearchGroup group, UpsertResearchGroupRequest request) {
        String normalizedName = UserService.trimToNull(request.name());
        if (normalizedName == null || normalizedName.length() < 2) {
            throw new BusinessException(
                    "Tên nhóm nghiên cứu phải có ít nhất 2 ký tự",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        group.setName(normalizedName);
        group.setMajorName(UserService.trimToNull(request.majorName()));
        group.setAcademicYear(request.academicYear());
        group.setAdvisorName(UserService.trimToNull(request.advisorName()));
        group.setDescription(UserService.trimToNull(request.description()));
    }
}
