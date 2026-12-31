package vn.edu.hcmue.nckh.survey;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SurveyRepository extends JpaRepository<Survey, Long> {
    List<Survey> findAllByStatusOrderByCreatedAtDesc(String status);
    List<Survey> findAllByCreatorIdOrderByCreatedAtDesc(Long creatorId);
    List<Survey> findAllByCreatorIdOrderByUpdatedAtDescIdDesc(Long creatorId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Survey s WHERE s.id = :id")
    Optional<Survey> findByIdForUpdate(@Param("id") Long id);
}
