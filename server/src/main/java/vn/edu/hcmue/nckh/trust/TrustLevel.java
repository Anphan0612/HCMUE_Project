package vn.edu.hcmue.nckh.trust;

public enum TrustLevel {
    LEVEL_0_GUEST(0, "Khách vãng lai"),
    LEVEL_1_VERIFIED_EMAIL(1, "Đã xác thực Email trường"),
    LEVEL_2_OFFICIAL_STUDENT(2, "Sinh viên chính thức của Khoa"),
    LEVEL_3_PAYOUT_ELIGIBLE(3, "Đủ điều kiện rút tiền thưởng");

    private final int level;
    private final String description;

    TrustLevel(int level, String description) {
        this.level = level;
        this.description = description;
    }

    public int getLevel() {
        return level;
    }

    public String getDescription() {
        return description;
    }
}
