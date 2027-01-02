package de.pecus.api.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * A product, with its recipe and saved versions, may only be changed by its creator.
 * Moderators (app_user.dn_moderator, set in the database) also review photos.
 */
@Component
public class Ownership {

    public static final String MESSAGE = "This product belongs to another account";

    private final JdbcTemplate jdbc;

    public Ownership(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean mayChange(long productId) {
        Long user = CurrentUser.id();
        return user != null && jdbc.queryForObject(
                "SELECT count(*) FROM product WHERE pk_id = ? AND dn_usuario_creador = ?",
                Integer.class, productId, user) > 0;
    }

    public boolean isModerator() {
        Long user = CurrentUser.id();
        return user != null && jdbc.queryForObject(
                "SELECT count(*) FROM app_user WHERE pk_id = ? AND dn_moderator", Integer.class, user) > 0;
    }
}
