package com.aionn.ordering.infrastructure.listener;

import com.aionn.contracts.event.identity.AccountDeletedIntegrationEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountDeletionListenerTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @InjectMocks
    private AccountDeletionListener listener;

    @Test
    void deletesCartAndAnonymisesOrdersKeptForAccounting() {
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        listener.onAccountDeleted(new AccountDeletedIntegrationEvent(
                "evt-1", "user-1", Instant.parse("2026-12-23T10:00:00Z")));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate, times(5)).update(sql.capture(), args.capture());
        List<String> statements = sql.getAllValues();
        assertThat(statements.get(0)).isEqualTo("DELETE FROM carts WHERE user_id = ?");
        assertThat(statements.get(1)).isEqualTo("DELETE FROM order_placement_operations WHERE user_id = ?");
        assertThat(statements.get(2)).contains("UPDATE orders SET user_id = 'deleted:'")
                .contains("address_full_name = NULL").contains("address_phone = NULL")
                .contains("address_line = NULL").contains("address_ward_code = NULL")
                .contains("address_district_code = NULL").contains("address_province_code = NULL")
                .contains("address_country_code = NULL").contains("note = NULL");
        assertThat(statements.get(3)).contains("UPDATE order_returns SET user_id = 'deleted:'");
        assertThat(statements.get(4)).contains("UPDATE ordering_compensation_tasks SET user_id = 'deleted:'");
        assertThat(args.getAllValues().get(0)).containsExactly("user-1");
        assertThat(args.getAllValues().get(1)).containsExactly("user-1");
        assertThat(args.getAllValues().get(2)).containsExactly("user-1", "user-1");
        assertThat(args.getAllValues().get(3)).containsExactly("user-1", "user-1");
        assertThat(args.getAllValues().get(4)).containsExactly("user-1", "user-1");
    }
}
