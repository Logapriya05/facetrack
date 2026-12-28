package com.facetrack.auth;

import java.time.Instant;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {
    private AuthDtos() {}

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}

    /** BCrypt reads at most 72 bytes, so longer passwords are refused instead of silently cut. */
    public record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank @Size(min = 8, max = 72) String newPassword) {}

    public record TokenResponse(String accessToken, String tokenType, Instant expiresAt, MeResponse user) {}

    public record MeResponse(Long userId, String email, Role role, String displayName,
                             Long studentId, String studentCode, Long facultyId,
                             boolean photoUploadAllowed) {}
}
