package vn.edu.hcmue.nckh.survey;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.common.exception.BusinessException;
import vn.edu.hcmue.nckh.pricing.PricingConfigService;
import vn.edu.hcmue.nckh.pricing.PricingQuote;
import vn.edu.hcmue.nckh.survey.dto.CreateSurveyRequest;
import vn.edu.hcmue.nckh.survey.dto.SurveyResponse;
import vn.edu.hcmue.nckh.wallet.WalletService;

import java.time.Instant;
import java.util.List;

@Service
public class SurveyService {

    private final SurveyRepository surveyRepository;
    private final WalletService walletService;
    private final PricingConfigService pricingConfigService;

    public SurveyService(
            SurveyRepository surveyRepository,
            WalletService walletService,
            PricingConfigService pricingConfigService
    ) {
        this.surveyRepository = surveyRepository;
        this.walletService = walletService;
        this.pricingConfigService = pricingConfigService;
    }

    public List<Survey> getActiveSurveys() {
        return surveyRepository.findAllByStatusOrderByCreatedAtDesc("ACTIVE");
    }

    public List<Survey> getSurveysByCreator(Long creatorId) {
        return surveyRepository.findAllByCreatorIdOrderByCreatedAtDesc(creatorId);
    }

    public Survey getById(Long id) {
        return surveyRepository.findById(id)
                .orElseThrow(() -> new BusinessException("Không tìm thấy khảo sát", HttpStatus.NOT_FOUND, "SURVEY_NOT_FOUND"));
    }

    @Transactional
    public Survey createSurvey(Long creatorId, CreateSurveyRequest request) {
        // 1. Báo giá theo cấu hình bảng giá hiện hành (số nguyên VND, chặn >20 phút trước khi giữ tiền)
        PricingQuote quote = pricingConfigService.quoteForActiveConfig(
                request.durationMinutes(),
                request.targetResponses()
        );

        // 2. Tạm giữ ngân sách qua WalletService (Escrow)
        walletService.holdBudget(creatorId, quote.totalBudget(), request.title());

        // 3. Khởi tạo và lưu khảo sát kèm snapshot giá bất biến
        Instant snapshotAt = Instant.now();
        Survey survey = new Survey();
        survey.setCreatorId(creatorId);
        survey.setTitle(request.title());
        survey.setDescription(request.description());
        survey.setExternalFormUrl(request.externalFormUrl());
        survey.setDurationMinutes(request.durationMinutes());
        survey.setTargetResponses(request.targetResponses());
        survey.setCurrentResponses(0);
        survey.setPricePerResponse(quote.pricePerResponse());
        survey.setRewardPerResponse(quote.rewardPerResponse());
        survey.setPlatformFeePerResponse(quote.platformFeePerResponse());
        survey.setTotalBudget(quote.totalBudget());
        survey.setPricingConfigId(quote.pricingConfigId());
        survey.setPricingConfigVersion(quote.pricingConfigVersion());
        survey.setPricingTier(quote.tier().name());
        survey.setRewardRateBpsSnapshot(quote.rewardRateBps());
        survey.setPricingSnapshotAt(snapshotAt);
        survey.setStatus("ACTIVE");
        survey.setTargetFaculty(request.targetFaculty());
        survey.setTargetBatch(request.targetBatch());
        survey.setSecretCompletionCode(
                (request.secretCompletionCode() != null && !request.secretCompletionCode().isBlank())
                        ? request.secretCompletionCode().trim()
                        : "HCMUE_" + System.currentTimeMillis() % 100000
        );

        return surveyRepository.save(survey);
    }

    @Transactional
    public void submitSurveyResponse(Long surveyId, Long studentId, String completionCode, int durationSeconds) {
        Survey survey = getById(surveyId);

        if (!"ACTIVE".equalsIgnoreCase(survey.getStatus())) {
            throw new BusinessException("Khảo sát này hiện không còn nhận phản hồi mới.", HttpStatus.BAD_REQUEST, "SURVEY_INACTIVE");
        }

        if (survey.getCurrentResponses() >= survey.getTargetResponses()) {
            survey.setStatus("COMPLETED");
            surveyRepository.save(survey);
            throw new BusinessException("Khảo sát đã thu thập đủ số lượng mẫu yêu cầu.", HttpStatus.BAD_REQUEST, "SURVEY_FULL");
        }

        // Chống gian lận: Kiểm tra thời gian làm tối thiểu 50% thời lượng ước tính (FR-30)
        int minDurationSeconds = (survey.getDurationMinutes() * 60) / 2;
        if (durationSeconds < minDurationSeconds) {
            throw new BusinessException("Thời gian làm khảo sát quá nhanh (" + durationSeconds + "s so với tối thiểu " + minDurationSeconds + "s). Nghi ngờ trả lời ẩu.",
                    HttpStatus.BAD_REQUEST, "SPEEDING_DETECTED");
        }

        // Kiểm tra mã hoàn thành
        if (survey.getSecretCompletionCode() != null && !survey.getSecretCompletionCode().equalsIgnoreCase(completionCode.trim())) {
            throw new BusinessException("Mã xác nhận hoàn thành không chính xác. Vui lòng kiểm tra mã ở trang cuối của form khảo sát.",
                    HttpStatus.BAD_REQUEST, "INVALID_COMPLETION_CODE");
        }

        // Cộng số mẫu đã thu thập
        survey.setCurrentResponses(survey.getCurrentResponses() + 1);
        if (survey.getCurrentResponses() >= survey.getTargetResponses()) {
            survey.setStatus("COMPLETED");
        }
        surveyRepository.save(survey);

        // Chi trả thưởng cho sinh viên
        walletService.rewardStudent(studentId, survey.getRewardPerResponse(), survey.getTitle());
    }
}
