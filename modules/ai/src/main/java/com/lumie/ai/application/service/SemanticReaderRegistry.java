package com.lumie.ai.application.service;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.domain.exception.AiErrorCode;
import com.lumie.ai.domain.exception.AiException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
class SemanticReaderRegistry {

    private final Map<Class<? extends SemanticQuery>, SemanticDomainReader> readers;

    SemanticReaderRegistry(List<SemanticDomainReader> capabilities) {
        var registered = new HashMap<Class<? extends SemanticQuery>, SemanticDomainReader>();
        for (var reader : capabilities) {
            for (var type : reader.queryTypes()) {
                if (registered.putIfAbsent(type, reader) != null) {
                    throw new IllegalStateException("Multiple chatbot readers registered for " + type.getSimpleName());
                }
            }
        }

        var supportedTypes = Arrays.stream(SemanticQuery.class.getAnnotation(JsonSubTypes.class).value())
                .map(JsonSubTypes.Type::value)
                .collect(Collectors.toSet());
        if (!supportedTypes.equals(registered.keySet())) {
            var missing = supportedTypes.stream().filter(type -> !registered.containsKey(type))
                    .map(Class::getSimpleName).sorted().toList();
            var unexpected = registered.keySet().stream().filter(type -> !supportedTypes.contains(type))
                    .map(Class::getSimpleName).sorted().toList();
            throw new IllegalStateException("Invalid chatbot reader registry, missing=" + missing
                    + ", unexpected=" + unexpected);
        }
        readers = Map.copyOf(registered);
    }

    SemanticDomainReader forQuery(SemanticQuery query) {
        var reader = readers.get(query.getClass());
        if (reader == null) throw new AiException(AiErrorCode.INVALID_TOOL);
        return reader;
    }
}
