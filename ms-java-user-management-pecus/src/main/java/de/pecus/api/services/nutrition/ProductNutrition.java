package de.pecus.api.services.nutrition;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import de.pecus.api.limits.FixedWindowLimiter;

/**
 * Nutrition facts per 100 g of every product, calculated from its newest saved recipe
 * and kept in the table {@code product_nutrition} (created if it is missing).
 *
 * <p>The calculation runs in the background: after a recipe was saved, and for products
 * without current values whenever the list is read.
 */
@Component
public class ProductNutrition implements InitializingBean {

    static final List<String> NUTRIENTS = List.of("kcal", "fat", "carbs", "protein", "sodium");
    /** Stored values are calculated again after this time, so they follow better food data. */
    static final int MAX_AGE_DAYS = 30;
    /** Leaves most of the hourly USDA requests to the visitors. */
    static final int LOOKUPS_PER_HOUR = 300;
    private static final int PRODUCTS_PER_RUN = 50;
    private static final int MAX_FAILURES = 3;

    private static final Logger LOG = LoggerFactory.getLogger(ProductNutrition.class);

    private static final String NEWEST = "SELECT DISTINCT ON (fk_product_id) fk_product_id, pk_id FROM evaluation "
            + "WHERE dn_activo ORDER BY fk_product_id, dd_fecha_creacion DESC, pk_id DESC";

    private record Line(String name, double share) {
    }

    /** @param incomplete the nutrients that some ingredient has no value for: the real total may be higher */
    record Totals(Map<String, Double> values, List<String> incomplete, List<String> missing, double missingShare) {
    }

    private final JdbcTemplate jdbc;
    private final NutritionService nutrition;
    private final FixedWindowLimiter lookups;
    private final AtomicBoolean running = new AtomicBoolean();

    @Autowired
    public ProductNutrition(JdbcTemplate jdbc, NutritionService nutrition) {
        this(jdbc, nutrition, LOOKUPS_PER_HOUR);
    }

    public ProductNutrition(JdbcTemplate jdbc, NutritionService nutrition, int lookupsPerHour) {
        this.jdbc = jdbc;
        this.nutrition = nutrition;
        this.lookups = new FixedWindowLimiter(lookupsPerHour, Duration.ofHours(1).toMillis(), Clock.systemUTC());
    }

    @Override
    public void afterPropertiesSet() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS product_nutrition ("
                + "fk_product_id bigint PRIMARY KEY REFERENCES product (pk_id) ON DELETE CASCADE, "
                + "fk_evaluation_id bigint NOT NULL REFERENCES evaluation (pk_id) ON DELETE CASCADE, "
                + "dn_kcal double precision, dn_fat double precision, dn_carbs double precision, "
                + "dn_protein double precision, dn_sodium double precision, "
                + "dx_incomplete text NOT NULL, dx_missing text NOT NULL, "
                + "dn_missing_share double precision NOT NULL, "
                + "dd_calculated timestamptz NOT NULL DEFAULT now())");
        // Keeps Supabase's public Data API away from it (the API owns the table).
        jdbc.execute("ALTER TABLE product_nutrition ENABLE ROW LEVEL SECURITY");
    }

    /** Product id -> values of its newest recipe, for every product this user can see and that is calculated already. */
    public Map<Long, Map<String, Object>> all(Long user) {
        Map<Long, Map<String, Object>> all = new TreeMap<>();
        jdbc.query("SELECT n.* FROM product_nutrition n JOIN (" + NEWEST + ") e ON e.pk_id = n.fk_evaluation_id "
                + "JOIN product p ON p.pk_id = n.fk_product_id WHERE p.dn_activo "
                + "AND (NOT p.dn_private OR p.dn_usuario_creador = ?)", row -> {
                    Map<String, Object> values = new LinkedHashMap<>();
                    for (String nutrient : NUTRIENTS) {
                        values.put(nutrient, row.getObject("dn_" + nutrient));
                    }
                    values.put("incomplete", split(row.getString("dx_incomplete")));
                    values.put("missing", split(row.getString("dx_missing")));
                    values.put("missingShare", row.getDouble("dn_missing_share"));
                    all.put(row.getLong("fk_product_id"), values);
                }, user);
        return all;
    }

    @TransactionalEventListener
    public void onRecipeSaved(RecipeSaved event) {
        refreshSoon();
    }

    /** Starts {@link #refresh} in the background unless it is running already. */
    public void refreshSoon() {
        if (!nutrition.hasUsdaKey() || !running.compareAndSet(false, true)) {
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                refresh();
            } catch (RuntimeException e) {
                LOG.warn("Product nutrition could not be calculated: {}", e.toString());
            } finally {
                running.set(false);
            }
        }, "product-nutrition");
        thread.setDaemon(true);
        thread.start();
    }

    /** Calculates the products whose values are missing, outdated or older than their newest recipe. */
    public void refresh() {
        // In random order, so that one product that always fails never blocks the others.
        List<long[]> pending = jdbc.query("SELECT e.fk_product_id, e.pk_id FROM (" + NEWEST + ") e "
                + "JOIN product p ON p.pk_id = e.fk_product_id AND p.dn_activo "
                + "LEFT JOIN product_nutrition n ON n.fk_product_id = e.fk_product_id "
                + "WHERE n.fk_evaluation_id IS DISTINCT FROM e.pk_id "
                + "OR n.dd_calculated < now() - make_interval(days => ?) ORDER BY random() LIMIT ?",
                (row, n) -> new long[] {row.getLong(1), row.getLong(2)}, MAX_AGE_DAYS, PRODUCTS_PER_RUN);
        int failures = 0;
        for (long[] ids : pending) {
            try {
                Totals totals = calculate(ids[1]);
                if (totals == null) {
                    return; // enough lookups for this hour
                }
                store(ids[0], ids[1], totals);
            } catch (UpstreamException e) {
                // Values of a failed lookup are unknown, not missing: nothing is stored.
                if (++failures >= MAX_FAILURES) {
                    return;
                }
            }
        }
    }

    private Totals calculate(long evaluationId) throws UpstreamException {
        List<Line> lines = jdbc.query("SELECT s.dx_name, r.dn_ingredient_mean FROM result_item r "
                + "JOIN substance s ON s.pk_id = r.fk_substance_id "
                + "WHERE r.fk_evaluation_id = ? AND r.dn_activo AND r.dn_ingredient_mean > 0 ORDER BY r.pk_id",
                (row, n) -> new Line(row.getString(1), row.getDouble(2)), evaluationId);
        Map<String, Double> sums = new LinkedHashMap<>();
        List<String> incomplete = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        double missingShare = 0;
        for (Line line : lines) {
            if (lookups.tryAcquire("lookups") > 0) {
                return null;
            }
            Map<String, Object> facts = nutrition.lookupUsda(Glossary.english(line.name()));
            if (facts == null) {
                missing.add(line.name());
                missingShare += line.share();
            }
            for (String nutrient : NUTRIENTS) {
                if (facts != null && facts.get(nutrient) instanceof Double value) {
                    sums.merge(nutrient, value * line.share() / 100, Double::sum);
                } else if (!incomplete.contains(nutrient)) {
                    incomplete.add(nutrient);
                }
            }
        }
        return new Totals(sums, incomplete, missing, missingShare);
    }

    private void store(long productId, long evaluationId, Totals totals) {
        Map<String, Double> values = totals.values();
        jdbc.update("INSERT INTO product_nutrition (fk_product_id, fk_evaluation_id, dn_kcal, dn_fat, dn_carbs, "
                + "dn_protein, dn_sodium, dx_incomplete, dx_missing, dn_missing_share) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (fk_product_id) DO UPDATE SET "
                + "fk_evaluation_id = excluded.fk_evaluation_id, dn_kcal = excluded.dn_kcal, dn_fat = excluded.dn_fat, "
                + "dn_carbs = excluded.dn_carbs, dn_protein = excluded.dn_protein, dn_sodium = excluded.dn_sodium, "
                + "dx_incomplete = excluded.dx_incomplete, dx_missing = excluded.dx_missing, "
                + "dn_missing_share = excluded.dn_missing_share, dd_calculated = now()",
                productId, evaluationId, values.get("kcal"), values.get("fat"), values.get("carbs"),
                values.get("protein"), values.get("sodium"), String.join("\n", totals.incomplete()),
                String.join("\n", totals.missing()), totals.missingShare());
    }

    private static List<String> split(String lines) {
        return lines.isEmpty() ? List.of() : Arrays.asList(lines.split("\n"));
    }
}
