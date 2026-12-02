package com.lumie.ai.application.dto.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** V1 compatibility envelope. Scalar filter union matches the existing Worker contract. */
@Schema(additionalProperties=Schema.AdditionalPropertiesValue.FALSE)
public record LegacyReadArguments(@Schema(nullable=true) @Size(max=200) String query,
                                  @Schema(nullable=true) @Size(max=128) String selectionHandle,
                                  @Schema(nullable=true,maxProperties=6) @Size(max=6) Map<String,FilterValue> filters) {
    public LegacyReadArguments { filters=filters==null?Map.of():Map.copyOf(filters); }

    @JsonAnySetter public void rejectUnknown(String name,JsonNode value) {
        throw new IllegalArgumentException("Unsupported legacy read envelope field");
    }

    /** Explicit bridge into the retained v1 executor; no scalar coercion or field deletion. */
    public Map<String,Object> toServiceArguments() {
        var raw=new LinkedHashMap<String,Object>();
        raw.put("query",query);raw.put("selectionHandle",selectionHandle);
        var values=new LinkedHashMap<String,Object>();
        filters.forEach((key,value) -> values.put(key,value.scalar()));
        raw.put("filters",Collections.unmodifiableMap(values));
        return Collections.unmodifiableMap(raw);
    }

    @JsonDeserialize(using=FilterValueDeserializer.class)
    public sealed interface FilterValue permits TextValue,IntegerValue { Object scalar(); }
    public record TextValue(String value) implements FilterValue {
        @Override @JsonValue public String scalar() { return value; }
    }
    public record IntegerValue(long value) implements FilterValue {
        @Override @JsonValue public Long scalar() { return value; }
    }
    public static final class FilterValueDeserializer extends JsonDeserializer<FilterValue> {
        @Override public FilterValue deserialize(JsonParser parser,DeserializationContext context) throws IOException {
            JsonNode value=parser.readValueAsTree();
            if (value.isTextual()) return new TextValue(value.textValue());
            if (value.isIntegralNumber() && value.canConvertToLong()) return new IntegerValue(value.longValue());
            throw JsonMappingException.from(parser,"Legacy filters require a string or integer value");
        }
        @Override public FilterValue getNullValue(DeserializationContext context) throws JsonMappingException {
            throw JsonMappingException.from(context.getParser(),"Legacy filters require a string or integer value");
        }
    }
}
