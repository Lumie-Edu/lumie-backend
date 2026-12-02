package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportGenerationPreviewEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportPreviewOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.ReportTarget;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SemanticEvidenceProjectionTest {
    @Test
    void reportEvidenceForTheModelLeavesApprovalAuthorityOnTheServer() {
        var target = new ReportTarget(42, "private-student-digest");
        var stored = new ReportGenerationPreviewEvidence(ReportPreviewOutcome.READY, "시험", 2, target);
        var model = new ObjectMapper().valueToTree(SemanticEvidenceProjection.forModel(stored));

        assertThat(model.path("studentCount").asInt()).isEqualTo(2);
        assertThat(model.has("target")).isFalse();
        assertThat(model.toString()).doesNotContain("private-student-digest");
        assertThat(stored.target()).isEqualTo(target);
    }
}
