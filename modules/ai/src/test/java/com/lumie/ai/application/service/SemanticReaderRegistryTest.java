package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SemanticReaderRegistryTest {
    @Test
    void detectsMissingReaderTypesAtConstruction() {
        assertThatThrownBy(() -> new SemanticReaderRegistry(List.of()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("missing=").hasMessageContaining("ActiveCount");
    }

    @Test
    void rejectsTwoReadersOfTheSameTypeAtConstruction() {
        var first = mock(SemanticDomainReader.class);
        var second = mock(SemanticDomainReader.class);
        when(first.queryTypes()).thenReturn(Set.of(SemanticQuery.ActiveCount.class));
        when(second.queryTypes()).thenReturn(Set.of(SemanticQuery.ActiveCount.class));

        assertThatThrownBy(() -> new SemanticReaderRegistry(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Multiple chatbot readers");
    }
}
