package vn.edu.hcmue.nckh.trust;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface WhitelistStudentRepository extends JpaRepository<WhitelistStudent, Long> {
    Optional<WhitelistStudent> findByMssv(String mssv);
}
