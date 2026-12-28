package com.facetrack.common;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Rules for a copy that anyone on the internet may open (PUBLIC_DEMO=true, deploy/public-demo). The sign-ins there are
 * public, so the usual role checks are not enough:
 * <ul>
 * <li>only signing in and the attendance workflow may change data; accounts, classes, faces and models are view-only</li>
 * <li>only the sample photos that ship with the demo are checked, so nobody's real face is processed</li>
 * <li>free text is replaced, because the next visitor would read it</li>
 * </ul>
 * Off by default, and then every method lets everything through.
 */
@Component
public class PublicDemo implements HandlerInterceptor, WebMvcConfigurer {
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final boolean enabled;
    private final Set<String> samplePhotos;

    PublicDemo(@Value("${facetrack.public-demo.enabled:false}") boolean enabled,
               @Value("${facetrack.public-demo.photos:}") String photoFolder) {
        this.enabled = enabled;
        this.samplePhotos = enabled ? hashes(Path.of(photoFolder)) : Set.of();
    }

    public boolean enabled() { return enabled; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (enabled) registry.addInterceptor(this);
    }

    /** Lists what is allowed, so a new endpoint that changes data is closed here until someone decides otherwise. */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)); // as written in the controller
        boolean allowed = READ_METHODS.contains(request.getMethod())
                || HttpMethod.POST.matches(request.getMethod())
                   && (path.equals("/api/v1/auth/login") || path.equals("/api/v1/attendance-sessions") || path.startsWith("/api/v1/attendance-sessions/"));
        if (!allowed)
            throw new ApiException(HttpStatus.FORBIDDEN, "PUBLIC_DEMO_READ_ONLY", "This is view-only in the public demo");
        return true;
    }

    public void requireSamplePhoto(byte[] image) {
        if (enabled && !samplePhotos.contains(sha256(image)))
            throw new ApiException(HttpStatus.FORBIDDEN, "PUBLIC_DEMO_SAMPLE_ONLY", "The public demo accepts only its own sample photos");
    }

    public String text(String written, String replacement) {
        return enabled ? replacement : written;
    }

    private static Set<String> hashes(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            Set<String> found = new HashSet<>();
            for (Path f : files.filter(Files::isRegularFile).toList()) found.add(sha256(Files.readAllBytes(f)));
            return Set.copyOf(found);
        } catch (IOException e) {
            throw new UncheckedIOException("The public demo needs its sample photos (PUBLIC_DEMO_PHOTOS)", e);
        }
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
