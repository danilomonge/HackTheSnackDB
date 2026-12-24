package de.pecus.api.auth;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Accounts: a user name and a password, nothing else (no e-mail, so there is no
 * password recovery).
 *
 * <pre>
 * POST /auth/register {"username", "password"}  201 {"token", "username"}
 * POST /auth/login    {"username", "password"}  200 {"token", "username"}
 * POST /auth/logout   (Authorization: Bearer)   204
 * </pre>
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9_.-]{3,30}");
    /** Verified for unknown names too, so that answer times do not reveal them. */
    private static final String NO_USER_HASH = Passwords.hash("no such user");

    private final JdbcTemplate jdbc;
    private final Sessions sessions;

    AuthController(JdbcTemplate jdbc, Sessions sessions) {
        this.jdbc = jdbc;
        this.sessions = sessions;
    }

    @PostMapping("/register")
    public ResponseEntity<Map<String, String>> register(@RequestBody Map<String, Object> body) {
        String username = username(body);
        String password = password(body);
        if (!USERNAME.matcher(username).matches()) {
            return detail(HttpStatus.BAD_REQUEST, "User names have 3 to 30 letters, digits, dots, - or _.");
        }
        if (password.length() < 8 || password.length() > 128) {
            return detail(HttpStatus.BAD_REQUEST, "Passwords have 8 to 128 characters.");
        }
        try {
            Long id = jdbc.queryForObject(
                    "INSERT INTO app_user (dx_username, dx_password_hash) VALUES (?, ?) RETURNING pk_id",
                    Long.class, username, Passwords.hash(password));
            return session(HttpStatus.CREATED, id, username);
        } catch (DuplicateKeyException e) {
            return detail(HttpStatus.CONFLICT, "This user name is taken.");
        }
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, String>> login(@RequestBody Map<String, Object> body) {
        String username = username(body);
        String password = password(body);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT pk_id, dx_password_hash FROM app_user WHERE dx_username = ?",
                // Only names that can exist reach the database (it rejects NUL characters).
                USERNAME.matcher(username).matches() ? username : "");
        String stored = rows.isEmpty() ? NO_USER_HASH : (String) rows.get(0).get("dx_password_hash");
        boolean matches = password.length() <= 128 && Passwords.matches(password, stored);
        if (rows.isEmpty() || !matches) {
            return detail(HttpStatus.UNAUTHORIZED, "Wrong user name or password.");
        }
        return session(HttpStatus.OK, ((Number) rows.get(0).get("pk_id")).longValue(), username);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        sessions.close(authorization);
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<Map<String, String>> session(HttpStatus status, long userId, String username) {
        return ResponseEntity.status(status).body(Map.of("token", sessions.open(userId), "username", username));
    }

    private static ResponseEntity<Map<String, String>> detail(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("detail", message));
    }

    private static String username(Map<String, Object> body) {
        return body.get("username") instanceof String name ? name.trim().toLowerCase(Locale.ROOT) : "";
    }

    private static String password(Map<String, Object> body) {
        return body.get("password") instanceof String password ? password : "";
    }
}
