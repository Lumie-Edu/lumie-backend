package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.lumie.ai.adapter.in.web.InternalAcademyAssistantController.ReadRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LegacyReadArgumentContractTest {
    private final ObjectMapper mapper=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private String request(String arguments) {
        return "{\"generation\":1,\"attemptToken\":\"fixture-attempt\",\"operation\":\"active_student_list\",\"arguments\":"+arguments+",\"lookupId\":\"fixture-lookup\"}";
    }
    @Test void validWorkerEnvelopePreservesStringAndIntegerFilterValues() throws Exception {
        String arguments="{\"query\":\"A반\",\"selectionHandle\":null,\"filters\":{\"page\":2,\"classNames\":\"A반\",\"scoreBelow\":\"80\",\"studentId\":9000000000}}";
        var decoded=mapper.readValue(request(arguments),ReadRequest.class);
        // Compare the wire JSON: integral JSON values have no Java int/long width.
        assertThat(mapper.readTree(mapper.writeValueAsString(decoded)).path("arguments")).isEqualTo(mapper.readTree(arguments));
        assertThat(mapper.readTree(mapper.writeValueAsString(decoded.arguments().toServiceArguments())))
                .isEqualTo(mapper.readTree(arguments));
    }
    @ParameterizedTest @ValueSource(strings={"true","1.5","{}","[]","null","9223372036854775808"})
    void invalidFilterValuesAreRejectedRatherThanCoercedOrDropped(String value) {
        assertThatThrownBy(() -> mapper.readValue(request("{\"filters\":{\"page\":"+value+"}}"),ReadRequest.class))
                .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }
    @Test void unknownEnvelopeFieldsAreRejectedEvenWithAPermissiveApplicationMapper() {
        assertThatThrownBy(() -> mapper.readValue(request("{\"query\":null,\"filters\":{},\"tenantId\":999}"),ReadRequest.class))
                .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }
    @ParameterizedTest @ValueSource(strings={"{}","{\"filters\":null}"})
    void omittedOrNullFiltersRetainTheExistingEmptyFilterMeaning(String arguments) throws Exception {
        var decoded=mapper.readValue(request(arguments),ReadRequest.class);
        assertThat(decoded.arguments().toServiceArguments()).containsEntry("query",null).containsEntry("selectionHandle",null)
                .containsEntry("filters",java.util.Map.of());
    }
}
