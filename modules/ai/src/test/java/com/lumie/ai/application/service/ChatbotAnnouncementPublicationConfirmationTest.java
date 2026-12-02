package com.lumie.ai.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.ai.application.dto.request.ChatbotConfirmationCommand.Action;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.request.SemanticQuery.ClassCancellationNoticePreview;
import com.lumie.ai.application.dto.request.SemanticTurnRequests.Scope;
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
import com.lumie.ai.domain.exception.AiException;
import com.lumie.common.auth.Role;
import com.lumie.common.tenant.UserContextHolder;
import com.lumie.content.api.AnnouncementPublicationService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatbotAnnouncementPublicationConfirmationTest {
    private static final long OWNER = 12;
    private static final long CONVERSATION = 20;
    private static final long VERSION = 3;
    private static final String KEY = "confirm-notice";
    private static final String POPULATION = "class_cancellation_notice_preview";
    private final UUID previewId = UUID.randomUUID();
    private final Instant now = Instant.now();
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatbotConversation conversation = new ChatbotConversation(OWNER, "fixture", now.plusSeconds(3600));
    private final ChatbotTurn latest = new ChatbotTurn(conversation, OWNER, "preview", "0".repeat(64),
            "휴강 공지 미리보기", null, now);
    private final AccessScope principal = new AccessScope(90, OWNER, "OWNER", List.of(), List.of(), true);
    private final ClassCancellationNoticePreview query = new ClassCancellationNoticePreview("A반");
    private final ResolvedPlan plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), POPULATION, principal.stamp());
    private final ClassCancellationNoticeTarget target = new ClassCancellationNoticeTarget(51, "A반",
            LocalDate.of(2026, 12, 3), "A반 휴강 안내", "12월 3일 수업은 휴강입니다.");
    private final ChatbotConversationPersistencePort conversations = mock(ChatbotConversationPersistencePort.class);
    private final ChatbotTurnPersistencePort turns = mock(ChatbotTurnPersistencePort.class);
    private final SemanticAuthorizationService authorization = mock(SemanticAuthorizationService.class);
    private final SemanticStateStore states = mock(SemanticStateStore.class);
    private final SemanticEvidenceStore evidence = mock(SemanticEvidenceStore.class);
    private final ClassCancellationNoticeTargets targets = mock(ClassCancellationNoticeTargets.class);
    private final AnnouncementPublicationService publications = mock(AnnouncementPublicationService.class);
    private final ChatbotAnnouncementPublicationConfirmation service = new ChatbotAnnouncementPublicationConfirmation(
            conversations, turns, authorization, states, evidence, targets, publications, mapper);

    @BeforeEach
    void prepareCompletedPreview() {
        UserContextHolder.setUserId(OWNER);
        UserContextHolder.setUserRole(Role.OWNER);
        ReflectionTestUtils.setField(conversation, "id", CONVERSATION);
        ReflectionTestUtils.setField(conversation, "contextVersion", VERSION);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(Optional.of(conversation));
        when(authorization.currentPrincipal(OWNER)).thenReturn(principal);
        when(turns.findLatestInteractive(CONVERSATION, OWNER)).thenReturn(Optional.of(latest));
        latest.complete(mapper.createObjectNode().put("templateCode", "facts"), now);
        var completed = new SemanticConversationState(2, VERSION, Phase.COMPLETED, UUID.randomUUID(),
                List.of(query), List.of(), List.of(), null, null, List.of(plan), List.of(plan),
                ReferenceTask.empty(), Scope.CURRENT);
        when(states.load(conversation)).thenReturn(
                new SemanticStateStore.Loaded(completed, SemanticStateStore.LoadStatus.READY));
        seal(new ClassCancellationNoticeApproval(previewId, plan.id(), target), true);
        when(targets.resolve(eq("A반"), any())).thenReturn(new ClassCancellationNoticeEvidence(
                ClassCancellationNoticeOutcome.READY, "A반", target.cancellationDate(), target));
    }

    @AfterEach
    void clearActor() {
        UserContextHolder.clear();
    }

    @Test
    void publishesOnlyToTheConfirmedClassAndClearsThePreview() {
        when(publications.publishClassNotice(51L, target.title(), target.content())).thenReturn(81L);
        when(turns.saveAndFlush(any())).thenAnswer(call -> {
            var saved = call.getArgument(0, ChatbotTurn.class);
            ReflectionTestUtils.setField(saved, "id", 100L);
            return saved;
        });

        var response = service.confirm(CONVERSATION, KEY, previewId);
        assertThat(response.turnId()).isEqualTo(100);
        assertThat(response.status()).isEqualTo("COMPLETED");
        verify(publications).publishClassNotice(51L, target.title(), target.content());
        verify(states).write(conversation, VERSION, SemanticConversationState.empty(VERSION));
    }

    @Test
    void rejectsChangedTargetsAndIncompleteOrUnmatchedEvidence() {
        rejected(UUID.randomUUID());
        seal(new ClassCancellationNoticeApproval(previewId, UUID.randomUUID(), target), true);
        rejected(previewId);
        seal(new ClassCancellationNoticeApproval(previewId, plan.id(), target), false);
        rejected(previewId);
        seal(null, true);
        rejected(previewId);
        seal(new ClassCancellationNoticeApproval(previewId, plan.id(), target), true);
        when(targets.resolve(eq("A반"), any())).thenReturn(new ClassCancellationNoticeEvidence(
                ClassCancellationNoticeOutcome.AMBIGUOUS, "A반", null, null));
        rejected(previewId);
        verifyNoInteractions(publications);
    }

    @Test
    void rejectsAnExpiredPreviewAndARevokedOrMismatchedRole() {
        latest.complete(latest.getResponseJson(), now.minusSeconds(601));
        rejected(previewId);
        latest.complete(latest.getResponseJson(), now.plusSeconds(601));
        rejected(previewId);
        UserContextHolder.setUserRole(null);
        rejected(previewId);
        UserContextHolder.setUserRole(Role.MANAGER);
        rejected(previewId);
        when(authorization.currentPrincipal(OWNER)).thenReturn(
                new AccessScope(90, OWNER, "INSTRUCTOR", List.of(), List.of(), true));
        rejected(previewId);
        verifyNoInteractions(publications);
    }

    @Test
    void replaysOnlyTheOriginalConfirmationForTheSameRequestKey() {
        String message = Action.PUBLISH_ANNOUNCEMENT.message(previewId);
        String fingerprint = ChatbotTurnService.fingerprint("class_notice_publication_confirmation\u0000" + message);
        var completed = new ChatbotTurn(conversation, OWNER, KEY, fingerprint, message, null, now);
        completed.complete(mapper.createObjectNode().put("announcementId", 81), now);
        ReflectionTestUtils.setField(completed, "id", 100L);
        when(turns.findByConversationIdAndIdempotencyKey(CONVERSATION, KEY)).thenReturn(Optional.of(completed));

        assertThat(service.confirm(CONVERSATION, KEY, previewId).turnId()).isEqualTo(100);
        rejected(UUID.randomUUID());
        verifyNoInteractions(publications);
    }

    @Test
    void rejectsInvalidKeysBeforeReadingTheConversation() {
        for (String invalid : new String[] {null, " ", "a".repeat(129)}) {
            assertThatThrownBy(() -> service.confirm(CONVERSATION, invalid, previewId)).isInstanceOf(AiException.class);
        }
        verifyNoInteractions(conversations, publications);
    }

    @ParameterizedTest
    @ValueSource(strings = {"no_read", "other_domain", "wrong_population", "mixed", "another_actor", "unrelated_reference"})
    void aReadFromAnotherScopeOrActorCannotPublishTheAnnouncement(String fault) {
        var proofActor = fault.equals("another_actor")
                ? new AccessScope(90L, OWNER + 1, "OWNER", List.of(), List.of(), true) : principal;
        SemanticQuery outputQuery = fault.equals("other_domain")
                ? new SemanticQuery.AnnouncementDraft(null, null) : new ClassCancellationNoticePreview(null);
        var approval = new ClassCancellationNoticeApproval(previewId, plan.id(), target);
        var proof = new OutputScope(outputQuery, fault.equals("wrong_population") ? "announcement_draft" : POPULATION,
                fault.equals("unrelated_reference") ? List.of(new CanonicalReference(Kind.CLASS, 52L)) : List.of(),
                proofActor, now, true, 2, null, null, null, approval);
        var output = new OutputDocument(2, "output_authorization", 1, "0".repeat(64),
                fault.equals("no_read") ? CompletionKind.NO_READ : CompletionKind.READ,
                "preview", "0".repeat(64), fault.equals("no_read") ? List.of() : List.of(proof),
                fault.equals("mixed") ? List.of(new OutputNotice(null, List.of(), principal)) : List.of());
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(output));

        rejected(previewId);
        verifyNoInteractions(targets, publications);
    }

    @Test
    void nonexistentOrExpiredConversationCannotPublishItsPastPreview() {
        conversation.renewExpiration(now.minusSeconds(1));
        rejected(previewId);
        when(conversations.findByIdAndOwnerIdForUpdate(CONVERSATION, OWNER)).thenReturn(Optional.empty());
        rejected(previewId);
        verifyNoInteractions(targets, publications);
    }

    private void rejected(UUID id) {
        assertThatThrownBy(() -> service.confirm(CONVERSATION, KEY, id)).isInstanceOf(AiException.class);
    }

    private void seal(ClassCancellationNoticeApproval approval, boolean complete) {
        var scope = new OutputScope(new ClassCancellationNoticePreview(null), POPULATION, List.of(), principal,
                now, complete, 2, null, null, null, approval);
        var output = new OutputDocument(2, "output_authorization", 1, "0".repeat(64),
                CompletionKind.READ, "fixture-completion", "0".repeat(64), List.of(scope), List.of());
        when(evidence.loadOutput(latest)).thenReturn(Optional.of(output));
    }
}
