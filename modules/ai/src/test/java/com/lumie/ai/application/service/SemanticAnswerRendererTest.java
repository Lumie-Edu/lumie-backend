package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lumie.ai.application.dto.request.SemanticTurnRequests.Template;
import com.lumie.ai.application.dto.response.SemanticExecution.Document;
import com.lumie.common.exception.BusinessException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SemanticAnswerRendererTest {
    @Test void aFactAnswerRequiresEvidenceEvenAtTheRenderingBoundary() {
        var renderer=new SemanticAnswerRenderer(result -> {throw new AssertionError("No formatter may be invoked without facts");});
        var document=new Document(2,1,"0".repeat(64),UUID.randomUUID(),0,"fixture-prepared",List.of(),List.of(),null,null,List.of());
        assertThatThrownBy(() -> renderer.render(document,Template.EVIDENCE,List.of())).isInstanceOf(BusinessException.class);
    }
}
