package com.lumie.ai.application.service;

import com.lumie.auth.api.AuthService;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.SemanticClassReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.classroom.api.ClassService;
import com.lumie.student.api.StudentService;
import com.lumie.common.tenant.TenantContextHolder;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SemanticClassReaderTest {
    private final ClassService classes=mock(ClassService.class);
    private final StudentService students=mock(StudentService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final SemanticClassReader reader=new SemanticClassReader(classes,students,accounts,new SemanticClassTargets(classes,new SemanticReferenceResolver()),2);
    private final AccessScope owner=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private ResolvedPlan plan(SemanticQuery query,List<Binding> refs,String population) {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        return new ResolvedPlan(UUID.randomUUID(),0,query,refs,population,owner.stamp());
    }
    private Binding binding(int ordinal,long id,String name) {
        return new Binding(new PendingSlot(0,Slot.CLASSES,ordinal),new Resource(Kind.CLASS,id,name,List.of()));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void namesResolveExactlyWithinThePermittedClassScope() {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(1L),true);
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반",false),0);
        when(classes.findExactChatbotClasses("synthetic-a","A반",List.of(301L))).thenReturn(new ClassService.ChatbotClassMatches(
                List.of(new ClassService.ChatbotClassMatch(301L,"A반","가상 강사",null)),1));
        var material=reader.prepare(query,0,scope,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(query)));
        assertThat(material.resolution()).isEqualTo(Resolution.READY);
        assertThat(material.resources()).extracting(ref -> ref.resource().id()).containsExactly(301L);
    }
    @Test void aMissingNameAndAnUnknownNameNeverProduceAZeroMemberCount() {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        var missing=new SemanticQuery.ClassMembers(null,0);
        assertThat(reader.prepare(missing,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(missing))).resolution()).isEqualTo(Resolution.MISSING);
        var unknown=new SemanticQuery.ClassMembers(new SemanticQuery.Target("없는 반",false),0);
        when(classes.findExactChatbotClasses("synthetic-a","없는 반",null)).thenReturn(new ClassService.ChatbotClassMatches(List.of(),0));
        assertThat(reader.prepare(unknown,0,owner,SemanticContextTransitions.begin(SemanticConversationState.empty(0),List.of(unknown))).resolution()).isEqualTo(Resolution.NOT_FOUND);
        verify(classes,never()).getChatbotCurrentCohort(anyString(),anyList(),any());
    }
    @Test void classUnionUsesTheOfficialDistinctCohortInsteadOfSummingClassSizes() {
        var query=new SemanticQuery.DistinctStudents(List.of(new SemanticQuery.Target("A반",false),new SemanticQuery.Target("B반",false)));
        var plan=plan(query,List.of(binding(0,301,"A반"),binding(1,302,"B반")),"class_union");
        when(classes.getChatbotClass("synthetic-a",301L)).thenReturn(Optional.of(new ClassService.ClassData(301L,"A반",7L,403L,null,null)));
        when(classes.getChatbotClass("synthetic-a",302L)).thenReturn(Optional.of(new ClassService.ClassData(302L,"B반",7L,403L,null,null)));
        when(classes.getChatbotCurrentCohort("synthetic-a",List.of(301L,302L),null)).thenReturn(new ClassService.CurrentStudentCohort(List.of(1L,2L,3L),3));
        var result=reader.read(plan,owner);
        assertThat(result.values()).isEqualTo(new Count(3));
        assertThat(result.authorization().classIds()).containsExactly(301L,302L);
        assertThat(result.authorization().studentIds()).containsExactly(1L,2L,3L);
        assertThat(reader.render(result)).contains("A반","B반","3명");
    }
    @Test void existingEmptyClassHasARealZeroCohort() {
        var query=new SemanticQuery.DistinctStudents(List.of(new SemanticQuery.Target("C반",false)));
        var plan=plan(query,List.of(binding(0,303,"C반")),"class_union");
        when(classes.getChatbotClass("synthetic-a",303L)).thenReturn(Optional.of(new ClassService.ClassData(303L,"C반",7L,403L,null,null)));
        when(classes.getChatbotCurrentCohort("synthetic-a",List.of(303L),null)).thenReturn(new ClassService.CurrentStudentCohort(List.of(),0));
        var result=reader.read(plan,owner);
        assertThat(result.values()).isEqualTo(new Count(0));
        assertThat(reader.render(result)).contains("C반","0명");
    }
    @Test void classCountReadsAnAggregateWithoutLoadingStudentProfiles() {
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("C반", false), 0, true);
        var reference = new Binding(new PendingSlot(0, Slot.CLASS, 0),
                new Resource(Kind.CLASS, 303, "C반", List.of()));
        var plan = plan(query, List.of(reference), "current_class_members");
        when(classes.getChatbotClass("synthetic-a", 303L))
                .thenReturn(Optional.of(new ClassService.ClassData(303L, "C반", 7L, null, null, null)));
        when(classes.countChatbotCurrentStudents("synthetic-a", List.of(303L))).thenReturn(2L);

        var result = reader.read(plan, owner);

        assertThat(result.values()).isEqualTo(new Count(2));
        assertThat(result.authorization().studentIds()).isEmpty();
        assertThat(reader.render(result)).contains("C반", "2명");
        verifyNoInteractions(students);
        verify(classes, never()).getChatbotCurrentCohort(anyString(), anyList(), any());
    }

    @Test void classRosterReadsTheClassCohortThenStudentAccountLinksThenAuthNames() {
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0);
        var reference = new Binding(new PendingSlot(0, Slot.CLASS, 0),
                new Resource(Kind.CLASS, 301, "A반", List.of()));
        var plan = plan(query, List.of(reference), "current_class_members");
        when(classes.getChatbotClass("synthetic-a", 301L))
                .thenReturn(Optional.of(new ClassService.ClassData(301L, "A반", 7L, null, null, null)));
        var ids = List.of(7L, 8L);
        when(classes.getChatbotCurrentCohort("synthetic-a", List.of(301L), null))
                .thenReturn(new ClassService.CurrentStudentCohort(ids, 2));
        when(students.findAccountLinksByStudentIds(ids)).thenReturn(List.of(
                new StudentService.StudentAccountLink(8L, 18L), new StudentService.StudentAccountLink(7L, 17L)));
        when(accounts.getUserDisplayNames(anyCollection())).thenReturn(Map.of(17L, "첫째", 18L, "둘째"));

        var result = reader.read(plan, owner);

        var ordered = inOrder(classes, students, accounts);
        ordered.verify(classes).getChatbotCurrentCohort("synthetic-a", List.of(301L), null);
        ordered.verify(students).findAccountLinksByStudentIds(ids);
        ordered.verify(accounts).getUserDisplayNames(argThat(accountIds -> Set.copyOf(accountIds).equals(Set.of(17L, 18L))));
        assertThat(((Students) result.values()).students()).containsExactly(
                new StudentRow(7L, "첫째", null), new StudentRow(8L, "둘째", null));
        verify(students, never()).getStudentsByIds(anyString(), anyList());
        var wire = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(result.values());
        var firstStudent = wire.path("students").get(0);
        assertThat(firstStudent.has("isActive")).isTrue();
        assertThat(firstStudent.get("isActive").isNull()).isTrue();
    }

    @Test void revokedClassCannotBeAuthorizedByItsOldResourceId() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(301L),List.of(1L),true);
        var query=new SemanticQuery.ClassMembers(new SemanticQuery.Target("B반",false),0);
        var ref=new Binding(new PendingSlot(0,Slot.CLASS,0),new Resource(Kind.CLASS,302,"B반",List.of()));
        assertThat(reader.authorizeTarget(query,ref,scope)).isFalse();
        verifyNoInteractions(classes,students);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"wrong_count", "duplicate_ids", "missing_link", "unrelated_link", "missing_account"})
    void inconsistentCohortOrAccountLinksNeverReachNameLookup(String fault) {
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0);
        var reference = new Binding(new PendingSlot(0, Slot.CLASS, 0), new Resource(Kind.CLASS, 301, "A반", List.of()));
        var plan = plan(query, List.of(reference), "current_class_members");
        when(classes.getChatbotClass("synthetic-a", 301L)).thenReturn(
                Optional.of(new ClassService.ClassData(301L, "A반", 7L, null, null, null)));
        var expected = List.of(7L, 8L);
        var cohort = switch (fault) {
            case "wrong_count" -> new ClassService.CurrentStudentCohort(expected, 3);
            case "duplicate_ids" -> new ClassService.CurrentStudentCohort(List.of(7L, 7L), 2);
            default -> new ClassService.CurrentStudentCohort(expected, 2);
        };
        when(classes.getChatbotCurrentCohort("synthetic-a", List.of(301L), null)).thenReturn(cohort);
        var firstLink = new StudentService.StudentAccountLink(7L, 17L);
        if (!fault.equals("wrong_count") && !fault.equals("duplicate_ids")) {
            var links = switch (fault) {
                case "missing_link" -> List.of(firstLink);
                case "unrelated_link" -> List.of(firstLink, new StudentService.StudentAccountLink(99L, 199L));
                case "missing_account" -> List.of(firstLink, new StudentService.StudentAccountLink(8L, null));
                default -> throw new IllegalArgumentException("Unknown cohort case");
            };
            when(students.findAccountLinksByStudentIds(expected)).thenReturn(links);
        }
        assertThatThrownBy(() -> reader.read(plan, owner))
                .isInstanceOf(com.lumie.common.exception.BusinessException.class);
        verifyNoInteractions(accounts);
    }

    @Test
    void permittedInstructorCountUsesOnlyTheScopedCohortAndNeverReadsNames() {
        var instructor = new AccessScope(7, 41, "INSTRUCTOR", List.of(301L), List.of(7L, 8L), true);
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 0, true);
        var reference = new Binding(new PendingSlot(0, Slot.CLASS, 0), new Resource(Kind.CLASS, 301, "A반", List.of()));
        var base = plan(query, List.of(reference), "current_class_members");
        var authorized = new ResolvedPlan(base.id(), 0, query, base.resources(), base.population(), instructor.stamp());
        when(classes.getChatbotClass("synthetic-a", 301L)).thenReturn(
                Optional.of(new ClassService.ClassData(301L, "A반", 7L, null, null, null)));
        when(classes.getChatbotCurrentCohort("synthetic-a", List.of(301L), List.of(7L, 8L)))
                .thenReturn(new ClassService.CurrentStudentCohort(List.of(7L), 1));

        var result = reader.read(authorized, instructor);
        assertThat(result.values()).isEqualTo(new Count(1));
        assertThat(result.authorization().studentIds()).containsExactly(7L);
        assertThat(reader.render(result)).contains("현재 허용된 A반", "1명");
        verify(classes, never()).countChatbotCurrentStudents(anyString(), anyList());
        verifyNoInteractions(accounts, students);
    }

    @Test
    void classRosterAtThePageCapDoesNotResolveNamesOutsideTheDisplayedWindow() {
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 3);
        var ref = new Binding(new PendingSlot(0, Slot.CLASS, 0), new Resource(Kind.CLASS, 301L, "A반", List.of()));
        var plan = plan(query, List.of(ref), "current_class_members");
        when(classes.getChatbotClass("synthetic-a", 301L)).thenReturn(
                Optional.of(new ClassService.ClassData(301L, "A반", 7L, null, null, null)));
        when(classes.getChatbotCurrentCohort("synthetic-a", List.of(301L), null)).thenReturn(
                new ClassService.CurrentStudentCohort(List.of(9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L, 1L), 9));
        when(students.findAccountLinksByStudentIds(List.of(7L, 8L))).thenReturn(
                List.of(new StudentService.StudentAccountLink(7L, 17L), new StudentService.StudentAccountLink(8L, 18L)));
        when(accounts.getUserDisplayNames(anyCollection())).thenReturn(Map.of(17L, "일곱째"));

        var result = reader.read(plan, owner);
        var listed = (Students) result.values();
        assertThat(listed.students()).containsExactly(new StudentRow(7L, "일곱째", null), new StudentRow(8L, null, null));
        assertThat(listed.truncated()).isTrue();
        assertThat(result.complete()).isFalse();
        assertThat(reader.render(result)).contains("일곱째", "이름 미확인", "전체 9명 중 일부");
        verify(students).findAccountLinksByStudentIds(List.of(7L, 8L));
        verifyNoMoreInteractions(students);
    }

    @Test
    void pastLastClassPageDoesNotDereferenceAnEmptyRoster() {
        var query = new SemanticQuery.ClassMembers(new SemanticQuery.Target("A반", false), 2);
        var ref = new Binding(new PendingSlot(0, Slot.CLASS, 0), new Resource(Kind.CLASS, 301L, "A반", List.of()));
        var plan = plan(query, List.of(ref), "current_class_members");
        when(classes.getChatbotClass("synthetic-a", 301L)).thenReturn(
                Optional.of(new ClassService.ClassData(301L, "A반", 7L, null, null, null)));
        when(classes.getChatbotCurrentCohort("synthetic-a", List.of(301L), null)).thenReturn(
                new ClassService.CurrentStudentCohort(List.of(7L), 1));
        var result = reader.read(plan, owner);
        var roster = (Students) result.values();
        assertThat(roster.students()).isEmpty();
        assertThat(roster.totalCount()).isOne();
        assertThat(roster.lastPage()).isEqualTo(2);
        verifyNoInteractions(students, accounts);
    }
}
