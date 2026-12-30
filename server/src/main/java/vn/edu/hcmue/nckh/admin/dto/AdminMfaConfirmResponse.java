package vn.edu.hcmue.nckh.admin.dto;

import vn.edu.hcmue.nckh.auth.dto.AuthResponse;
import java.util.List;

public record AdminMfaConfirmResponse(
        AuthResponse user,
        List<String> recoveryCodes
) {}
