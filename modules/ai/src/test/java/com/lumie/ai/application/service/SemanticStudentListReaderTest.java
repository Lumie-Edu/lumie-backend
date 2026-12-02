package com.lumie.ai.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.lumie.ai.adapter.out.academy.SemanticStudentListReader;
import com.lumie.ai.application.dto.request.SemanticQuery;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import com.lumie.common.exception.BusinessException;
import com.lumie.common.tenant.TenantContextHolder;
import com.lumie.student.api.StudentService;
import com.lumie.auth.api.AuthService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SemanticStudentListReaderTest {
    private final StudentService students=mock(StudentService.class);
    private final AuthService accounts=mock(AuthService.class);
    private final SemanticStudentListReader reader=new SemanticStudentListReader(students,accounts,2);
    private final AccessScope owner=new AccessScope(7,41,"OWNER",List.of(),List.of(),true);
    private ResolvedPlan plan(AccessScope scope) {
        return plan(scope, 0);
    }
    private ResolvedPlan plan(AccessScope scope, int page) {
        TenantContextHolder.setTenant("synthetic-a"); TenantContextHolder.setTenantId(7L);
        return new ResolvedPlan(UUID.randomUUID(),0,new SemanticQuery.ActiveList(true,page),List.of(),"active_students",scope.stamp());
    }
    private StudentService.ActiveStudentIdentity row(long id) { return new StudentService.ActiveStudentIdentity(id,100+id); }
    @BeforeEach void authorize() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void combinesBothOfficialPagesWithoutMergingDifferentStudentsWithTheSameName() {
        when(students.pageActiveChatbotIdentities(0,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(
                row(1),row(2)),3,0,2,true));
        when(students.pageActiveChatbotIdentities(1,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(3)),3,1,2,false));
        when(accounts.getUserDisplayNames(List.of(101L,102L,103L))).thenReturn(Map.of(101L,"김민준",102L,"김민준",103L,"셋째"));
        var result=reader.read(plan(owner),owner);
        var values=(Students)result.values();
        assertThat(values.students()).extracting(StudentRow::id).containsExactly(1L,2L,3L);
        assertThat(values.totalCount()).isEqualTo(3);
        assertThat(result.complete()).isTrue();
        assertThat(reader.render(result)).contains("김민준, 김민준, 셋째","3명");
        var reads = inOrder(students, accounts);
        reads.verify(students).pageActiveChatbotIdentities(0,2);
        reads.verify(students).pageActiveChatbotIdentities(1,2);
        reads.verify(accounts).getUserDisplayNames(List.of(101L,102L,103L));
    }

    @Test void repeatedRowsAcrossPagesAreIncludedOnlyOnce() {
        when(students.pageActiveChatbotIdentities(0,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(1),row(2)),3,0,2,true));
        when(students.pageActiveChatbotIdentities(1,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(2),row(3)),3,1,2,false));
        assertThat(((Students)reader.read(plan(owner),owner).values()).students()).extracting(StudentRow::id).containsExactly(1L,2L,3L);
    }

    @Test void boundedReadDoesNotClaimToHaveReturnedTheWholePopulation() {
        for (int page=0;page<4;page++) when(students.pageActiveChatbotIdentities(page,2)).thenReturn(
                new StudentService.ActiveStudentIdentityPage(List.of(row(page*2+1),row(page*2+2)),9,page,2,true));
        var result=reader.read(plan(owner),owner);
        var values=(Students)result.values();
        assertThat(values.students()).hasSize(8);
        assertThat(values.truncated()).isTrue();
        assertThat(values.hasMore()).isTrue();
        assertThat(result.complete()).isFalse();
        assertThat(reader.render(result)).contains("일부","한도","조건","좁혀");
        verify(students,never()).pageActiveChatbotIdentities(4,2);
    }

    @Test void inconsistentTerminalPopulationIsNotRenderedAsComplete() {
        when(students.pageActiveChatbotIdentities(0,2)).thenReturn(new StudentService.ActiveStudentIdentityPage(List.of(row(1)),2,0,2,false));
        assertThatThrownBy(() -> reader.read(plan(owner),owner)).isInstanceOf(BusinessException.class);
    }

    @Test void instructorListsOnlyItsAuthorizedCohort() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(21L),List.of(1L,2L),true);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveChatbotIdentitiesByStudentIds(List.of(1L,2L))).thenReturn(List.of(row(2),row(1)));
        var result=reader.read(plan(scope),scope);
        assertThat(((Students)result.values()).students()).extracting(StudentRow::id).containsExactly(1L,2L);
        verify(students,never()).pageActiveChatbotIdentities(anyInt(),anyInt());
    }

    @Test void outOfScopeRowsFromADomainAdapterAreRejected() {
        var scope=new AccessScope(7,41,"INSTRUCTOR",List.of(21L),List.of(1L),true);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveChatbotIdentitiesByStudentIds(List.of(1L))).thenReturn(List.of(row(99)));
        assertThatThrownBy(() -> reader.read(plan(scope),scope)).isInstanceOf(BusinessException.class);
        verify(accounts,never()).getUserDisplayNames(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrong_page", "wrong_page_size", "negative_total", "overfilled_page", "changed_total", "changed_account", "missing_account"})
    void invalidOrInconsistentAcademyRowsNeverReachAuthNameLookup(String fault) {
        when(students.pageActiveChatbotIdentities(0, 2)).thenReturn(
                new StudentService.ActiveStudentIdentityPage(List.of(row(1), row(2)), 3, 0, 2, true));
        var rows = switch (fault) {
            case "overfilled_page" -> List.of(row(3), row(4), row(5));
            case "changed_account" -> List.of(new StudentService.ActiveStudentIdentity(1L, 999L));
            case "missing_account" -> List.of(new StudentService.ActiveStudentIdentity(3L, null));
            default -> List.of(row(3));
        };
        long total = switch (fault) {
            case "negative_total" -> -1L;
            case "changed_total" -> 4L;
            default -> 3L;
        };
        when(students.pageActiveChatbotIdentities(1, 2)).thenReturn(new StudentService.ActiveStudentIdentityPage(
                rows, total, fault.equals("wrong_page") ? 0 : 1, fault.equals("wrong_page_size") ? 3 : 2, false));
        assertThatThrownBy(() -> reader.read(plan(owner), owner)).isInstanceOf(BusinessException.class);
        verify(accounts, never()).getUserDisplayNames(any());
    }

    @Test
    void incompleteOrRevokedInstructorScopeNeverLooksUpAnAcademyWideRoster() {
        var incomplete = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(21L), List.of(1L), false);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        var emptyPage = reader.read(plan(incomplete, 2), incomplete);
        assertThat(emptyPage.complete()).isFalse();
        assertThat(reader.render(emptyPage)).contains("확인된 범위에서", "현재 담당 활성 학생 0명", "요청한 페이지 범위");
        verifyNoInteractions(students);
        verify(accounts, never()).getUserDisplayNames(any());

        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.read(plan(incomplete), incomplete)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(students);
    }

    @Test
    void anInstructorPageKeepsItsScopeAndMissingNamesWithoutHidingStudentRows() {
        var scope = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(21L), List.of(5L, 3L, 4L, 2L, 1L), true);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveChatbotIdentitiesByStudentIds(List.of(3L, 4L, 5L))).thenReturn(List.of(row(5), row(3), row(4)));
        when(accounts.getUserDisplayNames(List.of(103L, 104L, 105L))).thenReturn(Map.of(103L, "세 번째", 105L, "마지막"));
        var result = reader.read(plan(scope, 1), scope);
        var roster = (Students) result.values();
        assertThat(roster.students()).containsExactly(new StudentRow(3L, "세 번째", true),
                new StudentRow(4L, null, true), new StudentRow(5L, "마지막", true));
        assertThat(roster.totalCount()).isEqualTo(5);
        assertThat(reader.render(result)).contains("이름 미확인", "요청한 페이지 범위");
        verify(students, never()).pageActiveChatbotIdentities(anyInt(), anyInt());
    }

    @Test
    void teacherCannotTreatARevokedOrInactiveRosterEntryAsAnIncompleteName() {
        var teacher = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(21L), List.of(1L, 2L), true);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveChatbotIdentitiesByStudentIds(List.of(1L, 2L))).thenReturn(
                List.of(row(1)), List.of(row(1), new StudentService.ActiveStudentIdentity(2L, null)));
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> reader.read(plan(teacher), teacher)).isInstanceOf(BusinessException.class);
        }
        verify(accounts, never()).getUserDisplayNames(any());
    }

    @Test
    void aTeacherAtThePageLimitKeepsTheScopeAndTruncationMarker() {
        var ids = java.util.stream.LongStream.rangeClosed(1L, 9L).boxed().toList();
        var teacher = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(21L), ids, true);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        when(students.findActiveChatbotIdentitiesByStudentIds(List.of(7L, 8L))).thenReturn(List.of(row(8), row(7)));
        when(accounts.getUserDisplayNames(List.of(107L, 108L))).thenReturn(Map.of(107L, "일곱째", 108L, "여덟째"));
        var result = reader.read(plan(teacher, 3), teacher);
        var values = (Students) result.values();
        assertThat(values.totalCount()).isEqualTo(9L);
        assertThat(values.truncated()).isTrue();
        assertThat(result.complete()).isFalse();
        assertThat(values.students()).extracting(StudentRow::id).containsExactly(7L, 8L);
        assertThat(reader.render(result)).contains("현재 담당 활성 학생", "안전 조회 한도");
    }
}
