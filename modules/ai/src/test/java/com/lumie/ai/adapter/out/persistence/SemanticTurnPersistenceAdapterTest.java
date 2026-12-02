package com.lumie.ai.adapter.out.persistence;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageRequest;

class SemanticTurnPersistenceAdapterTest {
    private final AcademyAssistantTurnJpaRepository turns=mock(AcademyAssistantTurnJpaRepository.class);
    private final AcademyAssistantConversationJpaRepository conversations=mock(AcademyAssistantConversationJpaRepository.class);
    private final SemanticTurnPersistenceAdapter adapter=new SemanticTurnPersistenceAdapter(turns,conversations);
    private final Instant now=Instant.parse("2026-11-27T00:00:00Z");

    @ParameterizedTest @ValueSource(ints={0,101})
    void invalidRecoveryBatchLimitsNeverReachPersistence(int limit) {
        assertThatThrownBy(() -> adapter.expiredAttempts(now,limit)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(turns,conversations);
    }

    @ParameterizedTest @ValueSource(ints={1,100})
    void validBoundaryLimitsArePreservedInTheDatabaseQuery(int limit) {
        when(turns.findExpiredIdentities(now,PageRequest.of(0,limit))).thenReturn(List.of());
        assertThat(adapter.expiredAttempts(now,limit)).isEmpty();
        verify(turns).findExpiredIdentities(now,PageRequest.of(0,limit));verifyNoMoreInteractions(turns);verifyNoInteractions(conversations);
    }
}
