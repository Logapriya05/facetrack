package com.facetrack.auth;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

/** The authenticated caller, read from the validated JWT. Never from request bodies. */
public record AuthUser(Long userId, String email, Role role) {

    public static AuthUser from(Authentication authentication) {
        Jwt jwt = (Jwt) authentication.getPrincipal();
        return new AuthUser(Long.valueOf(jwt.getSubject()), jwt.getClaimAsString("email"),
                Role.valueOf(jwt.getClaimAsString("role")));
    }

    public boolean is(Role r) { return role == r; }
}
