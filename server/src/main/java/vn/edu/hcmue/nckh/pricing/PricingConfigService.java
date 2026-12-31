package vn.edu.hcmue.nckh.pricing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.admin.AuditLogService;
import vn.edu.hcmue.nckh.admin.dto.PagedResponse;
import vn.edu.hcmue.nckh.auth.PrincipalAssertions;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.pricing.dto.PricingConfigResponse;
import vn.edu.hcmue.nckh.pricing.dto.PublicPricingConfigResponse;
import vn.edu.hcmue.nckh.pricing.dto.UpdatePricingConfigRequest;
import vn.edu.hcmue.nckh.user.User;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Append-only versioned pricing configuration service.
 * Serializes updates with a PostgreSQL transaction-scoped advisory lock and
 * records PRICING_CONFIG_UPDATED audit logs atomically in the same transaction.
 */
@Service
public class PricingConfigService {

    private static final String PRICING_WRITE_LOCK_KEY = "hcmue_pricing_config_write";
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MIN_REASON_LENGTH = 3;
    private static final int MAX_REASON_LENGTH = 500;

    private final JdbcTemplate jdbcTemplate;
    private final PricingEngine pricingEngine;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;

    public PricingConfigService(
            JdbcTemplate jdbcTemplate,
            PricingEngine pricingEngine,
            AuditLogService auditLogService,
            ObjectMapper objectMapper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.pricingEngine = pricingEngine;
        this.auditLogService = auditLogService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public PricingConfigRecord getActiveConfigRecord() {
        List<PricingConfigRecord> rows = jdbcTemplate.query(
                """
                SELECT pc.id, pc.version, pc.is_active, pc.currency_code,
                       pc.tier_s_max_minutes, pc.tier_m_max_minutes, pc.tier_l_max_minutes,
                       pc.price_s_vnd, pc.price_m_vnd, pc.price_l_vnd,
                       pc.reward_rate_bps, pc.rounding_mode, pc.change_reason,
                       pc.created_by, u.email AS created_by_email, pc.created_at
                FROM pricing_configs pc
                LEFT JOIN users u ON u.id = pc.created_by
                WHERE pc.is_active = TRUE
                LIMIT 1
                """,
                this::mapRow
        );
        if (rows.isEmpty()) {
            throw new BusinessException(
                    "Chưa tìm thấy cấu hình bảng giá đang áp dụng.",
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "PRICING_CONFIG_MISSING"
            );
        }
        return rows.get(0);
    }

    @Transactional(readOnly = true)
    public PricingConfigResponse getActiveConfig() {
        return PricingConfigResponse.from(getActiveConfigRecord(), pricingEngine);
    }

    /**
     * Returns active pricing parameters for authenticated STUDENT/LECTURER users
     * without joining users or exposing admin identity / audit notes.
     */
    @Transactional(readOnly = true)
    public PublicPricingConfigResponse getPublicActiveConfig() {
        List<PricingConfigRecord> rows = jdbcTemplate.query(
                """
                SELECT pc.id, pc.version, pc.is_active, pc.currency_code,
                       pc.tier_s_max_minutes, pc.tier_m_max_minutes, pc.tier_l_max_minutes,
                       pc.price_s_vnd, pc.price_m_vnd, pc.price_l_vnd,
                       pc.reward_rate_bps, pc.rounding_mode,
                       NULL::varchar AS change_reason,
                       NULL::bigint AS created_by,
                       NULL::varchar AS created_by_email,
                       NULL::timestamptz AS created_at
                FROM pricing_configs pc
                WHERE pc.is_active = TRUE
                LIMIT 1
                """,
                this::mapRow
        );
        if (rows.isEmpty()) {
            throw new BusinessException(
                    "Chưa tìm thấy cấu hình bảng giá đang áp dụng.",
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "PRICING_CONFIG_MISSING"
            );
        }
        return PublicPricingConfigResponse.from(rows.get(0), pricingEngine);
    }

    @Transactional(readOnly = true)
    public PricingQuote quoteForActiveConfig(int durationMinutes, int targetResponses) {
        return pricingEngine.calculateQuote(getActiveConfigRecord(), durationMinutes, targetResponses);
    }

    @Transactional
    public PricingConfigResponse updateActiveConfig(
            User currentUser,
            UpdatePricingConfigRequest request,
            String clientIp
    ) {
        User admin = PrincipalAssertions.requireAdmin(currentUser);
        String trimmedReason = requireReason(request.reason());
        validatePrices(request.priceSVnd(), request.priceMVnd(), request.priceLVnd());
        validateRewardRateBps(request.rewardRateBps());

        acquireWriteLock();

        PricingConfigRecord current = getActiveConfigRecord();

        int tierSMax = request.tierSMaxMinutes() != null ? request.tierSMaxMinutes() : current.tierSMaxMinutes();
        int tierMMax = request.tierMMaxMinutes() != null ? request.tierMMaxMinutes() : current.tierMMaxMinutes();
        int tierLMax = request.tierLMaxMinutes() != null ? request.tierLMaxMinutes() : current.tierLMaxMinutes();
        validateTierCutoffs(tierSMax, tierMMax, tierLMax);

        int nextVersion = Math.addExact(current.version(), 1);

        jdbcTemplate.update(
                "UPDATE pricing_configs SET is_active = FALSE WHERE id = ?",
                current.id()
        );

        record InsertedMeta(Long id, Instant createdAt) {}
        InsertedMeta inserted = jdbcTemplate.queryForObject(
                """
                INSERT INTO pricing_configs (
                    version, is_active, currency_code,
                    tier_s_max_minutes, tier_m_max_minutes, tier_l_max_minutes,
                    price_s_vnd, price_m_vnd, price_l_vnd,
                    reward_rate_bps, rounding_mode, change_reason, created_by, created_at
                )
                VALUES (?, TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, clock_timestamp())
                RETURNING id, created_at
                """,
                (rs, rowNum) -> {
                    Timestamp createdAt = rs.getTimestamp("created_at");
                    return new InsertedMeta(rs.getLong("id"), createdAt == null ? null : createdAt.toInstant());
                },
                nextVersion,
                PricingEngine.CURRENCY_VND,
                tierSMax,
                tierMMax,
                tierLMax,
                request.priceSVnd(),
                request.priceMVnd(),
                request.priceLVnd(),
                request.rewardRateBps(),
                PricingEngine.ROUNDING_HALF_UP_1_VND,
                trimmedReason,
                admin.getId()
        );

        if (inserted == null) {
            throw new IllegalStateException("Failed to persist new pricing_configs version");
        }

        PricingConfigRecord newRecord = new PricingConfigRecord(
                inserted.id(),
                nextVersion,
                true,
                PricingEngine.CURRENCY_VND,
                tierSMax,
                tierMMax,
                tierLMax,
                request.priceSVnd(),
                request.priceMVnd(),
                request.priceLVnd(),
                request.rewardRateBps(),
                PricingEngine.ROUNDING_HALF_UP_1_VND,
                trimmedReason,
                admin.getId(),
                admin.getEmail(),
                inserted.createdAt()
        );

        String metadataJson = buildAuditMetadata(current, newRecord);
        auditLogService.record(
                "PRICING_CONFIG_UPDATED",
                admin.getId(),
                null,
                trimmedReason,
                clientIp,
                metadataJson
        );

        return PricingConfigResponse.from(newRecord, pricingEngine);
    }

    @Transactional(readOnly = true)
    public PagedResponse<PricingConfigResponse> listConfigHistory(int page, int size) {
        int safePage = Math.max(0, Math.min(page, 100_000));
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        long offset = (long) safePage * safeSize;

        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM pricing_configs", Long.class);
        long totalElements = total == null ? 0L : total;

        List<PricingConfigResponse> items = jdbcTemplate.query(
                """
                SELECT pc.id, pc.version, pc.is_active, pc.currency_code,
                       pc.tier_s_max_minutes, pc.tier_m_max_minutes, pc.tier_l_max_minutes,
                       pc.price_s_vnd, pc.price_m_vnd, pc.price_l_vnd,
                       pc.reward_rate_bps, pc.rounding_mode, pc.change_reason,
                       pc.created_by, u.email AS created_by_email, pc.created_at
                FROM pricing_configs pc
                LEFT JOIN users u ON u.id = pc.created_by
                ORDER BY pc.version DESC
                LIMIT ? OFFSET ?
                """,
                this::mapRow,
                safeSize,
                offset
        ).stream().map(record -> PricingConfigResponse.from(record, pricingEngine)).toList();

        int totalPages = totalElements == 0L ? 0 : (int) ((totalElements + safeSize - 1L) / safeSize);
        return new PagedResponse<>(items, safePage, safeSize, totalElements, totalPages);
    }

    private void acquireWriteLock() {
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> {
                    rs.next();
                    return null;
                },
                PRICING_WRITE_LOCK_KEY
        );
    }

    private PricingConfigRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long createdByVal = rs.getLong("created_by");
        Long createdBy = rs.wasNull() ? null : createdByVal;
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new PricingConfigRecord(
                rs.getLong("id"),
                rs.getInt("version"),
                rs.getBoolean("is_active"),
                rs.getString("currency_code"),
                rs.getInt("tier_s_max_minutes"),
                rs.getInt("tier_m_max_minutes"),
                rs.getInt("tier_l_max_minutes"),
                rs.getLong("price_s_vnd"),
                rs.getLong("price_m_vnd"),
                rs.getLong("price_l_vnd"),
                rs.getInt("reward_rate_bps"),
                rs.getString("rounding_mode"),
                rs.getString("change_reason"),
                createdBy,
                rs.getString("created_by_email"),
                createdAt == null ? null : createdAt.toInstant()
        );
    }

    private String buildAuditMetadata(PricingConfigRecord prev, PricingConfigRecord next) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("previousVersion", prev.version());
        meta.put("newVersion", next.version());
        meta.put("previousPriceSVnd", prev.priceSVnd());
        meta.put("newPriceSVnd", next.priceSVnd());
        meta.put("previousPriceMVnd", prev.priceMVnd());
        meta.put("newPriceMVnd", next.priceMVnd());
        meta.put("previousPriceLVnd", prev.priceLVnd());
        meta.put("newPriceLVnd", next.priceLVnd());
        meta.put("previousRewardRateBps", prev.rewardRateBps());
        meta.put("newRewardRateBps", next.rewardRateBps());
        meta.put("previousTierSMaxMinutes", prev.tierSMaxMinutes());
        meta.put("newTierSMaxMinutes", next.tierSMaxMinutes());
        meta.put("previousTierMMaxMinutes", prev.tierMMaxMinutes());
        meta.put("newTierMMaxMinutes", next.tierMMaxMinutes());
        meta.put("previousTierLMaxMinutes", prev.tierLMaxMinutes());
        meta.put("newTierLMaxMinutes", next.tierLMaxMinutes());
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize pricing audit metadata", ex);
        }
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < MIN_REASON_LENGTH || trimmed.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(
                    "Lý do cập nhật bảng giá phải từ 3 đến 500 ký tự.",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR"
            );
        }
        return trimmed;
    }

    private static void validatePrices(long priceS, long priceM, long priceL) {
        if (priceS < PricingEngine.MIN_TIER_PRICE_VND || priceS > PricingEngine.MAX_TIER_PRICE_VND
                || priceM < PricingEngine.MIN_TIER_PRICE_VND || priceM > PricingEngine.MAX_TIER_PRICE_VND
                || priceL < PricingEngine.MIN_TIER_PRICE_VND || priceL > PricingEngine.MAX_TIER_PRICE_VND) {
            throw new BusinessException(
                    "Đơn giá mỗi bậc phải từ 1đ đến 10.000.000đ.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PRICING_CONFIG"
            );
        }
        if (priceS > priceM || priceM > priceL) {
            throw new BusinessException(
                    "Đơn giá phải tăng dần hoặc bằng nhau theo bậc S ≤ M ≤ L.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PRICING_CONFIG"
            );
        }
    }

    private static void validateRewardRateBps(int rewardRateBps) {
        if (rewardRateBps < 0 || rewardRateBps > PricingEngine.BPS_DENOMINATOR) {
            throw new BusinessException(
                    "Tỷ lệ thưởng phải nằm trong khoảng 0 đến 10000 basis points (0%–100%).",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PRICING_CONFIG"
            );
        }
    }

    private static void validateTierCutoffs(int tierSMax, int tierMMax, int tierLMax) {
        if (tierLMax > PricingEngine.MAX_SUPPORTED_DURATION_MINUTES) {
            throw new BusinessException(
                    "Chưa hỗ trợ mở rộng thời lượng vượt quá 20 phút khi chưa có chính sách giá tương ứng.",
                    HttpStatus.BAD_REQUEST,
                    "DURATION_NOT_SUPPORTED"
            );
        }
        if (tierSMax < 1 || tierSMax >= tierMMax || tierMMax >= tierLMax) {
            throw new BusinessException(
                    "Mốc thời lượng phải thỏa mãn 1 ≤ S < M < L ≤ 20 phút.",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_PRICING_CONFIG"
            );
        }
    }
}
