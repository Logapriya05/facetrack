package com.facetrack.admin;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.facetrack.academics.*;
import com.facetrack.admin.AdminDtos.*;
import com.facetrack.audit.AuditEventRepository;
import com.facetrack.audit.AuditService;
import com.facetrack.auth.AuthService;
import com.facetrack.auth.AuthUser;
import com.facetrack.auth.Role;
import com.facetrack.auth.User;
import com.facetrack.auth.UserRepository;
import com.facetrack.common.ApiException;
import com.facetrack.common.Paging;
import com.facetrack.common.RecordStatus;
import com.facetrack.enrollment.FaceEnrollment;
import com.facetrack.enrollment.FaceEnrollmentRepository;
import com.facetrack.people.*;

/** Admin-controlled registration, deactivation, catalogue, enrollment and assignment management. */
@Service
public class AdminService {
    private final UserRepository users;
    private final StudentRepository students;
    private final FacultyRepository faculty;
    private final CourseRepository courses;
    private final ClassSectionRepository sections;
    private final EnrollmentRepository enrollments;
    private final FacultyAssignmentRepository assignments;
    private final AuditEventRepository auditEvents;
    private final AuditService audit;
    private final PasswordEncoder encoder;
    private final AuthService auth;
    private final Clock clock;
    private final FaceEnrollmentRepository faceEnrollments;

    public AdminService(UserRepository users, StudentRepository students, FacultyRepository faculty,
                        CourseRepository courses, ClassSectionRepository sections, EnrollmentRepository enrollments,
                        FacultyAssignmentRepository assignments, AuditEventRepository auditEvents,
                        AuditService audit, PasswordEncoder encoder, FaceEnrollmentRepository faceEnrollments, AuthService auth, Clock clock) {
        this.users = users;
        this.students = students;
        this.faculty = faculty;
        this.courses = courses;
        this.sections = sections;
        this.enrollments = enrollments;
        this.assignments = assignments;
        this.auditEvents = auditEvents;
        this.audit = audit;
        this.encoder = encoder;
        this.faceEnrollments = faceEnrollments;
        this.auth = auth;
        this.clock = clock;
    }

    // ---- students ----

    @Transactional
    public StudentResponse createStudent(CreateStudentRequest req, AuthUser actor) {
        if (students.existsByStudentCode(req.studentCode()))
            throw ApiException.conflict("STUDENT_CODE_TAKEN", "Student code already exists");
        User user = createUser(req.email(), req.initialPassword(), Role.STUDENT);
        Student s = students.save(new Student(user.getId(), req.studentCode(), req.displayName()));
        audit.record(actor.userId(), "STUDENT_CREATED", "student", s.getId(), Map.of("studentCode", s.getStudentCode()));
        return toResponse(s, user, null);
    }

    @Transactional(readOnly = true)
    public Page<StudentResponse> listStudents(String search, boolean faceDataReview, int page, int size) {
        Page<Student> all = students.search(search.trim(), faceDataReview, Paging.of(page, size, Sort.by("studentCode")));
        Map<Long, User> byId = usersById(all.stream().map(Student::getUserId).toList());
        Map<Long, FaceEnrollment> faces = faceEnrollments.findByStudentIdIn(all.stream().map(Student::getId).toList()).stream()
                .collect(Collectors.toMap(FaceEnrollment::getStudentId, Function.identity()));
        return all.map(s -> toResponse(s, byId.get(s.getUserId()), faces.get(s.getId())));
    }

    /** Deactivation disables login and recognition matching; history is kept. */
    @Transactional
    public StudentResponse changeStudentStatus(Long id, StatusChangeRequest req, AuthUser actor) {
        Student s = students.findById(id).orElseThrow(() -> ApiException.notFound("Student"));
        User u = users.findById(s.getUserId()).orElseThrow();
        s.setStatus(req.status());
        u.setStatus(req.status());
        audit.record(actor.userId(), "STUDENT_STATUS_CHANGED", "student", id, Map.of("status", req.status().name()));
        return toResponse(s, u, faceEnrollments.findByStudentId(id).orElse(null));
    }

    @Transactional
    public void resetStudentPassword(Long id, PasswordResetRequest req, AuthUser actor) {
        Student s = students.findById(id).orElseThrow(() -> ApiException.notFound("Student"));
        auth.resetPassword(s.getUserId(), req.newPassword(), actor);
    }

    // ---- faculty ----

    @Transactional
    public FacultyResponse createFaculty(CreateFacultyRequest req, AuthUser actor) {
        User user = createUser(req.email(), req.initialPassword(), Role.FACULTY);
        Faculty f = faculty.save(new Faculty(user.getId(), req.displayName()));
        audit.record(actor.userId(), "FACULTY_CREATED", "faculty", f.getId(), null);
        return new FacultyResponse(f.getId(), f.getDisplayName(), user.getEmail(), f.getStatus());
    }

    @Transactional(readOnly = true)
    public Page<FacultyResponse> listFaculty(int page, int size) {
        Page<Faculty> all = faculty.findAll(Paging.of(page, size, Sort.by("displayName", "id")));
        Map<Long, User> byId = usersById(all.stream().map(Faculty::getUserId).toList());
        return all.map(f -> new FacultyResponse(f.getId(), f.getDisplayName(), byId.get(f.getUserId()).getEmail(), f.getStatus()));
    }

    @Transactional
    public FacultyResponse changeFacultyStatus(Long id, StatusChangeRequest req, AuthUser actor) {
        Faculty f = faculty.findById(id).orElseThrow(() -> ApiException.notFound("Faculty"));
        User u = users.findById(f.getUserId()).orElseThrow();
        f.setStatus(req.status());
        u.setStatus(req.status());
        audit.record(actor.userId(), "FACULTY_STATUS_CHANGED", "faculty", id, Map.of("status", req.status().name()));
        return new FacultyResponse(f.getId(), f.getDisplayName(), u.getEmail(), f.getStatus());
    }

    @Transactional
    public void resetFacultyPassword(Long id, PasswordResetRequest req, AuthUser actor) {
        Faculty f = faculty.findById(id).orElseThrow(() -> ApiException.notFound("Faculty"));
        auth.resetPassword(f.getUserId(), req.newPassword(), actor);
    }

    // ---- courses & sections ----

    @Transactional
    public CourseResponse createCourse(CreateCourseRequest req, AuthUser actor) {
        if (courses.existsByCodeIgnoreCase(req.code())) throw ApiException.conflict("COURSE_CODE_TAKEN", "Course code already exists");
        Course c = courses.save(new Course(req.code().toUpperCase(), req.title()));
        audit.record(actor.userId(), "COURSE_CREATED", "course", c.getId(), null);
        return new CourseResponse(c.getId(), c.getCode(), c.getTitle());
    }

    @Transactional(readOnly = true)
    public List<CourseResponse> listCourses() {
        return courses.findAll(org.springframework.data.domain.Sort.by("code")).stream()
                .map(c -> new CourseResponse(c.getId(), c.getCode(), c.getTitle())).toList();
    }

    @Transactional
    public SectionResponse createSection(CreateSectionRequest req, AuthUser actor) {
        Course c = courses.findById(req.courseId()).orElseThrow(() -> ApiException.notFound("Course"));
        ClassSection s = sections.save(new ClassSection(c, req.sectionName(), req.academicTerm()));
        audit.record(actor.userId(), "SECTION_CREATED", "class_section", s.getId(), null);
        return toResponse(s);
    }

    @Transactional(readOnly = true)
    public List<SectionResponse> listSections() {
        return sections.findAllWithCourse().stream().map(this::toResponse).toList();
    }

    SectionResponse toResponse(ClassSection s) {
        return new SectionResponse(s.getId(), s.getCourse().getId(), s.getCourse().getCode(), s.getCourse().getTitle(),
                s.getSectionName(), s.getAcademicTerm(), enrollments.countByClassSectionIdAndStatus(s.getId(), EnrollmentStatus.ACTIVE));
    }

    // ---- enrollments ----

    @Transactional
    public EnrollmentResponse enroll(CreateEnrollmentRequest req, AuthUser actor) {
        Student s = students.findById(req.studentId()).orElseThrow(() -> ApiException.notFound("Student"));
        if (!s.isActive()) throw ApiException.conflict("STUDENT_INACTIVE", "Inactive students cannot be enrolled");
        if (!sections.existsById(req.classSectionId())) throw ApiException.notFound("Class section");
        Enrollment e = enrollments.findByStudentIdAndClassSectionId(s.getId(), req.classSectionId())
                .map(existing -> {
                    if (existing.getStatus() == EnrollmentStatus.ACTIVE)
                        throw ApiException.conflict("ALREADY_ENROLLED", "Student is already enrolled in this section");
                    existing.changeStatus(EnrollmentStatus.ACTIVE, clock.instant());
                    return existing;
                })
                .orElseGet(() -> enrollments.save(new Enrollment(s.getId(), req.classSectionId(), clock.instant())));
        audit.record(actor.userId(), "ENROLLMENT_ACTIVATED", "enrollment", e.getId(),
                Map.of("studentId", s.getId(), "classSectionId", req.classSectionId()));
        return toResponse(e, s);
    }

    @Transactional
    public EnrollmentResponse changeEnrollmentStatus(Long id, EnrollmentStatusRequest req, AuthUser actor) {
        Enrollment e = enrollments.findById(id).orElseThrow(() -> ApiException.notFound("Enrollment"));
        Student s = students.findById(e.getStudentId()).orElseThrow();
        if (req.status() == EnrollmentStatus.ACTIVE && !s.isActive())
            throw ApiException.conflict("STUDENT_INACTIVE", "Inactive students cannot be enrolled");
        e.changeStatus(req.status(), clock.instant());
        audit.record(actor.userId(), "ENROLLMENT_STATUS_CHANGED", "enrollment", id, Map.of("status", req.status().name()));
        return toResponse(e, s);
    }

    @Transactional(readOnly = true)
    public List<EnrollmentResponse> listEnrollments(Long classSectionId) {
        List<Enrollment> list = enrollments.findByClassSectionIdOrderById(classSectionId);
        Map<Long, Student> byId = students.findAllById(list.stream().map(Enrollment::getStudentId).toList()).stream()
                .collect(Collectors.toMap(Student::getId, Function.identity()));
        return list.stream().map(e -> toResponse(e, byId.get(e.getStudentId()))).toList();
    }

    // ---- faculty assignments ----

    @Transactional
    public AssignmentResponse assign(CreateAssignmentRequest req, AuthUser actor) {
        Faculty f = faculty.findById(req.facultyId()).orElseThrow(() -> ApiException.notFound("Faculty"));
        if (!sections.existsById(req.classSectionId())) throw ApiException.notFound("Class section");
        if (assignments.existsByFacultyIdAndClassSectionId(f.getId(), req.classSectionId()))
            throw ApiException.conflict("ALREADY_ASSIGNED", "Faculty is already assigned to this section");
        FacultyAssignment a = assignments.save(new FacultyAssignment(f.getId(), req.classSectionId()));
        audit.record(actor.userId(), "FACULTY_ASSIGNED", "faculty_assignment", a.getId(),
                Map.of("facultyId", f.getId(), "classSectionId", req.classSectionId()));
        return new AssignmentResponse(a.getId(), f.getId(), f.getDisplayName(), a.getClassSectionId());
    }

    @Transactional(readOnly = true)
    public List<AssignmentResponse> listAssignments(Long classSectionId) {
        return assignments.findByClassSectionId(classSectionId).stream().map(a -> {
            Faculty f = faculty.findById(a.getFacultyId()).orElseThrow();
            return new AssignmentResponse(a.getId(), f.getId(), f.getDisplayName(), a.getClassSectionId());
        }).toList();
    }

    // ---- audit ----

    @Transactional(readOnly = true)
    public Page<AuditEventResponse> audit(int page, int size) {
        return auditEvents.findAll(Paging.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .map(a -> new AuditEventResponse(a.getId(), a.getActorId(), a.getAction(), a.getEntityType(),
                        a.getEntityId(), a.getCreatedAt(), a.getMetadata()));
    }

    // ---- helpers ----

    private User createUser(String email, String password, Role role) {
        AuthService.requireBcryptLength(password);
        if (users.existsByEmailIgnoreCase(email)) throw ApiException.conflict("EMAIL_TAKEN", "Email is already registered");
        return users.save(new User(email, encoder.encode(password), role));
    }

    private Map<Long, User> usersById(List<Long> ids) {
        return users.findAllById(ids).stream().collect(Collectors.toMap(User::getId, Function.identity()));
    }

    /**
     * Retention rule (docs/privacy.md): face samples are kept only for active students with consent.
     * An inactive student who still has samples is flagged so an admin deletes them; nothing is deleted automatically.
     */
    private static StudentResponse toResponse(Student s, User u, FaceEnrollment f) {
        int samples = f == null ? 0 : f.getSampleCount();
        String faceStatus = f == null ? "NOT_STARTED" : f.getStatus().name();
        boolean review = s.getStatus() == RecordStatus.INACTIVE && samples > 0;
        return new StudentResponse(s.getId(), s.getStudentCode(), s.getDisplayName(), u.getEmail(), s.getStatus(),
                samples, faceStatus, review);
    }

    private static EnrollmentResponse toResponse(Enrollment e, Student s) {
        return new EnrollmentResponse(e.getId(), s.getId(), s.getStudentCode(), s.getDisplayName(), e.getClassSectionId(), e.getStatus());
    }
}
