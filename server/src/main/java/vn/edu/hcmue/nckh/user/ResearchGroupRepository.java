package vn.edu.hcmue.nckh.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ResearchGroupRepository extends JpaRepository<ResearchGroup, Long> {
    List<ResearchGroup> findByOwnerUserIdOrderByCreatedAtDesc(Long ownerUserId);
}
