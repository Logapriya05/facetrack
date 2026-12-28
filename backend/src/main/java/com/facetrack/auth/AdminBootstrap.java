package com.facetrack.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Creates the first ADMIN from environment variables, only if no admin exists yet. */
@Component
@Order(1)
class AdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final String email;
    private final String password;

    AdminBootstrap(UserRepository users, PasswordEncoder encoder,
                   @Value("${facetrack.bootstrap-admin.email:}") String email,
                   @Value("${facetrack.bootstrap-admin.password:}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.email = email;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.existsByRole(Role.ADMIN)) return;
        if (email.isBlank() || password.length() < 12) {
            log.warn("No ADMIN user exists. Set ADMIN_EMAIL and ADMIN_PASSWORD (12+ chars) to create one.");
            return;
        }
        users.save(new User(email, encoder.encode(password), Role.ADMIN));
        log.info("Bootstrap ADMIN user created for {}", email);
    }
}
