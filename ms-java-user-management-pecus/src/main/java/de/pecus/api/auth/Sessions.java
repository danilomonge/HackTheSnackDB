package de.pecus.api.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Login tokens. Only their SHA-256 is stored; they expire after 30 days. */
@Component
public class Sessions {

    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate jdbc;

    public Sessions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    String open(long userId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("DELETE FROM app_session WHERE dd_expira < now()");
        jdbc.update("INSERT INTO app_session (dx_token_hash, fk_user_id, dd_expira) "
                + "VALUES (?, ?, now() + interval '30 days')", hash(token), userId);
        return token;
    }

    /** The user of an {@code Authorization: Bearer} header, or null. */
    Long userOf(String authorization) {
        String token = token(authorization);
        if (token == null) {
            return null;
        }
        List<Long> users = jdbc.queryForList(
                "SELECT fk_user_id FROM app_session WHERE dx_token_hash = ? AND dd_expira > now()",
                Long.class, hash(token));
        return users.isEmpty() ? null : users.get(0);
    }

    void close(String authorization) {
        String token = token(authorization);
        if (token != null) {
            jdbc.update("DELETE FROM app_session WHERE dx_token_hash = ?", hash(token));
        }
    }

    private static String token(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        return authorization.substring(7).trim();
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
