package com.facetrack.session;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import com.facetrack.auth.AuthUser;
import com.facetrack.common.Paging;
import com.facetrack.session.SessionDtos.CreateSessionRequest;
import com.facetrack.session.SessionDtos.SessionResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/attendance-sessions")
public class SessionController {
    private final SessionService sessions;

    public SessionController(SessionService sessions) { this.sessions = sessions; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SessionResponse create(@Valid @RequestBody CreateSessionRequest req, Authentication auth) {
        return sessions.create(req, AuthUser.from(auth));
    }

    @GetMapping
    public ResponseEntity<List<SessionResponse>> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
                                                      Authentication auth) {
        return Paging.response(sessions.list(AuthUser.from(auth), page, size));
    }

    @GetMapping("/{sessionId}")
    public SessionResponse get(@PathVariable Long sessionId, Authentication auth) {
        return sessions.get(sessionId, AuthUser.from(auth));
    }

    @PostMapping("/{sessionId}/close")
    public SessionResponse close(@PathVariable Long sessionId, Authentication auth) {
        return sessions.close(sessionId, AuthUser.from(auth));
    }
}
