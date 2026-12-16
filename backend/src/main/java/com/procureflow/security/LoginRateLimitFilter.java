package com.procureflow.security;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Pattern;

import com.procureflow.dto.ApiError;
import com.procureflow.entity.User;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers 429 to a client that has tried to sign in too often. The answer is the same whether or not
 * the account exists.
 *
 * <p>The client is identified by {@code request.getRemoteAddr()}. In production Tomcat replaces it
 * with Railway's {@code X-Real-IP} header, but only for requests arriving from a private network
 * address (the platform's proxy); a client cannot choose it. If no such header arrives, all visitors
 * share the proxy's address and therefore one per-client limit.
 */
class LoginRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimitFilter.class);
    private static final Pattern IP_LITERAL = Pattern.compile("[0-9a-fA-F:.]+");

    private final RequestMatcher loginRequest =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/auth/login");
    private final LoginRateLimiter limiter;
    private final JsonMapper jsonMapper;

    LoginRateLimitFilter(LoginRateLimiter limiter, JsonMapper jsonMapper) {
        this.limiter = limiter;
        this.jsonMapper = jsonMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !loginRequest.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Duration wait = limiter.tryAcquire(client(request), email(request));
        if (wait.isZero()) {
            chain.doFilter(request, response);
            return;
        }
        long seconds = Math.max(1, wait.plusMillis(999).toSeconds());
        long minutes = (seconds + 59) / 60;
        log.debug("Sign-in temporarily refused for client {}", client(request));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        jsonMapper.writeValue(response.getOutputStream(), new ApiError(HttpStatus.TOO_MANY_REQUESTS.value(),
                "Too many sign-in attempts. Try again in " + minutes + (minutes == 1 ? " minute." : " minutes.")));
    }

    static void recordSuccess(LoginRateLimiter limiter, HttpServletRequest request) {
        limiter.recordSuccess(client(request), email(request));
    }

    private static String email(HttpServletRequest request) {
        String email = request.getParameter("email");
        if (email == null) {
            return "";
        }
        String normalised = User.normaliseEmail(email);
        return normalised.length() > 254 ? normalised.substring(0, 254) : normalised;
    }

    /** One IPv6 user usually owns a whole /64, so those addresses are counted together. */
    static String client(HttpServletRequest request) {
        String address = request.getRemoteAddr();
        if (address == null || !IP_LITERAL.matcher(address).matches() || address.indexOf(':') < 0) {
            return address == null ? "unknown" : address.substring(0, Math.min(address.length(), 64));
        }
        try {
            byte[] bytes = InetAddress.getByName(address).getAddress(); // a literal, so no DNS lookup
            return bytes.length == 16 ? HexFormat.of().formatHex(bytes, 0, 8) + "/64" : address;
        } catch (UnknownHostException malformed) {
            return "unknown";
        }
    }
}
