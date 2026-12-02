package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import java.util.Arrays;

import static org.mockito.Mockito.mock;

final class SemanticReaderTestFixtures {
    private SemanticReaderTestFixtures() {}

    static SemanticReaderRegistry lookup(SemanticDomainReader... readers) {
        return mock(SemanticReaderRegistry.class, call -> {
            SemanticQuery query = call.getArgument(0);
            var matches = Arrays.stream(readers).filter(reader -> reader.supports(query)).toList();
            if (matches.size() != 1) throw new AiException(AiErrorCode.INVALID_TOOL);
            return matches.getFirst();
        });
    }
}
