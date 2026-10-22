package vn.edu.hcmue.nckh.survey;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SurveyRepository extends JpaRepository<Survey, Long> {
    List<Survey> findAllByStatusOrderByCreatedAtDesc(String status);
    List<Survey> findAllByCreatorIdOrderByCreatedAtDesc(Long creatorId);
}
