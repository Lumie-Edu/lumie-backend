package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.Kind;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.ai.application.port.out.SemanticDomainReader;
import com.lumie.ai.application.port.out.SemanticTurnPersistencePort;
import com.lumie.ai.domain.entity.ChatbotConversation;
import com.lumie.ai.domain.entity.ChatbotTurn;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.UUID;

class SemanticOutputProofBoundaryTest {
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final AccessScope scope=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private final SemanticQuery query=new SemanticQuery.ActiveCount(true);
    private final Instant now=Instant.parse("2026-11-27T00:00:00Z");
    private OutputScope section() { return new OutputScope(query,"active_students",List.of(),scope,now,true); }
    private OutputNotice notice() { return new OutputNotice(new SemanticQuery.FindAssignment(null),List.of(new CanonicalReference(Kind.ASSIGNMENT,601)),scope); }
    private ObjectNode proof() {
        return mapper.valueToTree(new OutputDocument(2,"output_authorization",1,"0".repeat(64),CompletionKind.READ,
                "completion","1".repeat(64),List.of(section()),List.of()));
    }
    private ChatbotTurn completed(ObjectNode proof) {
        var conversation=new ChatbotConversation(41L,"proof-fixture",now.plusSeconds(3600));
        var turn=new ChatbotTurn(conversation,41L,"proof-fixture","fingerprint","question",null,now.plusSeconds(45));
        turn.completeWithAuthorization(mapper.createObjectNode().put("text","stored answer"),proof,now);return turn;
    }
    private SemanticExecutionService service(SemanticDomainReader reader) {
        var policy=mock(SemanticAuthorizationService.class);when(policy.current(41L)).thenReturn(scope);
        return new SemanticExecutionService(mock(SemanticTurnPersistencePort.class),new SemanticStateStore(),
                new SemanticEvidenceStore(),policy,SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
    }

    @Test
    void historyLoadsCurrentScopeOnceAndChecksEveryAnswer() {
        var first = completed(proof());
        var second = completed(proof());
        ReflectionTestUtils.setField(first, "id", 1L);
        ReflectionTestUtils.setField(second, "id", 2L);
        var policy = mock(SemanticAuthorizationService.class);
        when(policy.current(41L)).thenReturn(scope);
        var reader = mock(SemanticDomainReader.class);
        when(reader.supports(query)).thenReturn(true);
        when(reader.authorizeCanonical(query, "active_students", List.of(), scope)).thenReturn(true, false);
        var execution = new SemanticExecutionService(mock(SemanticTurnPersistencePort.class),
                new SemanticStateStore(), new SemanticEvidenceStore(), policy, SemanticReaderTestFixtures.lookup(reader), mapper,
                new SemanticReadTransactions());

        assertThat(execution.visibleHistoryTurnIds(List.of(first, second), 41L)).containsExactly(1L);
        verify(policy).current(41L);
        verify(reader, times(2)).authorizeCanonical(query, "active_students", List.of(), scope);
    }

    @ParameterizedTest @ValueSource(strings={"schema","type","generation","digest_null","digest_blank","digest_short","digest_nonhex",
            "kind_null","completion_null","completion_blank","fingerprint_null","fingerprint_short","fingerprint_nonhex",
            "scopes_overflow","notices_overflow","scopes_null","notices_null","no_read_scope","no_read_notice",
            "disclosure_version","population_null","population_blank","query_null","authorization_null","asof_null",
            "reference_zero","reference_kind_null","candidate_query_null"})
    void malformedFinalProofCannotAuthorizeHistoryOrModifyStoredAnswers(String invalid) {
        var proof=proof();var section=(ObjectNode)proof.path("scopes").get(0);
        switch(invalid) {
            case "schema" -> proof.put("semanticVersion",3);
            case "type" -> proof.put("documentType","unknown");
            case "generation" -> proof.put("generation",0);
            case "digest_null" -> proof.putNull("tokenDigest");
            case "digest_blank" -> proof.put("tokenDigest","");
            case "digest_short" -> proof.put("tokenDigest","0".repeat(63));
            case "digest_nonhex" -> proof.put("tokenDigest","g".repeat(64));
            case "kind_null" -> proof.putNull("completionKind");
            case "completion_null" -> proof.putNull("completionId");
            case "completion_blank" -> proof.put("completionId"," ");
            case "fingerprint_null" -> proof.putNull("completionFingerprint");
            case "fingerprint_short" -> proof.put("completionFingerprint","1".repeat(63));
            case "fingerprint_nonhex" -> proof.put("completionFingerprint","g".repeat(64));
            case "scopes_overflow" -> proof.set("scopes",mapper.valueToTree(List.of(section(),section(),section())));
            case "notices_overflow" -> proof.set("notices",mapper.valueToTree(List.of(notice(),notice(),notice())));
            case "scopes_null" -> proof.putNull("scopes");
            case "notices_null" -> proof.putNull("notices");
            case "no_read_scope" -> proof.put("completionKind","NO_READ");
            case "no_read_notice" -> {proof.put("completionKind","NO_READ");proof.putArray("scopes");proof.set("notices",mapper.valueToTree(List.of(notice())));}
            case "disclosure_version" -> section.put("disclosureVersion",3);
            case "population_null" -> section.putNull("population");
            case "population_blank" -> section.put("population"," ");
            case "query_null" -> section.putNull("query");
            case "authorization_null" -> section.putNull("authorization");
            case "asof_null" -> section.putNull("asOf");
            case "reference_zero", "reference_kind_null" -> {
                ObjectNode reference=mapper.valueToTree(new CanonicalReference(Kind.STUDENT,111));
                if (invalid.equals("reference_zero")) reference.put("id",0);else reference.putNull("kind");
                section.putArray("references").add(reference);
            }
            case "candidate_query_null" -> {ObjectNode candidate=mapper.valueToTree(notice());candidate.putNull("query");proof.putArray("notices").add(candidate);}
            default -> throw new IllegalArgumentException("Unknown fixture");
        }
        var turn=completed(proof);var before=turn.getEvidenceJson().deepCopy();var response=turn.getResponseJson().deepCopy();
        var reader=mock(SemanticDomainReader.class);
        assertThat(service(reader).canView(turn,41L)).isFalse();verifyNoInteractions(reader);
        assertThat(turn.getEvidenceJson()).isEqualTo(before);assertThat(turn.getResponseJson()).isEqualTo(response);
        assertThat(turn.getFinishedAt()).isEqualTo(now);assertThat(turn.getStatus()).isEqualTo("COMPLETED");
    }

    @ParameterizedTest @ValueSource(strings={"read","candidate","no_read"})
    void validProofKindsRetainTheirCurrentAuthorizationChecks(String kind) {
        var proof=proof();
        if (kind.equals("candidate")) proof.set("notices",mapper.valueToTree(List.of(notice())));
        if (kind.equals("no_read")) {proof.put("completionKind","NO_READ");proof.putArray("scopes");}
        var turn=completed(proof);var reader=mock(SemanticDomainReader.class);
        when(reader.supports(any())).thenReturn(true);
        when(reader.authorizeCanonical(any(),anyString(),anyList(),eq(scope))).thenReturn(true);
        when(reader.authorizeReference(any(),any(),eq(scope))).thenReturn(true);
        assertThat(service(reader).canView(turn,41L)).isTrue();
        if (kind.equals("no_read")) verifyNoInteractions(reader);
        else verify(reader).authorizeCanonical(eq(query),eq("active_students"),eq(List.of()),eq(scope));
        if (kind.equals("candidate")) verify(reader).authorizeReference(eq(notice().query()),eq(new CanonicalReference(Kind.ASSIGNMENT,601)),eq(scope));
    }

    @ParameterizedTest @ValueSource(strings={"null","unknown"})
    void theTypedProofDecoderIndependentlyRejectsAnInvalidDocumentType(String type) {
        var proof=proof();if (type.equals("null")) proof.putNull("documentType");else proof.put("documentType","unknown");
        var strict=com.lumie.ai.application.dto.SemanticJson.strictCopy(mapper);
        assertThatThrownBy(() -> strict.convertValue(proof,OutputDocument.class)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void historyForPrincipalReadsNeedsCohortOnlyWhenTheSavedFootprintHasOne(boolean withCohort) {
        var request = new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.ROLE);
        var footprint = new AccessScope(7L, 41L, "OWNER", List.of(), withCohort ? List.of(21L) : List.of(), true);
        var subject = new OutputScope(request, "authenticated_account", List.of(), footprint, now, true);
        var proof = new OutputDocument(2, "output_authorization", 1, "0".repeat(64), CompletionKind.READ,
                "tag", "1".repeat(64), List.of(subject), List.of());
        var stored = completed(mapper.valueToTree(proof));
        var policy = mock(SemanticAuthorizationService.class);
        var reader = mock(SemanticDomainReader.class);
        when(reader.supports(request)).thenReturn(true);
        when(reader.authorizeCanonical(request, "authenticated_account", List.of(), scope)).thenReturn(true);
        when(policy.currentPrincipal(41L)).thenReturn(scope);
        when(policy.current(41L)).thenReturn(scope);
        var execution = new SemanticExecutionService(mock(SemanticTurnPersistencePort.class), new SemanticStateStore(),
                new SemanticEvidenceStore(), policy, SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());

        assertThat(execution.canView(stored, 41L)).isTrue();
        assertThat(execution.canView(stored, 99L)).isFalse();
        if (withCohort) {
            verify(policy).current(41L);
            verify(policy, never()).currentPrincipal(any());
        } else {
            verify(policy).currentPrincipal(41L);
            verify(policy, never()).current(any());
        }
    }

    @Test
    void aPrincipalOnlyAnswerCannotRetainAnUnrelatedCandidateThatIsNoLongerVisible() {
        var prompt = new SemanticQuery.FindAssignment(null);
        var choice = new CanonicalReference(Kind.ASSIGNMENT, 61L);
        var proof = new OutputDocument(2, "output_authorization", 1, "0".repeat(64), CompletionKind.READ,
                "candidate", "1".repeat(64), List.of(), List.of(new OutputNotice(prompt, List.of(choice), scope)));
        var stored = completed(mapper.valueToTree(proof));
        var reader = mock(SemanticDomainReader.class);
        when(reader.supports(prompt)).thenReturn(true);
        var execution = service(reader);
        assertThat(execution.canView(stored, 41L)).isFalse();
        when(reader.authorizeReference(prompt, choice, scope)).thenReturn(true);
        assertThat(execution.canView(stored, 41L)).isTrue();
    }

    @Test
    void olderPrincipalEvidenceStillUsesTheCurrentAccountAndNeverReadsTheClassCohort() {
        var question = new SemanticQuery.CurrentAccountDetails(SemanticQuery.AccountProjection.ROLE);
        var policy = mock(SemanticAuthorizationService.class);
        when(policy.currentPrincipal(41L)).thenReturn(scope);
        var reader = mock(SemanticDomainReader.class);
        when(reader.supports(question)).thenReturn(true);
        when(reader.authorize(any(), eq(scope))).thenReturn(true);
        var store = new SemanticEvidenceStore();
        var execution = new SemanticExecutionService(mock(SemanticTurnPersistencePort.class), new SemanticStateStore(),
                store, policy, SemanticReaderTestFixtures.lookup(reader), mapper, new SemanticReadTransactions());
        var turn = completed(proof());
        var id = UUID.randomUUID();
        store.write(turn, new Document(2, 1, "0".repeat(64), UUID.randomUUID(), 0, "prepare",
                List.of(id), List.of(new Evidence("fact", id, "lookup", 0, new Result(question.metric(), question,
                        "authenticated_account", List.of(), new Identified("OWNER", "authenticated_account", List.of()),
                        scope, now, true))), "completion", "1".repeat(64), List.of()));

        assertThat(execution.canView(turn, 41L)).isTrue();
        verify(policy).currentPrincipal(41L);
        verify(policy, never()).current(any());
    }
}
