package com.facetrack.common;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Gives every request an id that appears in each log line, in the X-Request-Id response header and in the
 * recognition service's logs, so one check-in can be followed across both services.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE) // before Spring Security, so 401 and 403 responses carry the id too
public class RequestIdFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    /** A caller's id is reused only if it is a plain token: free text could forge log lines. */
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    /** The current request's id, or a new one outside a request. */
    public static String current() {
        String id = MDC.get(MDC_KEY);
        return id != null ? id : UUID.randomUUID().toString();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String given = req.getHeader(HEADER);
        String id = given != null && SAFE.matcher(given).matches() ? given : UUID.randomUUID().toString();
        long started = System.nanoTime();
        MDC.put(MDC_KEY, id);
        res.setHeader(HEADER, id);
        try {
            chain.doFilter(req, res);
        } finally {
            if (!req.getRequestURI().startsWith("/actuator/health")) {
                // The route pattern, not the URL, so record ids stay out of the logs.
                Object route = req.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                String pattern = route == null ? "unmatched" : route.toString();
                long ms = (System.nanoTime() - started) / 1_000_000;
                // Key-values become fields in JSON output; the plain console format shows only the message.
                log.atInfo().addKeyValue("method", req.getMethod()).addKeyValue("route", pattern)
                        .addKeyValue("httpStatus", res.getStatus()).addKeyValue("ms", ms)
                        .log("{} {} -> {} in {} ms", req.getMethod(), pattern, res.getStatus(), ms);
            }
            MDC.remove(MDC_KEY);
        }
    }
}
