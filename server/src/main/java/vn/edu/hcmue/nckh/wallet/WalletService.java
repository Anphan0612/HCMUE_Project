package vn.edu.hcmue.nckh.wallet;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.hcmue.nckh.common.exception.BusinessException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class WalletService {

    private final WalletRepository walletRepository;
    private final TransactionRepository transactionRepository;

    public WalletService(WalletRepository walletRepository, TransactionRepository transactionRepository) {
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
    }

    @Transactional
    public Wallet getOrCreateWallet(Long userId) {
        return walletRepository.findByUserId(userId).orElseGet(() -> {
            Wallet newWallet = new Wallet(userId);
            return walletRepository.save(newWallet);
        });
    }

    @Transactional
    public Wallet topup(Long userId, long amount, String referenceCode, String description) {
        if (amount <= 0) {
            throw new BusinessException("Số tiền nạp phải lớn hơn 0", HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        }

        Wallet wallet = getOrCreateWallet(userId);
        wallet.setAvailableBalance(wallet.getAvailableBalance() + amount);
        wallet.setUpdatedAt(Instant.now());
        Wallet saved = walletRepository.save(wallet);

        String ref = (referenceCode != null && !referenceCode.isBlank()) 
                ? referenceCode 
                : "TOPUP_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        Transaction tx = new Transaction(
                saved.getId(),
                "TOPUP",
                amount,
                saved.getAvailableBalance(),
                ref,
                description != null ? description : "Nạp tiền vào ví ngân sách khảo sát"
        );
        transactionRepository.save(tx);
        return saved;
    }

    @Transactional
    public void holdBudget(Long userId, long amount, String surveyTitle) {
        Wallet wallet = getOrCreateWallet(userId);
        if (wallet.getAvailableBalance() < amount) {
            throw new BusinessException("Số dư khả dụng không đủ để khởi tạo khảo sát này. Cần: " + amount + "đ, hiện có: " + wallet.getAvailableBalance() + "đ.",
                    HttpStatus.BAD_REQUEST, "INSUFFICIENT_FUNDS");
        }

        wallet.setAvailableBalance(wallet.getAvailableBalance() - amount);
        wallet.setPendingBalance(wallet.getPendingBalance() + amount);
        wallet.setUpdatedAt(Instant.now());
        Wallet saved = walletRepository.save(wallet);

        String ref = "HOLD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Transaction tx = new Transaction(
                saved.getId(),
                "HOLD_BUDGET",
                amount,
                saved.getAvailableBalance(),
                ref,
                "Tạm giữ ngân sách cho đề tài khảo sát: " + surveyTitle
        );
        transactionRepository.save(tx);
    }

    @Transactional
    public void rewardStudent(Long studentId, long rewardAmount, String surveyTitle) {
        Wallet wallet = getOrCreateWallet(studentId);
        wallet.setAvailableBalance(wallet.getAvailableBalance() + rewardAmount);
        wallet.setTotalEarned(wallet.getTotalEarned() + rewardAmount);
        wallet.setUpdatedAt(Instant.now());
        Wallet saved = walletRepository.save(wallet);

        String ref = "REWARD_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Transaction tx = new Transaction(
                saved.getId(),
                "REWARD",
                rewardAmount,
                saved.getAvailableBalance(),
                ref,
                "Thưởng hoàn thành khảo sát: " + surveyTitle
        );
        transactionRepository.save(tx);
    }

    @Transactional
    public void requestWithdrawal(Long userId, long amount, String bankInfo) {
        if (amount < 30000) {
            throw new BusinessException("Hạn mức rút tiền tối thiểu là 30.000 VNĐ theo quy định PRD", 
                    HttpStatus.BAD_REQUEST, "MIN_WITHDRAWAL_30K");
        }

        Wallet wallet = getOrCreateWallet(userId);
        if (wallet.getAvailableBalance() < amount) {
            throw new BusinessException("Số dư khả dụng không đủ để rút tiền.", 
                    HttpStatus.BAD_REQUEST, "INSUFFICIENT_BALANCE");
        }

        wallet.setAvailableBalance(wallet.getAvailableBalance() - amount);
        wallet.setUpdatedAt(Instant.now());
        Wallet saved = walletRepository.save(wallet);

        String ref = "WITHDRAW_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Transaction tx = new Transaction(
                saved.getId(),
                "WITHDRAWAL",
                amount,
                saved.getAvailableBalance(),
                ref,
                "Yêu cầu rút tiền về: " + bankInfo + " (Chi trả theo lô thứ Sáu)"
        );
        transactionRepository.save(tx);
    }

    public List<Transaction> getTransactions(Long walletId) {
        return transactionRepository.findAllByWalletIdOrderByCreatedAtDesc(walletId);
    }
}
