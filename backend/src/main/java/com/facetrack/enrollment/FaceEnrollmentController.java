package com.facetrack.enrollment;

import java.io.IOException;

import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import com.facetrack.auth.AuthUser;
import com.facetrack.enrollment.EnrollmentDtos.*;

import jakarta.validation.Valid;

/** Admin-only (enforced by the /api/v1/admin/** rule in SecurityConfig). */
@RestController
@RequestMapping("/api/v1/admin")
public class FaceEnrollmentController {
    private final FaceEnrollmentService service;

    public FaceEnrollmentController(FaceEnrollmentService service) { this.service = service; }

    @GetMapping("/students/{id}/face-enrollment")
    public EnrollmentStatusResponse status(@PathVariable Long id) {
        return service.status(id);
    }

    @PostMapping("/students/{id}/face-enrollment/consent")
    public EnrollmentStatusResponse consent(@PathVariable Long id, @Valid @RequestBody ConsentRequest req, Authentication auth) {
        return service.recordConsent(id, AuthUser.from(auth));
    }

    @PostMapping(value = "/students/{id}/face-enrollment/samples", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SampleResult sample(@PathVariable Long id, @RequestPart("image") MultipartFile image, Authentication auth) throws IOException {
        return service.addSample(id, image.getBytes(), image.getContentType(), AuthUser.from(auth));
    }

    @DeleteMapping("/students/{id}/face-enrollment")
    public DeletionResult delete(@PathVariable Long id, Authentication auth) {
        return service.delete(id, AuthUser.from(auth));
    }

    @GetMapping("/recognition-models/in-use")
    public ModelInUse modelInUse() {
        return service.modelInUse();
    }

    @PostMapping("/recognition-models/in-use/accept")
    public ModelInUse useRunningModel(Authentication auth) {
        return service.useRunningModel(AuthUser.from(auth));
    }

    @PostMapping("/recognition-models/train")
    public TrainingResult train(Authentication auth) {
        return service.train(AuthUser.from(auth));
    }
}
