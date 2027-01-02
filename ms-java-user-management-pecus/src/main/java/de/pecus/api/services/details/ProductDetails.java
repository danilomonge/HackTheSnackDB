package de.pecus.api.services.details;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The description and the photo that the owner added to a product. The table is created
 * if it is missing, so a deployment needs no manual migration.
 */
@Component
public class ProductDetails implements InitializingBean {

    public static final int MAX_DESCRIPTION = 1000;
    /** Photos kept in total (about 100 KB each), so that they never fill the free database. */
    static final int MAX_PHOTOS = 1500;
    static final long TICKET_MILLIS = 10 * 60_000L;
    private static final int MAX_TICKETS = 1000;

    /**
     * @param photoVersion changes with every new photo; null without a photo
     * @param photoPublic  everyone may see the photo: a moderator approved it and the product is not private
     * @param photoKey     opens a photo that is not public
     */
    public record Details(String description, Long photoVersion, boolean photoPublic, String photoKey,
            boolean isPrivate) {
    }

    /** A photo that waits for a moderator. */
    public record PendingPhoto(long productId, String name, long photoVersion, String photoKey) {
    }

    public record Photo(byte[] jpeg, boolean isPublic) {
    }

    private static final String PUBLIC_PHOTO = "(d.dn_photo_approved AND NOT p.dn_private)";
    private static final int MAX_PENDING = 50;

    private record Ticket(long productId, long expires) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Ticket> tickets = new HashMap<>();

    @Autowired
    public ProductDetails(JdbcTemplate jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    ProductDetails(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void afterPropertiesSet() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS product_details ("
                + "fk_product_id bigint PRIMARY KEY REFERENCES product (pk_id) ON DELETE CASCADE, "
                + "dx_description varchar(" + MAX_DESCRIPTION + ") NOT NULL DEFAULT '', "
                + "by_photo bytea, "
                + "dn_photo_version bigint NOT NULL DEFAULT 0)");
        // Photos are shown to others once a moderator approved them. Until then, and for private
        // products, the address needs the key: an image cannot send the login.
        jdbc.execute("ALTER TABLE product_details "
                + "ADD COLUMN IF NOT EXISTS dn_photo_approved boolean NOT NULL DEFAULT false, "
                + "ADD COLUMN IF NOT EXISTS dx_photo_key varchar(64) NOT NULL DEFAULT ''");
        // Keeps Supabase's public Data API away from it (the API owns the table).
        jdbc.execute("ALTER TABLE product_details ENABLE ROW LEVEL SECURITY");
    }

    public boolean isVisible(long productId, Long user) {
        return jdbc.queryForObject("SELECT count(*) FROM product WHERE pk_id = ? AND dn_activo "
                + "AND (NOT dn_private OR dn_usuario_creador = ?)", Integer.class, productId, user) > 0;
    }

    public Details find(long productId) {
        return jdbc.queryForObject("SELECT coalesce(d.dx_description, ''), d.dn_photo_version, d.by_photo IS NOT NULL, "
                + "coalesce(" + PUBLIC_PHOTO + ", false), d.dx_photo_key, p.dn_private "
                + "FROM product p LEFT JOIN product_details d ON d.fk_product_id = p.pk_id WHERE p.pk_id = ?",
                (row, n) -> row.getBoolean(3)
                        ? new Details(row.getString(1), row.getLong(2), row.getBoolean(4), row.getString(5), row.getBoolean(6))
                        : new Details(row.getString(1), null, false, null, row.getBoolean(6)), productId);
    }

    /** Calls back for every photo this user can see: the public ones and those of their own products. */
    public void photos(Long user, PhotoReader reader) {
        jdbc.query("SELECT p.pk_id, d.dn_photo_version, " + PUBLIC_PHOTO + ", d.dx_photo_key "
                + "FROM product_details d JOIN product p ON p.pk_id = d.fk_product_id "
                + "WHERE d.by_photo IS NOT NULL AND p.dn_activo AND (" + PUBLIC_PHOTO + " OR p.dn_usuario_creador = ?)",
                row -> {
                    reader.read(row.getLong(1), row.getLong(2), row.getBoolean(3) ? null : row.getString(4));
                }, user);
    }

    /** {@code key} is null for a public photo. */
    public interface PhotoReader {
        void read(long productId, long version, String key);
    }

    public List<PendingPhoto> pendingPhotos() {
        return jdbc.query("SELECT p.pk_id, p.dx_name, d.dn_photo_version, d.dx_photo_key "
                + "FROM product_details d JOIN product p ON p.pk_id = d.fk_product_id "
                + "WHERE d.by_photo IS NOT NULL AND NOT d.dn_photo_approved AND p.dn_activo AND NOT p.dn_private "
                + "ORDER BY p.pk_id LIMIT " + MAX_PENDING,
                (row, n) -> new PendingPhoto(row.getLong(1), row.getString(2), row.getLong(3), row.getString(4)));
    }

    /** False if that photo is gone, e.g. because the owner has replaced it in the meantime. */
    public boolean approvePhoto(long productId, long version) {
        return jdbc.update("UPDATE product_details SET dn_photo_approved = true "
                + "WHERE fk_product_id = ? AND dn_photo_version = ? AND by_photo IS NOT NULL", productId, version) > 0;
    }

    /** False if the photo is not {@code version} any more. */
    public boolean rejectPhoto(long productId, long version) {
        return jdbc.update("UPDATE product_details SET by_photo = NULL "
                + "WHERE fk_product_id = ? AND dn_photo_version = ? AND by_photo IS NOT NULL", productId, version) > 0;
    }

    /** Throws DuplicateKeyException if a product becomes public whose name is taken. */
    public void setPrivate(long productId, boolean isPrivate) {
        jdbc.update("UPDATE product SET dn_private = ? WHERE pk_id = ?", isPrivate, productId);
    }

    public void describe(long productId, String description) {
        jdbc.update("INSERT INTO product_details (fk_product_id, dx_description) VALUES (?, ?) "
                + "ON CONFLICT (fk_product_id) DO UPDATE SET dx_description = excluded.dx_description",
                productId, description);
    }

    /** The photo of an active product, or null if there is none or it is not public and the key is wrong. */
    public Photo photo(long productId, String key) {
        List<Photo> found = jdbc.query("SELECT d.by_photo, " + PUBLIC_PHOTO
                + " FROM product_details d JOIN product p ON p.pk_id = d.fk_product_id "
                + "WHERE p.pk_id = ? AND p.dn_activo AND d.by_photo IS NOT NULL "
                + "AND (" + PUBLIC_PHOTO + " OR (d.dx_photo_key <> '' AND d.dx_photo_key = ?))",
                (row, n) -> new Photo(row.getBytes(1), row.getBoolean(2)), productId, key);
        return found.isEmpty() ? null : found.get(0);
    }

    /** False if no more photos can be stored. */
    public boolean storePhoto(long productId, byte[] jpeg) {
        int others = jdbc.queryForObject("SELECT count(*) FROM product_details "
                + "WHERE by_photo IS NOT NULL AND fk_product_id <> ?", Integer.class, productId);
        if (others >= MAX_PHOTOS) {
            return false;
        }
        jdbc.update("INSERT INTO product_details (fk_product_id, by_photo, dn_photo_version, dx_photo_key, dn_photo_approved) "
                // A moderator's own photos need no review.
                + "VALUES (?, ?, 1, ?, EXISTS (SELECT 1 FROM product p JOIN app_user u ON u.pk_id = p.dn_usuario_creador "
                + "WHERE p.pk_id = ? AND u.dn_moderator)) "
                + "ON CONFLICT (fk_product_id) DO UPDATE SET by_photo = excluded.by_photo, "
                + "dn_photo_version = product_details.dn_photo_version + 1, dx_photo_key = excluded.dx_photo_key, "
                + "dn_photo_approved = excluded.dn_photo_approved", productId, jpeg, randomHex(), productId);
        return true;
    }

    public void removePhoto(long productId) {
        jdbc.update("UPDATE product_details SET by_photo = NULL WHERE fk_product_id = ?", productId);
    }

    /**
     * Permission to upload one photo within ten minutes. The app's file picker sends the
     * file straight from the browser and cannot add the login to that request.
     */
    public synchronized String openTicket(long productId) {
        long now = clock.millis();
        tickets.values().removeIf(ticket -> ticket.expires() <= now);
        if (tickets.size() >= MAX_TICKETS) {
            return null;
        }
        String ticket = randomHex();
        tickets.put(ticket, new Ticket(productId, now + TICKET_MILLIS));
        return ticket;
    }

    private String randomHex() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** The product a ticket is for, or null; a ticket works once. */
    public synchronized Long redeem(String ticket) {
        Ticket found = tickets.remove(ticket);
        return found == null || found.expires() <= clock.millis() ? null : found.productId();
    }
}
