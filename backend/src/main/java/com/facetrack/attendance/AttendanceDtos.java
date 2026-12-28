package com.facetrack.attendance;

import java.time.Instant;
import java.util.List;

import com.facetrack.session.SessionDtos.SessionResponse;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class AttendanceDtos {
    private AttendanceDtos() {}

    /** studentCode/studentName are filled only when safe for the caller to see. */
    public record AttendanceDecisionResponse(Decision decision, String reasonCode, String message,
                                             Long recognitionResultId, Long attendanceRecordId,
                                             String studentCode, String studentName) {}

    public record ManualAttendanceRequest(@NotNull Long studentId, @NotNull AttendanceStatus status,
                                          @NotBlank @Size(max = 500) String reason, Long recognitionResultId) {}

    public record RosterRow(Long studentId, String studentCode, String studentName, String status,
                            AttendanceMethod method, Instant markedAt) {}

    /** signedIn*: the student who tried to check in, empty for the class kiosk. candidate*: whose face the model suggested. */
    public record ReviewItem(Long recognitionResultId, Instant createdAt, String resultStatus, String reasonCode,
                             Long signedInStudentId, String signedInStudentCode, String signedInStudentName,
                             Long candidateStudentId, String candidateStudentCode, String candidateStudentName) {}

    public record SessionRecordsResponse(SessionResponse session, List<RosterRow> roster, List<ReviewItem> reviewQueue,
                                         long presentCount, long absentCount, long notMarkedCount) {}
}
