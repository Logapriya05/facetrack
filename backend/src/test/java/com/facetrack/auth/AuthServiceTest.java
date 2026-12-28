package com.facetrack.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.facetrack.common.ApiException;

class AuthServiceTest {
    @Test
    void anUnknownEmailCostsAsMuchWorkAsAWrongPassword() {
        PasswordEncoder encoder = spy(new BCryptPasswordEncoder());
        UserRepository users = mock(UserRepository.class);
        User known = new User("known@test.local", encoder.encode("right-password"), Role.ADMIN);
        when(users.findByEmailIgnoreCase("known@test.local"))
                .thenReturn(Optional.of(known));
        AuthService auth = new AuthService(users, null, null, encoder, null, null, null, new LoginThrottle(Clock.systemUTC()), null, Clock.systemUTC());

        for (String email : new String[] {"known@test.local", "unknown@test.local"}) {
            clearInvocations(encoder);
            assertThatThrownBy(() -> auth.login(new AuthDtos.LoginRequest(email, "wrong-password")))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("INVALID_CREDENTIALS"));
            verify(encoder, times(1)).matches(any(), startsWith("$2a$10$"));
        }
    }
}
