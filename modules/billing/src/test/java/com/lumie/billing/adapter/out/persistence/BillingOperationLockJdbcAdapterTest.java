package com.lumie.billing.adapter.out.persistence;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class BillingOperationLockJdbcAdapterTest {

    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private PlatformTransactionManager transactionManager;
    private BillingOperationLockJdbcAdapter adapter;

    @BeforeEach
    void setUp() {
        given(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .willAnswer(invocation -> new SimpleTransactionStatus());
        adapter = new BillingOperationLockJdbcAdapter(jdbcTemplate, transactionManager);
    }

    @Test
    void acquireUsesRequiresNewAndReportsWhetherTheInsertWonTheRace() {
        given(jdbcTemplate.update(anyString(), any(Object[].class))).willReturn(1, 0);

        assertThat(adapter.tryAcquire(7L, "SUBSCRIBE", "first-key")).isTrue();
        assertThat(adapter.tryAcquire(7L, "SUBSCRIBE", "second-key")).isFalse();

        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, org.mockito.Mockito.times(2)).getTransaction(definition.capture());
        assertThat(definition.getAllValues()).allSatisfy(transaction ->
                assertThat(transaction.getPropagationBehavior())
                        .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW));
    }

    @Test
    void releaseRunsInItsOwnTransactionAndExpiredDeleteReturnsAffectedRows() {
        given(jdbcTemplate.update(anyString(), any(Object[].class))).willReturn(1);
        given(jdbcTemplate.update(anyString())).willReturn(3);

        adapter.release(7L, "SUBSCRIBE");

        assertThat(adapter.deleteExpired()).isEqualTo(3);
        verify(transactionManager).getTransaction(any(TransactionDefinition.class));
        verify(jdbcTemplate).update(anyString(), any(Object[].class));
        verify(jdbcTemplate).update(anyString());
    }
}
