package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.classroom.api.ClassService;
import com.lumie.common.tenant.TenantContextHolder;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticClassTargetsRefreshTest {
    private final ClassService classes=mock(ClassService.class);
    private final SemanticClassTargets targets=new SemanticClassTargets(classes,new SemanticReferenceResolver());
    private final PendingSlot slot=new PendingSlot(0,Slot.CLASS,0);

    @AfterEach void clear() { TenantContextHolder.clear(); }

    @ParameterizedTest @ValueSource(strings={"owner","manager","assigned","unassigned","student","wrong_id","wrong_tenant","null_id","null_tenant","absent"})
    void aSelectedClassIsRefreshedOnlyThroughItsCurrentAssignmentAndExactIdentity(String example) {
        TenantContextHolder.setTenant("refresh-a");TenantContextHolder.setTenantId(7L);
        String role=example.equals("manager")?"MANAGER":example.equals("assigned") || example.equals("unassigned")?"INSTRUCTOR":example.equals("student")?"STUDENT":"OWNER";
        var scope=new AccessScope(7,41,role,example.equals("assigned")?List.of(301L):List.of(),List.of(),true);
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("old-class",false),0);
        var current=SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query));
        current=SemanticContextTransitions.waitForSelection(current,3,slot,List.of(new Choice("pick",new Resource(Kind.CLASS,301,"old-class",List.of("old-details")))),Instant.MAX);
        var selected=SemanticContextTransitions.choose(current,3,current.contextVersion(),"pick",Instant.now()).orElseThrow();
        Long id=example.equals("null_id")?null:example.equals("wrong_id")?302L:301L;
        Long tenant=example.equals("null_tenant")?null:example.equals("wrong_tenant")?8L:7L;
        var row=new ClassService.ClassData(id,"fresh-class",tenant,403L,"2026-11-27T00:00:00Z",null);
        when(classes.getChatbotClass("refresh-a",301L)).thenReturn(example.equals("absent")?Optional.empty():Optional.of(row));
        var result=targets.resolve(query.classTarget(),slot,false,selected,scope);
        boolean allowed=List.of("owner","manager","assigned").contains(example);
        if (allowed) {
            assertThat(result.unresolved()).isNull();assertThat(result.resources()).hasSize(1);
            assertThat(result.resources().getFirst().id()).isEqualTo(301);
            assertThat(result.resources().getFirst().label()).isEqualTo("fresh-class");
            assertThat(result.resources().getFirst().disambiguators()).containsExactly("생성: 2026-11-27T00:00:00Z");
        } else {
            assertThat(result.resources()).isEmpty();assertThat(result.unresolved().resolution()).isEqualTo(Resolution.LIMITED);
        }
        if (example.equals("unassigned") || example.equals("student")) verifyNoInteractions(classes);
        else { verify(classes).getChatbotClass("refresh-a",301L);verifyNoMoreInteractions(classes); }
    }

    @Test
    void aCurrentCandidateWithMissingMetadataDoesNotReuseAnOldTeacherOrDate() {
        TenantContextHolder.setTenant("refresh-a");
        TenantContextHolder.setTenantId(7L);
        var scope = new AccessScope(7, 41, "INSTRUCTOR", List.of(301L), List.of(), true);
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0);
        var state = SemanticContextTransitions.begin(SemanticConversationState.empty(0), List.of(query));
        var choice = new Choice("picked", new Resource(Kind.CLASS, 301L, "A반", List.of("담당: 이전 강사", "생성: 이전 날짜")));
        var waiting = SemanticContextTransitions.waitForSelection(state, 3L, slot, List.of(choice), Instant.MAX);
        var selected = SemanticContextTransitions.choose(waiting, 3L, waiting.contextVersion(), "picked", Instant.now()).orElseThrow();
        when(classes.getChatbotClass("refresh-a", 301L)).thenReturn(
                Optional.of(new ClassService.ClassData(301L, "수정된 A반", 7L, null, null, null)),
                Optional.of(new ClassService.ClassData(301L, "수정된 A반", 7L, null, " ", null)));
        for (int attempt = 0; attempt < 2; attempt++) {
            var refreshed = targets.resolve(query.classTarget(), slot, false, selected, scope);
            assertThat(refreshed.resources()).containsExactly(new Resource(Kind.CLASS, 301L, "수정된 A반", List.of()));
        }
        verify(classes, never()).findExactChatbotClasses(anyString(), anyString(), any());
    }

    @Test
    void duplicateClassChoicesUseOnlyAvailableDisambiguatorsAndRequireCompleteSearchResults() {
        TenantContextHolder.setTenant("refresh-a");
        TenantContextHolder.setTenantId(7L);
        var scope = new AccessScope(7, 41, "INSTRUCTOR", List.of(301L, 302L, 303L), List.of(), true);
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0);
        var state = SemanticContextTransitions.begin(SemanticConversationState.empty(0), List.of(query));
        var rows = List.of(new ClassService.ChatbotClassMatch(301L, "A반", "현재 강사", "2026-11-27"),
                new ClassService.ChatbotClassMatch(302L, "A반", " ", null),
                new ClassService.ChatbotClassMatch(303L, "A반", null, " "));
        when(classes.findExactChatbotClasses("refresh-a", "A반", scope.classIds())).thenReturn(
                new ClassService.ChatbotClassMatches(rows, 3), new ClassService.ChatbotClassMatches(rows, 4));
        var choices = targets.resolve(query.classTarget(), slot, false, state, scope).unresolved();
        assertThat(choices.resolution()).isEqualTo(Resolution.SELECTION);
        assertThat(choices.choices()).extracting(choice -> choice.resource().disambiguators())
                .containsExactly(List.of("담당: 현재 강사", "생성: 2026-11-27"), List.of(), List.of());
        var incomplete = targets.resolve(query.classTarget(), slot, false, state, scope).unresolved();
        assertThat(incomplete.resolution()).isEqualTo(Resolution.LIMITED);
        assertThat(incomplete.choices()).isEmpty();
    }
}
