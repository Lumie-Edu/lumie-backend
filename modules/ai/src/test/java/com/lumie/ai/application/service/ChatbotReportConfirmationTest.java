package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.SemanticQuery.ReportGenerationPreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Template;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Phase;
import com.lumie.ai.application.dto.response.SemanticConversationState.ReferenceTask;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.ChatbotConversationPersistencePort;
import com.lumie.ai.application.port.out.ChatbotTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamReportRequestService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotReportConfirmationTest {
    private static final long OWNER = 41L;
    private static final long CONVERSATION = 3L;
    private static final String POPULATION = "official_report_targets";
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatbotConversationPersistencePort conversations = mock(ChatbotConversationPersistencePort.class);
    private final ChatbotTurnPersistencePort turns = mock(ChatbotTurnPersistencePort.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states = mock(SemanticStateStore.class);
    private final SemanticEvidenceStore evidence = mock(SemanticEvidenceStore.class);
    private final ChatbotReportTargets targets = mock(ChatbotReportTargets.class);
    private final ExamReportRequestService requests = mock(ExamReportRequestService.class);
    private final ChatbotReportConfirmation reports = new ChatbotReportConfirmation(
            conversations, turns, authorization, states, evidence, targets, requests, mock(ExamChatbotService.class), mapper);
    private final UUID previewPlanId = UUID.randomUUID();
    private final ReportGenerationPreviewEvidence preview = new ReportGenerationPreviewEvidence(
            ReportPreviewOutcome.READY, "최신 시험", 1, new ReportTarget(90L, "student-digest"));

    @BeforeEach
    void prepareLatestReportPreview() {
        UserContextHolder.setUserId(OWNER);
        UserContextHolder.setUserRole(Role.OWNER);
        TenantContextHolder.setTenantId(7L);
        var scope = new AccessScope(7, OWNER, "OWNER", List.of(), List.of(), true);
        var now = Instant.now();
        var conversation = new ChatbotConversation(OWNER, "create", now.plusSeconds(3600));
        var latest = new ChatbotTurn(conversation, OWNER, "preview", "hash", "시험 성적표 미리보기", null, now);
        latest.complete(mapper.createObjectNode().put("templateCode", "facts"), now);
        var query = new ReportGenerationPreview("최신 시험");
        var plan = new ResolvedPlan(previewPlanId, 0, query, List.of(), POPULATION, scope.stamp());
        var state = new SemanticConversationState(2, 3, Phase.COMPLETED, UUID.randomUUID(), List.of(query),
                List.of(), List.of(), null, null, List.of(plan), List.of(plan), ReferenceTask.empty(), Scope.CURRENT);
        var proof = new OutputScope(new ReportGenerationPreview(null), POPULATION, List.of(), scope, now,
                true, 2, null, null, new ReportPreviewApproval(previewPlanId, preview.target()), null);

        when(authorization.currentPrincipal(OWNER)).thenReturn(scope);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(Optional.of(conversation));
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(latest));
        when(states.load(conversation)).thenReturn(new SemanticStateStore.Loaded(state, SemanticStateStore.LoadStatus.READY));
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(new OutputDocument(2, "output_authorization", 1,
                "0".repeat(64), CompletionKind.READ, "preview", "0".repeat(64), List.of(proof), List.of())));
        when(targets.resolve("최신 시험")).thenReturn(new ChatbotReportTargets.Preview(preview, List.of(42L)));
        when(turns.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
    }

    @AfterEach
    void clearContext() {
        UserContextHolder.clear();
        TenantContextHolder.clear();
    }

    @Test
    void aGenericApprovalCannotQueueTheLatestPreview() {
        assertThat(reports.recover(CONVERSATION, "key", "승인")).isEmpty();
        verifyNoInteractions(requests);
    }

    @Test
    void theShownPreviewCanBeApprovedByItsId() {
        when(requests.queueReport(90L, List.of(42L))).thenReturn(91L);
        var result = reports.confirm(CONVERSATION, "key", previewPlanId);
        assertThat(result.response().toString()).contains("91");
        verify(requests).queueReport(90L, List.of(42L));
    }

    @Test
    void aReportPreviewShowsAnApprovalCommandBoundToItsPlan() {
        var query = new ReportGenerationPreview(preview.examName());
        var scope = new AccessScope(7, OWNER, "OWNER", List.of(), List.of(), true);
        var plan = new ResolvedPlan(previewPlanId, 0, query, List.of(), POPULATION, scope.stamp());
        var result = new Result(query.metric(), query, POPULATION, List.of(), preview, scope, Instant.now(), true);
        var item = new Evidence(UUID.randomUUID().toString(), plan.id(), "preview", 0, result);
        var document = new Document(2, 1, "0".repeat(64), UUID.randomUUID(), 1,
                "prepare", List.of(plan.id()), List.of(item), null, null, List.of());

        var response = new SemanticAnswerRenderer(value -> "성적표 미리보기")
                .render(document, Template.EVIDENCE, List.of(plan));
        assertThat(response.text()).contains("/성적표생성확인 " + previewPlanId)
                .doesNotContain("student-digest");
    }

    @Test
    void anOlderPreviewCannotQueueTheCurrentExam() {
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", UUID.randomUUID()))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests);
    }
}
