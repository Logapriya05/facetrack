package com.facetrack.auth;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
class ProblemAccessDeniedHandler implements AccessDeniedHandler {
    private final ObjectMapper mapper;

    ProblemAccessDeniedHandler(ObjectMapper mapper) { this.mapper = mapper; }

    @Override
    public void handle(HttpServletRequest req, HttpServletResponse res, AccessDeniedException e) throws IOException {
        ProblemAuthenticationEntryPoint.write(mapper, res, HttpStatus.FORBIDDEN, "FORBIDDEN", "You are not allowed to perform this action");
    }
}
