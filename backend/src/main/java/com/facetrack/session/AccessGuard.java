package com.facetrack.session;

import java.time.Instant;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.academics.EnrollmentRepository;
import com.facetrack.academics.EnrollmentStatus;
import com.facetrack.academics.FacultyAssignmentRepository;
import com.facetrack.auth.AuthUser;
import com.facetrack.auth.Role;
import com.facetrack.common.ApiException;
import com.facetrack.people.Faculty;
import com.facetrack.people.FacultyRepository;
import com.facetrack.people.Student;
import com.facetrack.people.StudentRepository;

/** Object-level authorization rules shared by session, attendance and report services. */
@Component
public class AccessGuard {
    private final FacultyRepository faculty;
    private final StudentRepository students;
    private final FacultyAssignmentRepository assignments;
    private final EnrollmentRepository enrollments;

    public AccessGuard(FacultyRepository faculty, StudentRepository students,
                       FacultyAssignmentRepository assignments, EnrollmentRepository enrollments) {
        this.faculty = faculty;
        this.students = students;
        this.assignments = assignments;
        this.enrollments = enrollments;
    }

    @Transactional(readOnly = true)
    public Faculty activeFaculty(AuthUser user) {
        if (!user.is(Role.FACULTY)) throw ApiException.forbidden("Faculty role required");
        Faculty f = faculty.findByUserId(user.userId()).orElseThrow(() -> ApiException.forbidden("No faculty profile"));
        if (!f.isActive()) throw ApiException.forbidden("Faculty account is inactive");
        return f;
    }

    @Transactional(readOnly = true)
    public Student activeStudent(AuthUser user) {
        if (!user.is(Role.STUDENT)) throw ApiException.forbidden("Student role required");
        Student s = students.findByUserId(user.userId()).orElseThrow(() -> ApiException.forbidden("No student profile"));
        if (!s.isActive()) throw ApiException.forbidden("Student account is inactive");
        return s;
    }

    /** Faculty must be assigned to the class section. */
    @Transactional(readOnly = true)
    public Faculty requireAssignedFaculty(AuthUser user, Long classSectionId) {
        Faculty f = activeFaculty(user);
        if (!assignments.existsByFacultyIdAndClassSectionId(f.getId(), classSectionId))
            throw ApiException.forbidden("You are not assigned to this class");
        return f;
    }

    /** Assigned faculty or any admin may read class-level data. */
    @Transactional(readOnly = true)
    public void requireClassReader(AuthUser user, Long classSectionId) {
        if (user.is(Role.ADMIN)) return;
        requireAssignedFaculty(user, classSectionId);
    }

    /** For students who left the class after the session: their record can still be corrected. */
    @Transactional(readOnly = true)
    public boolean wasEnrolledAt(Long studentId, Long classSectionId, Instant moment) {
        return enrollments.findByStudentIdAndClassSectionId(studentId, classSectionId).filter(e -> e.memberAt(moment)).isPresent();
    }

    @Transactional(readOnly = true)
    public boolean isActivelyEnrolled(Long studentId, Long classSectionId) {
        return enrollments.existsByStudentIdAndClassSectionIdAndStatus(studentId, classSectionId, EnrollmentStatus.ACTIVE);
    }
}
