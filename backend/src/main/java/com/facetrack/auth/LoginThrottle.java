package com.facetrack.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.facetrack.common.ApiException;

/**
 * Slows down password guessing: after 10 wrong passwords for one email, that email is refused for the rest of a
 * 15-minute window. Unknown emails are counted too, so the answer does not reveal which accounts exist.
 * Kept in memory: a restart clears it, and several backend instances would each count on their own.
 */
@Component
public class LoginThrottle {
    static final int MAX_FAILURES = 10;
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MAX_TRACKED = 10_000;

    private record Attempts(Instant since, int count) {}

    private final Clock clock;
    private final Map<String, Attempts> byEmail = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Attempts> eldest) {
            return size() > MAX_TRACKED; // made-up emails cannot fill the memory
        }
    };

    public LoginThrottle(Clock clock) { this.clock = clock; }

    /** Call before checking a password. Counting first means parallel guesses cannot slip past the limit. */
    public synchronized void attempt(String email) {
        Instant now = clock.instant();
        Attempts a = byEmail.get(key(email));
        if (a == null || !now.isBefore(a.since().plus(WINDOW))) a = new Attempts(now, 0);
        if (a.count() >= MAX_FAILURES)
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS", "Too many wrong passwords. Try again in 15 minutes");
        byEmail.put(key(email), new Attempts(a.since(), a.count() + 1));
    }

    /** Call after a correct password or an admin reset. */
    public synchronized void clear(String email) { byEmail.remove(key(email)); }

    private static String key(String email) { return email.toLowerCase(Locale.ROOT); }
}
