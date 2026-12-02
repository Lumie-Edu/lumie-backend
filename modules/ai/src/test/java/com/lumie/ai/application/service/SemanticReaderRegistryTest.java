package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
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

    @Test
    void aCompleteRegistryDispatchesByCanonicalQueryType() {
        var supported = new HashSet<Class<? extends SemanticQuery>>();
        Arrays.stream(SemanticQuery.class.getAnnotation(JsonSubTypes.class).value())
                .forEach(type -> supported.add(type.value().asSubclass(SemanticQuery.class)));
        var reader = mock(SemanticDomainReader.class);
        when(reader.queryTypes()).thenReturn(supported);

        var registry = new SemanticReaderRegistry(List.of(reader));
        assertThat(registry.forQuery(new SemanticQuery.ActiveCount(true))).isSameAs(reader);
    }
}
