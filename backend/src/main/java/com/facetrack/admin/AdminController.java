package com.facetrack.admin;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import com.facetrack.admin.AdminDtos.*;
import com.facetrack.auth.AuthUser;
import com.facetrack.common.Paging;
import com.facetrack.recognition.RecognitionModelService;

import jakarta.validation.Valid;

/** All routes require ROLE_ADMIN (enforced in SecurityConfig). */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
    private final AdminService admin;
    private final RecognitionModelService models;

    public AdminController(AdminService admin, RecognitionModelService models) {
        this.admin = admin;
        this.models = models;
    }

    @PostMapping("/students")
    @ResponseStatus(HttpStatus.CREATED)
    public StudentResponse createStudent(@Valid @RequestBody CreateStudentRequest req, Authentication auth) {
        return admin.createStudent(req, AuthUser.from(auth));
    }

    @GetMapping("/students")
    public ResponseEntity<List<StudentResponse>> students(@RequestParam(defaultValue = "") String search,
                                                          @RequestParam(defaultValue = "false") boolean faceDataReview,
                                                          @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "200") int size) {
        return Paging.response(admin.listStudents(search, faceDataReview, page, size));
    }

    @PatchMapping("/students/{id}/status")
    public StudentResponse studentStatus(@PathVariable Long id, @Valid @RequestBody StatusChangeRequest req, Authentication auth) {
        return admin.changeStudentStatus(id, req, AuthUser.from(auth));
    }

    /** The new password works at once, and every earlier sign-in ends. */
    @PostMapping("/students/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetStudentPassword(@PathVariable Long id, @Valid @RequestBody PasswordResetRequest req, Authentication auth) {
        admin.resetStudentPassword(id, req, AuthUser.from(auth));
    }

    @PostMapping("/faculty")
    @ResponseStatus(HttpStatus.CREATED)
    public FacultyResponse createFaculty(@Valid @RequestBody CreateFacultyRequest req, Authentication auth) {
        return admin.createFaculty(req, AuthUser.from(auth));
    }

    @GetMapping("/faculty")
    public ResponseEntity<List<FacultyResponse>> faculty(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "200") int size) {
        return Paging.response(admin.listFaculty(page, size));
    }

    @PatchMapping("/faculty/{id}/status")
    public FacultyResponse facultyStatus(@PathVariable Long id, @Valid @RequestBody StatusChangeRequest req, Authentication auth) {
        return admin.changeFacultyStatus(id, req, AuthUser.from(auth));
    }

    @PostMapping("/faculty/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetFacultyPassword(@PathVariable Long id, @Valid @RequestBody PasswordResetRequest req, Authentication auth) {
        admin.resetFacultyPassword(id, req, AuthUser.from(auth));
    }

    @PostMapping("/courses")
    @ResponseStatus(HttpStatus.CREATED)
    public CourseResponse createCourse(@Valid @RequestBody CreateCourseRequest req, Authentication auth) {
        return admin.createCourse(req, AuthUser.from(auth));
    }

    @GetMapping("/courses")
    public List<CourseResponse> courses() { return admin.listCourses(); }

    @PostMapping("/class-sections")
    @ResponseStatus(HttpStatus.CREATED)
    public SectionResponse createSection(@Valid @RequestBody CreateSectionRequest req, Authentication auth) {
        return admin.createSection(req, AuthUser.from(auth));
    }

    @GetMapping("/class-sections")
    public List<SectionResponse> sections() { return admin.listSections(); }

    @PostMapping("/enrollments")
    @ResponseStatus(HttpStatus.CREATED)
    public EnrollmentResponse enroll(@Valid @RequestBody CreateEnrollmentRequest req, Authentication auth) {
        return admin.enroll(req, AuthUser.from(auth));
    }

    @GetMapping("/enrollments")
    public List<EnrollmentResponse> enrollments(@RequestParam Long classSectionId) {
        return admin.listEnrollments(classSectionId);
    }

    @PatchMapping("/enrollments/{id}/status")
    public EnrollmentResponse enrollmentStatus(@PathVariable Long id, @Valid @RequestBody EnrollmentStatusRequest req, Authentication auth) {
        return admin.changeEnrollmentStatus(id, req, AuthUser.from(auth));
    }

    @PostMapping("/faculty-assignments")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentResponse assign(@Valid @RequestBody CreateAssignmentRequest req, Authentication auth) {
        return admin.assign(req, AuthUser.from(auth));
    }

    @GetMapping("/faculty-assignments")
    public List<AssignmentResponse> assignments(@RequestParam Long classSectionId) {
        return admin.listAssignments(classSectionId);
    }

    @GetMapping("/recognition-models")
    public List<ModelResponse> recognitionModels() { return models.list(); }

    @PostMapping("/recognition-models")
    @ResponseStatus(HttpStatus.CREATED)
    public ModelResponse createModel(@Valid @RequestBody CreateModelRequest req, Authentication auth) {
        return models.create(req, AuthUser.from(auth));
    }

    @PostMapping("/recognition-models/{modelId}/activate")
    public ModelResponse activate(@PathVariable Long modelId, Authentication auth) {
        return models.activate(modelId, AuthUser.from(auth));
    }

    @GetMapping("/audit-events")
    public ResponseEntity<List<AuditEventResponse>> audit(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "100") int size) {
        return Paging.response(admin.audit(page, size));
    }
}
