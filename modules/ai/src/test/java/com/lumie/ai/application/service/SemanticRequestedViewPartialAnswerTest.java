package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Template;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.Count;
import com.lumie.ai.application.dto.response.SemanticExecution.Document;
import com.lumie.ai.application.dto.response.SemanticExecution.Evidence;
import com.lumie.ai.application.dto.response.SemanticExecution.Result;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A missing requested view is a fixed NoData notice, never fabricated evidence or a query. */
class SemanticRequestedViewPartialAnswerTest {
    private static final String FACT_TEXT="현재 활성 학생은 3명입니다.";
    private static final String NO_DATA="조회하지 못한 항목이 있습니다. 해당 값은 확인하지 못했습니다.";
    private static final Instant AS_OF=Instant.parse("2026-11-20T00:00:00Z");

    private record AuthorizedFacts(Document document,ResolvedPlan plan,Result result) {}

    private AuthorizedFacts authorizedFacts() {
        var query=new SemanticQuery.ActiveCount(true);
        var scope=new AccessScope(910001L,910101L,"OWNER",List.of(),List.of(),true);
        var plan=new ResolvedPlan(UUID.randomUUID(),0,query,List.of(),"active_students",scope.stamp());
        var result=new Result("students.active_count",query,"active_students",List.of(),new Count(3),scope,AS_OF,true);
        var evidence=new Evidence("fixture-evidence",plan.id(),"fixture-lookup",0,result);
        var document=new Document(2,1,"0".repeat(64),UUID.randomUUID(),0,"fixture-prepared",List.of(plan.id()),List.of(evidence),null,null,List.of());
        return new AuthorizedFacts(document,plan,result);
    }

    @Test void unavailableViewPreservesAuthorizedFactsAndAddsOnlyAFixedNoDataNotice() {
        var facts=authorizedFacts();
        var renderer=new SemanticAnswerRenderer(result -> {
            assertThat(result).isSameAs(facts.result());return FACT_TEXT;
        });
        var answer=renderer.render(facts.document(),Template.UNAVAILABLE,List.of(facts.plan()));

        assertThat(answer.templateCode()).isEqualTo("facts");
        assertThat(answer.text()).isEqualTo(FACT_TEXT+"\n"+NO_DATA+"\n조회 기준: 2026-11-20 09:00:00 KST");
        assertThat(answer.count()).isEqualTo(3L);
        assertThat(answer.scope()).isEqualTo("active_students");
        assertThat(answer.asOf()).isEqualTo(AS_OF);
        assertThat(facts.document().evidence()).hasSize(1);
        assertThat(facts.document().planIds()).containsExactly(facts.plan().id());
        assertThat(facts.document().notices()).isEmpty();
    }

    @Test void ordinaryEvidenceRetainsItsExistingFactsOnlyAnswer() {
        var facts=authorizedFacts();
        var renderer=new SemanticAnswerRenderer(result -> {
            assertThat(result).isSameAs(facts.result());return FACT_TEXT;
        });
        var answer=renderer.render(facts.document(),Template.EVIDENCE,List.of(facts.plan()));

        assertThat(answer.templateCode()).isEqualTo("facts");
        assertThat(answer.text()).isEqualTo(FACT_TEXT+"\n조회 기준: 2026-11-20 09:00:00 KST");
        assertThat(answer.text()).doesNotContain(NO_DATA);
        assertThat(answer.count()).isEqualTo(3L);
        assertThat(answer.scope()).isEqualTo("active_students");
        assertThat(answer.asOf()).isEqualTo(AS_OF);
    }
}
