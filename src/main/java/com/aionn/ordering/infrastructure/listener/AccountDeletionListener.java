package com.aionn.ordering.infrastructure.listener;

import com.aionn.contracts.event.identity.AccountDeletedIntegrationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases personal ordering data of a deleted account: the shopping cart and placement idempotency
 * records are removed, while orders and returns are kept for accounting with the buyer identifier
 * pseudonymised and delivery address fields cleared.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountDeletionListener {

    private final JdbcTemplate jdbcTemplate;

    @EventListener
    @Transactional
    public void onAccountDeleted(AccountDeletedIntegrationEvent event) {
        String userId = event.userId();
        int carts = jdbcTemplate.update("DELETE FROM carts WHERE user_id = ?", userId);
        int operations = jdbcTemplate.update("DELETE FROM order_placement_operations WHERE user_id = ?", userId);
        int orders = jdbcTemplate.update(
                "UPDATE orders SET user_id = 'deleted:' || LEFT(MD5(?), 16), address_id = NULL, "
                        + "address_full_name = NULL, address_phone = NULL, address_line = NULL, "
                        + "address_ward_code = NULL, address_district_code = NULL, address_province_code = NULL, "
                        + "address_country_code = NULL, note = NULL WHERE user_id = ?", userId, userId);
        int returns = jdbcTemplate.update(
                "UPDATE order_returns SET user_id = 'deleted:' || LEFT(MD5(?), 16) WHERE user_id = ?",
                userId, userId);
        int tasks = jdbcTemplate.update(
                "UPDATE ordering_compensation_tasks SET user_id = 'deleted:' || LEFT(MD5(?), 16) WHERE user_id = ?",
                userId, userId);
        log.info("Account deleted: removed {} carts, {} placement operations; anonymised {} orders, "
                        + "{} returns, {} compensation tasks",
                carts, operations, orders, returns, tasks);
    }
}
