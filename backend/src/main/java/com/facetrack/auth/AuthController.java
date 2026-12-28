package com.facetrack.auth;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService auth;

    public AuthController(AuthService auth) { this.auth = auth; }

    @PostMapping("/login")
    public AuthDtos.TokenResponse login(@Valid @RequestBody AuthDtos.LoginRequest req) {
        return auth.login(req);
    }

    /** Ends all earlier sign-ins and returns a new token for this one. */
    @PostMapping("/password")
    public AuthDtos.TokenResponse changePassword(@Valid @RequestBody AuthDtos.ChangePasswordRequest req, Authentication authentication) {
        return auth.changePassword(req, AuthUser.from(authentication));
    }

    @GetMapping("/me")
    public AuthDtos.MeResponse me(Authentication authentication) {
        return auth.me(AuthUser.from(authentication));
    }
}
