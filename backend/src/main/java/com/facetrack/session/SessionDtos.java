package com.facetrack.session;

import java.time.Instant;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class SessionDtos {
    private SessionDtos() {}

    public record CreateSessionRequest(@NotNull Long classSectionId, @Size(max = 150) String title,
                                       @NotNull Instant startsAt, @NotNull Instant endsAt) {
        @AssertTrue(message = "endsAt must be after startsAt")
        public boolean isWindowValid() {
            return startsAt == null || endsAt == null || endsAt.isAfter(startsAt);
        }
    }

    public record SessionResponse(Long id, Long classSectionId, String classLabel, Long facultyId, String title,
                                  Instant startsAt, Instant endsAt, SessionStatus status,
                                  boolean acceptingAttendance, Instant closedAt) {}
}
