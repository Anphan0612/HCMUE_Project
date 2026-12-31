package vn.edu.hcmue.nckh.wallet;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "wallets")
public class Wallet {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, updatable = false)
    private Long userId;

    @Column(name = "book_code", nullable = false, length = 16, updatable = false)
    private String bookCode = "SIMULATED";

    @Column(nullable = false)
    private Long availableBalance = 0L;

    @Column(nullable = false)
    private Long pendingBalance = 0L;

    @Column(nullable = false)
    private Long totalEarned = 0L;

    @Version
    private Long version; // Optimistic locking để chống race condition khi nhiều giao dịch đồng thời

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public Wallet() {}

    public Wallet(Long userId) {
        this.userId = userId;
        this.availableBalance = 0L;
        this.pendingBalance = 0L;
        this.totalEarned = 0L;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getBookCode() { return bookCode; }
    public void setBookCode(String bookCode) { this.bookCode = bookCode; }
    public Long getAvailableBalance() { return availableBalance; }
    public void setAvailableBalance(Long availableBalance) { this.availableBalance = availableBalance; }
    public Long getPendingBalance() { return pendingBalance; }
    public void setPendingBalance(Long pendingBalance) { this.pendingBalance = pendingBalance; }
    public Long getTotalEarned() { return totalEarned; }
    public void setTotalEarned(Long totalEarned) { this.totalEarned = totalEarned; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
