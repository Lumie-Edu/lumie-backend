package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ReportGenerationPreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Template;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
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
import com.lumie.exam.api.ExamChatbotService.JobState;
import com.lumie.exam.api.ExamReportRequestService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
    private static final String POPULATION = "report_generation_preview";
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatbotConversationPersistencePort conversations = mock(ChatbotConversationPersistencePort.class);
    private final ChatbotTurnPersistencePort turns = mock(ChatbotTurnPersistencePort.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states = mock(SemanticStateStore.class);
    private final SemanticEvidenceStore evidence = mock(SemanticEvidenceStore.class);
    private final ChatbotReportTargets targets = mock(ChatbotReportTargets.class);
    private final ExamReportRequestService requests = mock(ExamReportRequestService.class);
    private final ExamChatbotService exams = mock(ExamChatbotService.class);
    private final ChatbotReportConfirmation reports = new ChatbotReportConfirmation(
            conversations, turns, authorization, states, evidence, targets, requests, exams, mapper);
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
    void reportRecoveryReusesOnlyTheConfirmedArchive() {
        var receipt = savedReceipt("key", "old-fingerprint");
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(receipt));
        when(exams.reportArchive(91L)).thenReturn(Optional.of(new ExamChatbotService.ReportArchive(
                91L, 90L, JobState.COMPLETED, true, Instant.now().plusSeconds(120))));

        var result = reports.recover(CONVERSATION, "recovery", "응답이 끊겼어, 성적표 다시 만들어줘").orElseThrow();
        assertThat(result.response().path("reused").asBoolean()).isTrue();
        assertThat(result.response().path("text").asText()).contains("/api/v1/exams/90/reports/jobs/91/download");
        verifyNoInteractions(requests);
    }

    @Test
    void identicalApprovalKeyReturnsTheReceiptAndCannotBeReusedForAnotherPreview() {
        String message = Action.GENERATE_REPORT.message(previewPlanId);
        var turn = savedReceipt("key", ChatbotTurnService.fingerprint("report_job\u0000" + message));
        when(turns.findByConversationIdAndIdempotencyKey(CONVERSATION, "key")).thenReturn(Optional.of(turn));
        assertThat(reports.confirm(CONVERSATION, "key", previewPlanId).duplicate()).isTrue();
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", UUID.randomUUID()))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests);
    }

    @Test
    void reportRoutingRequiresAnActiveSessionWithTheSameRole() {
        UserContextHolder.setUserRole(Role.INSTRUCTOR);
        assertThat(reports.recover(CONVERSATION, "key", "응답이 끊겼어, 성적표 다시 만들어줘")).isEmpty();
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests, exams);
    }

    @Test
    void anInvalidKeyOrExpiredConversationCannotAuthorizeAReport() {
        for (String key : new String[]{null, " ", "x".repeat(129)}) {
            assertThatThrownBy(() -> reports.confirm(CONVERSATION, key, previewPlanId))
                    .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        }
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(
                Optional.of(new ChatbotConversation(OWNER, "old", Instant.now().minusSeconds(1))));
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests);
    }

    @Test
    void recoveryWithoutAReceiptNeverApprovesAPreview() {
        assertThat(reports.recover(CONVERSATION, "key", null)).isEmpty();
        assertThat(reports.recover(CONVERSATION, "key", "응답이 끊겼어, 성적표 다시 만들어줘")).isEmpty();
        verifyNoInteractions(requests, exams);
    }

    @Test
    void rejectsAChangedReportPopulation() {
        var changed = new ReportGenerationPreviewEvidence(ReportPreviewOutcome.READY, "최신 시험", 2,
                new ReportTarget(90, "changed-population"));
        when(targets.resolve("최신 시험")).thenReturn(new ChatbotReportTargets.Preview(changed, List.of(42L, 43L)));
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests);
    }

    private ChatbotTurn savedReceipt(String key, String fingerprint) {
        var conversation = new ChatbotConversation(OWNER, "fixture", Instant.now().plusSeconds(120));
        var turn = new ChatbotTurn(conversation, OWNER, key, fingerprint, "승인", null, Instant.now());
        turn.complete(mapper.createObjectNode().put("templateCode", "report_job_accepted")
                .put("examId", 90).put("jobId", 91), Instant.now());
        return turn;
    }

    @Test
    void anOlderPreviewCannotQueueTheCurrentExam() {
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", UUID.randomUUID()))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests);
    }

    @Test
    void anExpiredArchiveCanBeRecoveredWithoutCreatingAnotherJobOrExposingADownload() {
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(savedReceipt("old", "hash")));
        when(exams.reportArchive(91L)).thenReturn(Optional.of(new ExamChatbotService.ReportArchive(
                91L, 90L, JobState.COMPLETED, true, Instant.EPOCH)));

        var response = reports.recover(CONVERSATION, "recovery", "응답이 끊겼어, 성적표 다시 만들어줘").orElseThrow().response();
        assertThat(response.path("jobId").asLong()).isEqualTo(91L);
        assertThat(response.path("reused").asBoolean()).isTrue();
        assertThat(response.path("text").asText()).doesNotContain("/download");
        verifyNoInteractions(requests);
    }

    @Test
    void recoveryRejectsAnArchiveThatNoLongerBelongsToTheConfirmedExam() {
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(savedReceipt("old", "hash")));
        when(exams.reportArchive(91L)).thenReturn(Optional.of(new ExamChatbotService.ReportArchive(
                91L, 92L, JobState.COMPLETED, true, Instant.now().plusSeconds(60))), Optional.empty());

        for (String key : List.of("wrong-exam", "missing-archive")) {
            assertThatThrownBy(() -> reports.recover(CONVERSATION, key, "응답이 끊겼어, 성적표 다시 만들어줘"))
                    .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        }
        verify(turns, org.mockito.Mockito.never()).saveAndFlush(any());
        verifyNoInteractions(requests);
    }

    @Test
    void anIdempotencyKeyThatBelongsToAChatAnswerCannotApproveAReport() {
        var unrelated = new ChatbotTurn(new ChatbotConversation(OWNER, "fixture", Instant.now().plusSeconds(90)),
                OWNER, "key", "other", "이전 대화", null, Instant.now());
        unrelated.complete(mapper.createObjectNode().put("templateCode", "facts"), Instant.now());
        when(turns.findByConversationIdAndIdempotencyKey(CONVERSATION, "key")).thenReturn(Optional.of(unrelated));

        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests, exams);
    }

    @Test
    void anExpiredOrUnfinishedPreviewCannotQueueEvenWhenItsIdMatches() {
        var conversation = new ChatbotConversation(OWNER, "fixture", Instant.now().plusSeconds(120));
        var latest = new ChatbotTurn(conversation, OWNER, "preview", "hash", "성적표 미리보기", null, Instant.now());
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(latest));
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "pending", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        latest.complete(mapper.createObjectNode().put("templateCode", "facts"), Instant.now().minusSeconds(660));
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "expired", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "absent", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests);
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_read", "other_plan", "mixed", "unrelated_reference", "incomplete",
            "other_query", "stale_principal", "no_approval"})
    void reportRequiresCurrentAndCompleteProofWithoutUnrelatedOutput(String fault) {
        var now = Instant.now();
        var conversation = new ChatbotConversation(OWNER, "fixture", now.plusSeconds(120));
        var latest = new ChatbotTurn(conversation, OWNER, "preview", "hash", "성적표 미리보기", null, now);
        latest.complete(mapper.createObjectNode().put("templateCode", "facts"), now);
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(latest));
        var current = new AccessScope(7L, OWNER, "OWNER", List.of(), List.of(), true);
        var actor = fault.equals("stale_principal")
                ? new AccessScope(7L, OWNER, "MANAGER", List.of(), List.of(), true) : current;
        SemanticQuery query = fault.equals("other_query") ? new SemanticQuery.FindExam(null) : new ReportGenerationPreview(null);
        var approval = fault.equals("no_approval") ? null : new ReportPreviewApproval(
                fault.equals("other_plan") ? UUID.randomUUID() : previewPlanId, preview.target());
        var section = new OutputScope(query, POPULATION,
                fault.equals("unrelated_reference") ? List.of(new CanonicalReference(Kind.EXAM, 92L)) : List.of(),
                actor, now, !fault.equals("incomplete"), 2, null, null, approval, null);
        var output = new OutputDocument(2, "output_authorization", 1, "0".repeat(64),
                fault.equals("no_read") ? CompletionKind.NO_READ : CompletionKind.READ,
                "preview", "0".repeat(64), fault.equals("no_read") ? List.of() : List.of(section),
                fault.equals("mixed") ? List.of(new OutputNotice(null, List.of(), current)) : List.of());
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(output));

        assertThatThrownBy(() -> reports.confirm(CONVERSATION, "key", previewPlanId))
                .isInstanceOf(com.lumie.ai.domain.exception.AiException.class);
        verifyNoInteractions(requests, targets);
    }
}
