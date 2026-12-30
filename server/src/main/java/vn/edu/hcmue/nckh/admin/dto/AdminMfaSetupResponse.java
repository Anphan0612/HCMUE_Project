package vn.edu.hcmue.nckh.admin.dto;

public record AdminMfaSetupResponse(
        String base32Secret,
        String otpAuthUri,
        String issuer,
        String accountEmail
) {}
