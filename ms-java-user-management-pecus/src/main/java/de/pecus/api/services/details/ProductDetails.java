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

    /** @param photoVersion changes with every new photo; null without a photo */
    public record Details(String description, Long photoVersion) {
    }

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
        // Keeps Supabase's public Data API away from it (the API owns the table).
        jdbc.execute("ALTER TABLE product_details ENABLE ROW LEVEL SECURITY");
    }

    public boolean productExists(long productId) {
        return jdbc.queryForObject("SELECT count(*) FROM product WHERE pk_id = ? AND dn_activo",
                Integer.class, productId) > 0;
    }

    public Details find(long productId) {
        List<Details> found = jdbc.query(
                "SELECT dx_description, dn_photo_version, by_photo IS NOT NULL AS photo "
                        + "FROM product_details WHERE fk_product_id = ?",
                (row, n) -> new Details(row.getString(1), row.getBoolean(3) ? row.getLong(2) : null), productId);
        return found.isEmpty() ? new Details("", null) : found.get(0);
    }

    /** Product id -> photo version of every active product with a photo. */
    public Map<Long, Long> photoVersions() {
        Map<Long, Long> versions = new HashMap<>();
        jdbc.query("SELECT fk_product_id, dn_photo_version FROM product_details JOIN product ON pk_id = fk_product_id "
                + "WHERE by_photo IS NOT NULL AND dn_activo", row -> {
                    versions.put(row.getLong(1), row.getLong(2));
                });
        return versions;
    }

    public void describe(long productId, String description) {
        jdbc.update("INSERT INTO product_details (fk_product_id, dx_description) VALUES (?, ?) "
                + "ON CONFLICT (fk_product_id) DO UPDATE SET dx_description = excluded.dx_description",
                productId, description);
    }

    /** The photo of an active product, or null. */
    public byte[] photo(long productId) {
        List<byte[]> found = jdbc.query("SELECT by_photo FROM product_details JOIN product ON pk_id = fk_product_id "
                + "WHERE fk_product_id = ? AND dn_activo", (row, n) -> row.getBytes(1), productId);
        return found.isEmpty() ? null : found.get(0);
    }

    /** False if no more photos can be stored. */
    public boolean storePhoto(long productId, byte[] jpeg) {
        int others = jdbc.queryForObject("SELECT count(*) FROM product_details "
                + "WHERE by_photo IS NOT NULL AND fk_product_id <> ?", Integer.class, productId);
        if (others >= MAX_PHOTOS) {
            return false;
        }
        jdbc.update("INSERT INTO product_details (fk_product_id, by_photo, dn_photo_version) VALUES (?, ?, 1) "
                + "ON CONFLICT (fk_product_id) DO UPDATE SET by_photo = excluded.by_photo, "
                + "dn_photo_version = product_details.dn_photo_version + 1", productId, jpeg);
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
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String ticket = HexFormat.of().formatHex(bytes);
        tickets.put(ticket, new Ticket(productId, now + TICKET_MILLIS));
        return ticket;
    }

    /** The product a ticket is for, or null; a ticket works once. */
    public synchronized Long redeem(String ticket) {
        Ticket found = tickets.remove(ticket);
        return found == null || found.expires() <= clock.millis() ? null : found.productId();
    }
}
