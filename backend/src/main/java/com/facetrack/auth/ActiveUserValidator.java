package com.facetrack.auth;

import java.time.Instant;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Refuses a correctly signed token when its account was deactivated or its password changed after sign-in.
 * Costs one primary-key lookup per request.
 */
class ActiveUserValidator implements OAuth2TokenValidator<Jwt> {
    private static final OAuth2TokenValidatorResult REVOKED =
            OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "The token is no longer valid", null));

    private final UserRepository users;

    ActiveUserValidator(UserRepository users) { this.users = users; }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        return users.findById(Long.valueOf(jwt.getSubject()))
                .filter(User::isActive)
                .filter(u -> issuedAfter(jwt.getIssuedAt(), u.getPasswordChangedAt()))
                .map(u -> OAuth2TokenValidatorResult.success())
                .orElse(REVOKED);
    }

    private static boolean issuedAfter(Instant issuedAt, Instant passwordChangedAt) {
        return passwordChangedAt == null || !issuedAt.isBefore(passwordChangedAt);
    }
}
