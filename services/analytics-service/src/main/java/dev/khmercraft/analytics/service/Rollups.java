package dev.khmercraft.analytics.service;

import dev.khmercraft.analytics.domain.DateRange;
import dev.khmercraft.analytics.domain.StoreDay;
import java.sql.Date;
import java.sql.Timestamp;
import java.util.Collection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@code daily_rollups}: rebuilt from {@code fact_sales} for each affected store and market day after every change,
 * so a late status change or refund corrects history (§21.6, ANA-3). Cancelled and voided orders are left out
 * (Q-118). Runs in the caller's transaction.
 */
@Component
public class Rollups {

    static final String COUNTED = "status NOT IN ('CANCELLED', 'VOIDED')";

    private final JdbcTemplate jdbc;

    public Rollups(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void rebuild(Collection<StoreDay> keys) {
        for (StoreDay key : keys) {
            DateRange day = new DateRange(key.day(), key.day());
            jdbc.update("DELETE FROM daily_rollups WHERE store_id = ? AND day = ?", key.storeId(), Date.valueOf(key.day()));
            jdbc.update("INSERT INTO daily_rollups (store_id, day, orders, units, gross, refunded, net) "
                    + "SELECT ?, ?, count(DISTINCT order_id), sum(quantity), sum(gross), sum(refunded), sum(net) "
                    + "FROM fact_sales WHERE store_id = ? AND ordered_at >= ? AND ordered_at < ? AND " + COUNTED
                    + " HAVING count(*) > 0",
                    key.storeId(), Date.valueOf(key.day()), key.storeId(), Timestamp.from(day.start()),
                    Timestamp.from(day.end()));
        }
    }
}
