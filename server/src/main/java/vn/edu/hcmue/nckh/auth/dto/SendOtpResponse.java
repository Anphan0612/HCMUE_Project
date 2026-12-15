package vn.edu.hcmue.nckh.auth.dto;

public record SendOtpResponse(
        String email,
        int expiresInSeconds,
        int resendCooldownSeconds
) {}
