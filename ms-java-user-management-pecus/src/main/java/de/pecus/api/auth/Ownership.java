package de.pecus.api.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** A product, with its recipe and saved versions, may only be changed by its creator. */
@Component
public class Ownership {

    public static final String MESSAGE = "This product belongs to another account";

    private final JdbcTemplate jdbc;
    private final Sessions sessions;

    public Ownership(JdbcTemplate jdbc, Sessions sessions) {
        this.jdbc = jdbc;
        this.sessions = sessions;
    }

    public boolean mayChange(long productId) {
        return isOwner(productId, CurrentUser.id());
    }

    /** The same for a request that only reads, where the login is optional. */
    public boolean isOwner(long productId, String authorization) {
        return isOwner(productId, sessions.userOf(authorization));
    }

    private boolean isOwner(long productId, Long user) {
        return user != null && jdbc.queryForObject(
                "SELECT count(*) FROM product WHERE pk_id = ? AND dn_usuario_creador = ?",
                Integer.class, productId, user) > 0;
    }
}
