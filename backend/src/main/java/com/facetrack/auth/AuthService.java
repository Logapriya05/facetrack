package com.facetrack.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.audit.AuditService;
import com.facetrack.common.ApiException;
import com.facetrack.people.FacultyRepository;
import com.facetrack.people.StudentRepository;
import com.facetrack.recognition.RecognitionProperties;

@Service
public class AuthService {
    private final UserRepository users;
    private final StudentRepository students;
    private final FacultyRepository faculty;
    private final PasswordEncoder encoder;
    private final JwtEncoder jwtEncoder;
    private final JwtProperties props;
    private final AuditService audit;
    private final LoginThrottle throttle;
    private final RecognitionProperties recognition;
    private final String unknownUserHash;
    private final Clock clock;

    public AuthService(UserRepository users, StudentRepository students, FacultyRepository faculty,
                       PasswordEncoder encoder, JwtEncoder jwtEncoder, JwtProperties props,
                       AuditService audit, LoginThrottle throttle, RecognitionProperties recognition, Clock clock) {
        this.users = users;
        this.students = students;
        this.faculty = faculty;
        this.encoder = encoder;
        this.jwtEncoder = jwtEncoder;
        this.props = props;
        this.audit = audit;
        this.throttle = throttle;
        this.recognition = recognition;
        this.unknownUserHash = encoder.encode("no account has this password");
        this.clock = clock;
    }

    @Transactional
    public AuthDtos.TokenResponse login(AuthDtos.LoginRequest req) {
        throttle.attempt(req.email());
        // Same error for unknown email, wrong password and inactive account: no account enumeration.
        // An unknown email is compared with a dummy hash, so it does not answer faster either.
        Optional<User> found = users.findByEmailIgnoreCase(req.email());
        boolean passwordOk = encoder.matches(req.password(), found.map(User::getPasswordHash).orElse(unknownUserHash));
        User user = found.filter(u -> passwordOk && u.isActive())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password"));
        throttle.clear(req.email());
        // Admin accounts can see every student and manage face data, so each sign-in leaves a trace.
        if (user.getRole() == Role.ADMIN) audit.record(user.getId(), "ADMIN_SIGNED_IN", "user", user.getId(), null);
        return issueToken(user);
    }

    @Transactional
    public AuthDtos.TokenResponse changePassword(AuthDtos.ChangePasswordRequest req, AuthUser caller) {
        User user = users.findById(caller.userId()).orElseThrow(() -> ApiException.notFound("User"));
        throttle.attempt(user.getEmail());
        // 400, not 401: the caller is signed in, only this form is wrong
        if (!encoder.matches(req.currentPassword(), user.getPasswordHash()))
            throw ApiException.badRequest("WRONG_PASSWORD", "The current password is not correct");
        throttle.clear(user.getEmail());
        setPassword(user, req.newPassword(), caller);
        return issueToken(user);
    }

    /** For a student or faculty member who forgot their password. The caller has checked that the actor is an admin. */
    @Transactional
    public void resetPassword(Long userId, String newPassword, AuthUser actor) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        throttle.clear(user.getEmail());
        setPassword(user, newPassword, actor);
    }

    /** BCrypt reads at most 72 bytes; the 72-character limit on the forms does not cover letters that take more than one. */
    public static void requireBcryptLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw ApiException.badRequest("PASSWORD_TOO_LONG", "The password is too long");
    }

    private void setPassword(User user, String password, AuthUser actor) {
        requireBcryptLength(password);
        user.changePassword(encoder.encode(password), clock.instant());
        audit.record(actor.userId(), "PASSWORD_CHANGED", "user", user.getId(), null);
    }

    private AuthDtos.TokenResponse issueToken(User user) {
        Instant now = clock.instant();
        Instant exp = now.plus(props.ttl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(user.getId().toString())
                .issuedAt(now)
                .expiresAt(exp)
                .claim("email", user.getEmail())
                .claim("role", user.getRole().name())
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new AuthDtos.TokenResponse(token, "Bearer", exp, me(user));
    }

    @Transactional(readOnly = true)
    public AuthDtos.MeResponse me(AuthUser authUser) {
        return me(users.findById(authUser.userId()).orElseThrow(() -> ApiException.notFound("User")));
    }

    private AuthDtos.MeResponse me(User user) {
        return switch (user.getRole()) {
            case STUDENT -> students.findByUserId(user.getId())
                    .map(s -> new AuthDtos.MeResponse(user.getId(), user.getEmail(), user.getRole(), s.getDisplayName(), s.getId(), s.getStudentCode(), null, recognition.studentPhotoUpload()))
                    .orElseThrow(() -> ApiException.notFound("Student profile"));
            case FACULTY -> faculty.findByUserId(user.getId())
                    .map(f -> new AuthDtos.MeResponse(user.getId(), user.getEmail(), user.getRole(), f.getDisplayName(), null, null, f.getId(), true))
                    .orElseThrow(() -> ApiException.notFound("Faculty profile"));
            case ADMIN -> new AuthDtos.MeResponse(user.getId(), user.getEmail(), user.getRole(), "Administrator", null, null, null, true);
        };
    }
}
