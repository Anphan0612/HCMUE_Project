package vn.edu.hcmue.nckh.wallet;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "transactions")
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long walletId;

    @Column(nullable = false, updatable = false)
    private String type; // TEST_CREDIT, TOPUP, HOLD_BUDGET, REWARD, WITHDRAWAL, REFUND, COMPENSATING_REVERSAL

    @Column(nullable = false, updatable = false)
    private Long amount;

    @Column(nullable = false, updatable = false)
    private Long balanceAfter;

    @Column(nullable = false, unique = true, updatable = false)
    private String referenceCode;

    @Column(updatable = false)
    private String description;

    @Column(nullable = false, updatable = false)
    private String status = "COMPLETED";

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Transaction() {}

    public Transaction(Long walletId, String type, Long amount, Long balanceAfter, String referenceCode, String description) {
        this.walletId = walletId;
        this.type = type;
        this.amount = amount;
        this.balanceAfter = balanceAfter;
        this.referenceCode = referenceCode;
        this.description = description;
        this.status = "COMPLETED";
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getWalletId() { return walletId; }
    public void setWalletId(Long walletId) { this.walletId = walletId; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public Long getAmount() { return amount; }
    public void setAmount(Long amount) { this.amount = amount; }
    public Long getBalanceAfter() { return balanceAfter; }
    public void setBalanceAfter(Long balanceAfter) { this.balanceAfter = balanceAfter; }
    public String getReferenceCode() { return referenceCode; }
    public void setReferenceCode(String referenceCode) { this.referenceCode = referenceCode; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
