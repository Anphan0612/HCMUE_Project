package vn.edu.hcmue.nckh.trust;

import org.springframework.stereotype.Service;
import vn.edu.hcmue.nckh.user.NameNormalizer;
import vn.edu.hcmue.nckh.user.User;

import java.util.Optional;

@Service
public class TrustEngineService {

    private final WhitelistStudentRepository whitelistRepository;
    private final NameNormalizer nameNormalizer;

    public TrustEngineService(WhitelistStudentRepository whitelistRepository, NameNormalizer nameNormalizer) {
        this.whitelistRepository = whitelistRepository;
        this.nameNormalizer = nameNormalizer;
    }

    public record TrustEvaluationResult(
            TrustLevel level,
            boolean isOfficialStudent,
            boolean isPayoutEligible,
            String officialName,
            String reason
    ) {}

    public TrustEvaluationResult evaluate(User user, String bankAccountOwnerName) {
        if (user == null || user.getMssv() == null) {
            return new TrustEvaluationResult(TrustLevel.LEVEL_0_GUEST, false, false, "", "Chưa có thông tin sinh viên");
        }

        // Cấp 1: Đã xác thực Email
        TrustLevel current = TrustLevel.LEVEL_1_VERIFIED_EMAIL;
        boolean isOfficial = false;
        String officialName = user.getFullName();

        // Cấp 2: Khớp Whitelist Khoa
        Optional<WhitelistStudent> whitelistOpt = whitelistRepository.findByMssv(user.getMssv());
        if (whitelistOpt.isPresent()) {
            WhitelistStudent ws = whitelistOpt.get();
            if ("studying".equalsIgnoreCase(ws.getStatus())) {
                current = TrustLevel.LEVEL_2_OFFICIAL_STUDENT;
                isOfficial = true;
                officialName = ws.getFullName();
            }
        }

        // Cấp 3: Khớp tên tài khoản ngân hàng khi rút tiền
        boolean isPayoutEligible = false;
        if (current == TrustLevel.LEVEL_2_OFFICIAL_STUDENT && bankAccountOwnerName != null && !bankAccountOwnerName.isBlank()) {
            if (nameNormalizer.isMatch(officialName, bankAccountOwnerName)) {
                current = TrustLevel.LEVEL_3_PAYOUT_ELIGIBLE;
                isPayoutEligible = true;
            }
        }

        return new TrustEvaluationResult(
                current,
                isOfficial,
                isPayoutEligible,
                officialName,
                "Đánh giá hoàn tất: " + current.getDescription()
        );
    }
}
