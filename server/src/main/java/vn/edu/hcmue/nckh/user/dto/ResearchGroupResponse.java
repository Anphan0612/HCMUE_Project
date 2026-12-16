package vn.edu.hcmue.nckh.user.dto;

import vn.edu.hcmue.nckh.user.ResearchGroup;

import java.time.Instant;

public record ResearchGroupResponse(
        Long id,
        Long ownerUserId,
        boolean isOwner,
        String name,
        String majorName,
        Integer academicYear,
        String advisorName,
        String description,
        Instant createdAt,
        Instant updatedAt
) {
    public static ResearchGroupResponse from(ResearchGroup group, Long viewerUserId) {
        boolean owner = viewerUserId != null && viewerUserId.equals(group.getOwnerUserId());
        return new ResearchGroupResponse(
                group.getId(),
                group.getOwnerUserId(),
                owner,
                group.getName(),
                group.getMajorName(),
                group.getAcademicYear(),
                group.getAdvisorName(),
                group.getDescription(),
                group.getCreatedAt(),
                group.getUpdatedAt()
        );
    }
}
