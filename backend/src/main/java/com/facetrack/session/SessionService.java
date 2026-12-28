package com.facetrack.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.academics.ClassSection;
import com.facetrack.academics.ClassSectionRepository;
import com.facetrack.audit.AuditService;
import com.facetrack.auth.AuthUser;
import com.facetrack.auth.Role;
import com.facetrack.common.ApiException;
import com.facetrack.common.Paging;
import com.facetrack.people.Faculty;
import com.facetrack.session.SessionDtos.CreateSessionRequest;
import com.facetrack.session.SessionDtos.SessionResponse;

@Service
public class SessionService {
    static final Duration MAX_SESSION_LENGTH = Duration.ofHours(8);

    private final AttendanceSessionRepository sessions;
    private final ClassSectionRepository sections;
    private final AccessGuard guard;
    private final AuditService audit;
    private final Clock clock;

    public SessionService(AttendanceSessionRepository sessions, ClassSectionRepository sections,
                          AccessGuard guard, AuditService audit, Clock clock) {
        this.sessions = sessions;
        this.sections = sections;
        this.guard = guard;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public SessionResponse create(CreateSessionRequest req, AuthUser user) {
        Faculty f = guard.requireAssignedFaculty(user, req.classSectionId());
        Instant now = clock.instant();
        if (req.endsAt().isBefore(now) || req.endsAt().equals(now))
            throw ApiException.badRequest("SESSION_WINDOW_IN_PAST", "Session must end in the future");
        if (Duration.between(req.startsAt(), req.endsAt()).compareTo(MAX_SESSION_LENGTH) > 0)
            throw ApiException.badRequest("SESSION_TOO_LONG", "Session window cannot exceed 8 hours");
        AttendanceSession s = sessions.save(new AttendanceSession(req.classSectionId(), f.getId(), req.title(),
                req.startsAt(), req.endsAt(), now));
        audit.record(user.userId(), "SESSION_CREATED", "attendance_session", s.getId(),
                Map.of("classSectionId", s.getClassSectionId()));
        return toResponse(s, sections.findById(s.getClassSectionId()).orElseThrow(), now);
    }

    /** Faculty: sessions of assigned classes. Admin: all sessions. Newest first. */
    @Transactional(readOnly = true)
    public Page<SessionResponse> list(AuthUser user, int page, int size) {
        PageRequest request = Paging.of(page, size, Sort.by(Sort.Direction.DESC, "startsAt", "id"));
        List<ClassSection> visible;
        Page<AttendanceSession> list;
        if (user.is(Role.ADMIN)) {
            visible = sections.findAllWithCourse();
            list = sessions.findAll(request);
        } else {
            Faculty f = guard.activeFaculty(user);
            visible = sections.findAssignedTo(f.getId());
            list = sessions.findByClassSectionIdIn(visible.stream().map(ClassSection::getId).toList(), request);
        }
        Map<Long, ClassSection> byId = visible.stream().collect(Collectors.toMap(ClassSection::getId, Function.identity()));
        Instant now = clock.instant();
        return list.map(s -> toResponse(s, byId.get(s.getClassSectionId()), now));
    }

    @Transactional(readOnly = true)
    public SessionResponse get(Long id, AuthUser user) {
        AttendanceSession s = load(id);
        guard.requireClassReader(user, s.getClassSectionId());
        return toResponse(s, sections.findById(s.getClassSectionId()).orElseThrow(), clock.instant());
    }

    @Transactional
    public SessionResponse close(Long id, AuthUser user) {
        AttendanceSession s = load(id);
        guard.requireAssignedFaculty(user, s.getClassSectionId());
        if (s.getStatus() == SessionStatus.CLOSED) throw ApiException.conflict("SESSION_ALREADY_CLOSED", "Session is already closed");
        Instant now = clock.instant();
        s.close(now);
        audit.record(user.userId(), "SESSION_CLOSED", "attendance_session", id, null);
        return toResponse(s, sections.findById(s.getClassSectionId()).orElseThrow(), now);
    }

    public AttendanceSession load(Long id) {
        return sessions.findById(id).orElseThrow(() -> ApiException.notFound("Attendance session"));
    }

    static SessionResponse toResponse(AttendanceSession s, ClassSection section, Instant now) {
        return new SessionResponse(s.getId(), s.getClassSectionId(), section == null ? null : section.label(),
                s.getFacultyId(), s.getTitle(), s.getStartsAt(), s.getEndsAt(), s.getStatus(),
                s.acceptsAttendanceAt(now), s.getClosedAt());
    }
}
