package vn.edu.hcmue.nckh.infrastructure;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.edu.hcmue.nckh.auth.AuthCookieHelper;
import vn.edu.hcmue.nckh.user.User;
import vn.edu.hcmue.nckh.user.UserService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * S2-03 PostgreSQL 16 integration tests covering:
 * - Concurrent getOrCreateStudentUser against DB UNIQUE(email) & uq_users_email_lower without TX abort
 * - Zero inference of MSSV/faculty/major/academicYear from @student local-part
 * - Self-declared student profile GET/PUT behind session auth & SPA CSRF
 * - Owner-only CRUD enforcement on /api/groups/** (Zero-IDOR 403 ACCESS_DENIED)
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@TestPropertySource(properties = {
        "app.auth.allowed-email-domains=example.invalid",
        "spring.mail.host=mailpit.invalid",
        "app.mail.allowlist-enabled=false",
        "app.otp.resend-cooldown-seconds=0"
})
class ProfileAndGroupPostgreSqlIT {

    private static final Pattern OTP_REGEX = Pattern.compile("\\b(\\d{6})\\b");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserService userService;

    @MockitoBean
    private JavaMailSender mailSender;

    @BeforeEach
    void cleanTables() {
        reset(mailSender);
        jdbc.update("DELETE FROM research_groups WHERE owner_user_id IN (SELECT id FROM users WHERE email LIKE '%@example.invalid')");
        jdbc.update("DELETE FROM auth_sessions");
        jdbc.update("DELETE FROM otp_rate_limit_events");
        jdbc.update("DELETE FROM otps");
        jdbc.update("DELETE FROM users WHERE email LIKE '%@example.invalid'");
    }

    private Cookie fetchCsrfCookie() throws Exception {
        MvcResult res = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie xsrf = res.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrf).isNotNull();
        return xsrf;
    }

    private Cookie loginWithRealSpaCsrf(String email, String fullName) throws Exception {
        reset(mailSender);
        Cookie xsrf = fetchCsrfCookie();

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        mvc.perform(post("/api/auth/send-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());

        verify(mailSender, atLeastOnce()).send(captor.capture());
        Matcher matcher = OTP_REGEX.matcher(captor.getValue().getText());
        assertThat(matcher.find()).isTrue();
        String otp = matcher.group(1);

        MvcResult verifyRes = mvc.perform(post("/api/auth/verify-otp")
                        .cookie(xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otpCode\":\"" + otp + "\",\"fullName\":\"" + fullName + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        Cookie sessionCookie = verifyRes.getResponse().getCookie(AuthCookieHelper.SESSION_COOKIE_NAME);
        assertThat(sessionCookie).isNotNull();
        return sessionCookie;
    }

    @Test
    void concurrentGetOrCreateStudentUserSurvivesUniqueEmailConstraintWithoutInference() throws Exception {
        int threads = 8;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        String canonicalEmail = "49.01.104.056@example.invalid";

        try {
            List<Callable<Long>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final String emailVariant = (i % 2 == 0)
                        ? canonicalEmail
                        : "  49.01.104.056@EXAMPLE.INVALID ";
                final int index = i;
                tasks.add(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    User created = userService.getOrCreateStudentUser(emailVariant, "Sinh viên Đua " + index);
                    return created.getId();
                });
            }

            List<Future<Long>> futures = pool.invokeAll(tasks, 15, TimeUnit.SECONDS);
            Set<Long> returnedIds = new java.util.HashSet<>();
            for (Future<Long> future : futures) {
                Long id = future.get(10, TimeUnit.SECONDS);
                assertThat(id).isNotNull();
                returnedIds.add(id);
            }

            assertThat(returnedIds).hasSize(1);
        } finally {
            pool.shutdownNow();
        }

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM users WHERE email = ?",
                Integer.class,
                canonicalEmail
        );
        assertThat(count).isEqualTo(1);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT mssv, batch, academic_year, faculty_name, major_name, advisor_name, profile_self_declared FROM users WHERE email = ?",
                canonicalEmail
        );
        assertThat(row.get("mssv")).isNull();
        assertThat(row.get("batch")).isNull();
        assertThat(row.get("academic_year")).isNull();
        assertThat(row.get("faculty_name")).isNull();
        assertThat(row.get("major_name")).isNull();
        assertThat(row.get("advisor_name")).isNull();
        assertThat(row.get("profile_self_declared")).isEqualTo(true);
    }

    @Test
    void profileEndpointsRequireAuthAndCsrfAndPersistSelfDeclaredFields() throws Exception {
        mvc.perform(get("/api/users/me/profile"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        String email = "49.01.104.077@example.invalid";
        Cookie session = loginWithRealSpaCsrf(email, "Sinh viên Ban Đầu");

        // Missing CSRF header -> 403 CSRF_TOKEN_INVALID
        mvc.perform(put("/api/users/me/profile")
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Sinh viên Cập Nhật\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        Cookie xsrf = fetchCsrfCookie();

        // Invalid academicYear (> 6) -> 400 VALIDATION_ERROR
        mvc.perform(put("/api/users/me/profile")
                        .cookie(session, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Nguyễn Thị Hợp Lệ",
                                  "academicYear": 7
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        // Valid self-declared update (extraneous email field must be ignored cleanly)
        mvc.perform(put("/api/users/me/profile")
                        .cookie(session, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "attacker@example.invalid",
                                  "fullName": "  Nguyễn Thị Thu Hà  ",
                                  "mssv": "  49.01.104.077 ",
                                  "majorName": " Tâm lý học giáo dục ",
                                  "facultyName": " Khoa Khoa học Giáo dục ",
                                  "academicYear": 3,
                                  "advisorName": " TS. Phạm Minh Tuấn "
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.fullName").value("Nguyễn Thị Thu Hà"))
                .andExpect(jsonPath("$.data.mssv").value("49.01.104.077"))
                .andExpect(jsonPath("$.data.majorName").value("Tâm lý học giáo dục"))
                .andExpect(jsonPath("$.data.facultyName").value("Khoa Khoa học Giáo dục"))
                .andExpect(jsonPath("$.data.academicYear").value(3))
                .andExpect(jsonPath("$.data.advisorName").value("TS. Phạm Minh Tuấn"))
                .andExpect(jsonPath("$.data.profileSelfDeclared").value(true))
                .andExpect(jsonPath("$.data.identityNote").isNotEmpty());

        mvc.perform(get("/api/users/me/profile").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName").value("Nguyễn Thị Thu Hà"))
                .andExpect(jsonPath("$.data.majorName").value("Tâm lý học giáo dục"))
                .andExpect(jsonPath("$.data.advisorName").value("TS. Phạm Minh Tuấn"));

        mvc.perform(get("/api/auth/me").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.majorName").value("Tâm lý học giáo dục"))
                .andExpect(jsonPath("$.data.advisorName").value("TS. Phạm Minh Tuấn"))
                .andExpect(jsonPath("$.data.profileSelfDeclared").value(true));
    }

    @Test
    void groupCrudEnforcesOwnerOnlyAccessAndModification() throws Exception {
        Cookie xsrfUnauth = fetchCsrfCookie();
        mvc.perform(get("/api/groups"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mvc.perform(post("/api/groups")
                        .cookie(xsrfUnauth)
                        .header("X-XSRF-TOKEN", xsrfUnauth.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Nhóm chưa đăng nhập\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        Cookie sessionA = loginWithRealSpaCsrf("owner.group@example.invalid", "Chủ nhóm A");
        Cookie sessionB = loginWithRealSpaCsrf("other.user@example.invalid", "Người lạ B");

        Long userAId = jdbc.queryForObject(
                "SELECT id FROM users WHERE email = ?", Long.class, "owner.group@example.invalid");
        Long userBId = jdbc.queryForObject(
                "SELECT id FROM users WHERE email = ?", Long.class, "other.user@example.invalid");

        Cookie xsrf = fetchCsrfCookie();

        // User A creates group even if client attempts to pass different ownerUserId
        MvcResult createRes = mvc.perform(post("/api/groups")
                        .cookie(sessionA, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerUserId": %d,
                                  "name": "Nhóm NCKH Tâm lý học đường",
                                  "majorName": "Tâm lý học",
                                  "academicYear": 3,
                                  "advisorName": "TS. Nguyễn Lan Anh",
                                  "description": "Đề tài khảo sát sức khỏe tinh thần sinh viên"
                                }
                                """.formatted(userBId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.ownerUserId").value(userAId))
                .andExpect(jsonPath("$.data.isOwner").value(true))
                .andExpect(jsonPath("$.data.name").value("Nhóm NCKH Tâm lý học đường"))
                .andReturn();

        Long groupId = jdbc.queryForObject(
                "SELECT id FROM research_groups WHERE owner_user_id = ?", Long.class, userAId);
        assertThat(createRes.getResponse().getContentAsString()).contains("\"id\":" + groupId);

        // User B cannot list, inspect, update, or delete User A's group
        mvc.perform(get("/api/groups").cookie(sessionB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        mvc.perform(get("/api/groups/" + groupId).cookie(sessionB))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mvc.perform(put("/api/groups/" + groupId)
                        .cookie(sessionB, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Nhóm bị chiếm quyền\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mvc.perform(delete("/api/groups/" + groupId)
                        .cookie(sessionB, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Confirm DB record remains untouched
        String persistedName = jdbc.queryForObject(
                "SELECT name FROM research_groups WHERE id = ?", String.class, groupId);
        assertThat(persistedName).isEqualTo("Nhóm NCKH Tâm lý học đường");

        // Owner A updates group
        mvc.perform(put("/api/groups/" + groupId)
                        .cookie(sessionA, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Nhóm NCKH Tâm lý học đường (Cập nhật)",
                                  "majorName": "Khoa học Giáo dục",
                                  "academicYear": 4,
                                  "advisorName": "PGS.TS Trần Văn Hùng",
                                  "description": "Phiên bản mở rộng mẫu"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Nhóm NCKH Tâm lý học đường (Cập nhật)"))
                .andExpect(jsonPath("$.data.academicYear").value(4));

        // Owner A deletes group
        mvc.perform(delete("/api/groups/" + groupId)
                        .cookie(sessionA, xsrf)
                        .header("X-XSRF-TOKEN", xsrf.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true))
                .andExpect(jsonPath("$.data.id").value(groupId));

        mvc.perform(get("/api/groups/" + groupId).cookie(sessionA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("GROUP_NOT_FOUND"));
    }
}
