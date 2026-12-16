package vn.edu.hcmue.nckh.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    Optional<User> findByMssv(String mssv);
    boolean existsByEmail(String email);

    @Modifying
    @Query(value = """
            INSERT INTO users (email, full_name, role, trust_level, account_status, profile_self_declared, created_at, updated_at)
            VALUES (:email, :fullName, 'STUDENT', 1, 'ACTIVE', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (email) DO NOTHING
            """, nativeQuery = true)
    int insertStudentIfAbsent(@Param("email") String email, @Param("fullName") String fullName);
}
