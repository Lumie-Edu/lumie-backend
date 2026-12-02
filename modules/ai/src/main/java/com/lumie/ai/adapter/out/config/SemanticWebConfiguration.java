package com.lumie.ai.adapter.out.config;

import com.lumie.ai.application.dto.SemanticJson;
import com.lumie.ai.application.dto.response.SemanticExecution;
import com.fasterxml.jackson.databind.MapperFeature;
import com.lumie.ai.application.dto.request.SemanticTurnRequests;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Use Spring's per-type mapper registration; preserve the existing application contracts. */
@Configuration
public class SemanticWebConfiguration implements WebMvcConfigurer {
    @Override public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        for (var converter:converters) {
            if (converter instanceof MappingJackson2HttpMessageConverter jackson) {
                var mapper=SemanticJson.strictCopy(jackson.getObjectMapper());
                // Only negotiated response types include their existing unannotated fields in views.
                var responses=jackson.getObjectMapper().copy().configure(MapperFeature.DEFAULT_VIEW_INCLUSION,true);
                for (var response:List.of(SemanticExecution.ClaimView.class,SemanticExecution.ModelContext.class)) {
                    jackson.registerObjectMappersForType(response,mappings -> mappings.put(MediaType.APPLICATION_JSON,responses));
                }
                for (var request:List.of(SemanticTurnRequests.Prepare.class,SemanticTurnRequests.Read.class,SemanticTurnRequests.Complete.class,SemanticTurnRequests.Conclude.class,SemanticTurnRequests.Claim.class,SemanticTurnRequests.Selection.class,SemanticTurnRequests.IdentityHints.class)) {
                    jackson.registerObjectMappersForType(request,mappings -> mappings.put(MediaType.APPLICATION_JSON,mapper));
                }
            }
        }
    }
}
