package vn.edu.hcmue.nckh.admin.dto;

import vn.edu.hcmue.nckh.auth.dto.AuthResponse;

public record AdminMfaRecoverResponse(
        AuthResponse user,
        int remainingRecoveryCodes
) {}
