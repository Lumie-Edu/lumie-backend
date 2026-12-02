package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticExamRegistrationCheckReader;
import com.lumie.ai.application.dto.request.SemanticQuery.ExamRegistrationCheck;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamRegistrationEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.ExamRegistrationOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.auth.api.AuthService;
import com.lumie.auth.api.AuthService.AccountPhoneLink;
import com.lumie.common.exception.BusinessException;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.ExamPurpose;
import com.lumie.exam.api.ExamChatbotService.ExamReference;
import com.lumie.exam.api.ExamChatbotService.UnlinkedResultIdentity;
import com.lumie.student.api.StudentService;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticExamRegistrationCheckReaderTest {
    private final ExamChatbotService exams = mock(ExamChatbotService.class);
    private final StudentService students = mock(StudentService.class);
    private final AuthService accounts = mock(AuthService.class);
    private final SemanticExamRegistrationCheckReader reader = new SemanticExamRegistrationCheckReader(exams, students, accounts);
    private final AccessScope owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
    private final ExamRegistrationCheck query = new ExamRegistrationCheck("E7");

    @Test
    void separatesRegisteredMissingAndUncertainWithoutReturningIdentifiers() {
        var known = "01000000001";
        var missing = "01000000002";
        var accountOnly = "01000000003";
        var shared = "01000000004";
        var phones = Set.of(known, missing, accountOnly, shared);
        allowOwner();
        when(exams.unlinkedResultIdentities(700, 1001)).thenReturn(List.of(
                new UnlinkedResultIdentity("010-0000-0001", false),
                new UnlinkedResultIdentity(missing, false),
                new UnlinkedResultIdentity(accountOnly, false),
                new UnlinkedResultIdentity(shared, false),
                new UnlinkedResultIdentity(null, false),
                new UnlinkedResultIdentity("01000000005", true),
                new UnlinkedResultIdentity("invalid01000000006", false)));
        when(accounts.findAccountLinksByPhones(phones)).thenReturn(List.of(
                new AccountPhoneLink(1, known), new AccountPhoneLink(3, accountOnly),
                new AccountPhoneLink(4, shared), new AccountPhoneLink(5, shared)));
        when(students.findRegisteredAccountIds(List.of(1L, 3L, 4L, 5L))).thenReturn(List.of(1L, 4L));

        var result = reader.read(plan(owner), owner);

        assertThat(result.values()).isEqualTo(new ExamRegistrationEvidence(ExamRegistrationOutcome.FOUND, "E7", 1, 1, 5, false));
        assertThat(reader.render(result)).contains("응시 기록 7건", "일치하지 않는 응시 기록은 1건", "보류한 기록은 5건")
                .doesNotContain(known, missing, shared);
        var chain = inOrder(exams, accounts, students);
        chain.verify(exams).findPurposeExams("E7", ExamPurpose.EXAM_MANAGEMENT);
        chain.verify(exams).unlinkedResultIdentities(700, 1001);
        chain.verify(accounts).findAccountLinksByPhones(phones);
        chain.verify(students).findRegisteredAccountIds(List.of(1L, 3L, 4L, 5L));
    }

    @Test
    void boundIsReportedInsteadOfImplyingCompleteCoverage() {
        allowOwner();
        when(exams.unlinkedResultIdentities(700, 1001)).thenReturn(
                Collections.nCopies(1001, new UnlinkedResultIdentity(null, false)));

        var result = reader.read(plan(owner), owner);

        assertThat(result.complete()).isFalse();
        assertThat(result.values()).isEqualTo(new ExamRegistrationEvidence(ExamRegistrationOutcome.FOUND, "E7", 0, 0, 1000, true));
        assertThat(reader.render(result)).contains("나머지 기록은 확인하지 못했습니다.");
    }

    @Test
    void restrictsRegistrationReconciliationToOwnerOrManager() {
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(), List.of(), true);

        assertThatThrownBy(() -> reader.read(plan(instructor), instructor)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(exams, accounts, students);
    }

    @Test
    void missingOrAmbiguousExamDoesNotStartIdentityReconciliation() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(exams.findPurposeExams("E7", ExamPurpose.EXAM_MANAGEMENT)).thenReturn(
                List.of(), List.of(new ExamReference(700, "E7", ExamPurpose.EXAM_MANAGEMENT),
                        new ExamReference(701, "E7", ExamPurpose.EXAM_MANAGEMENT)));
        var missing = reader.read(plan(owner), owner);
        assertThat(reader.render(missing)).contains("공식 시험을 찾지 못했습니다");
        var ambiguous = reader.read(plan(owner), owner);
        assertThat(ambiguous.complete()).isFalse();
        assertThat(reader.render(ambiguous)).contains("여러 개");
        verify(exams, never()).unlinkedResultIdentities(anyLong(), anyInt());
        verifyNoInteractions(students);
    }

    @Test
    void fullyLinkedResultsAndRegisteredButUnlinkedResultsReceiveDifferentAnswers() {
        allowOwner();
        String phone = "01000000025";
        when(exams.unlinkedResultIdentities(700, 1001)).thenReturn(
                List.of(), List.of(new UnlinkedResultIdentity(phone, false)));
        when(accounts.findAccountLinksByPhones(Set.of(phone))).thenReturn(List.of(new AccountPhoneLink(25L, phone)));
        when(students.findRegisteredAccountIds(List.of(25L))).thenReturn(List.of(25L));
        var linked = reader.read(plan(owner), owner);
        assertThat(linked.complete()).isTrue();
        assertThat(reader.render(linked)).contains("학생 ID가 비어 있는 건은 없습니다");
        var unlinked = reader.read(plan(owner), owner);
        assertThat(unlinked.values()).isEqualTo(new ExamRegistrationEvidence(
                ExamRegistrationOutcome.FOUND, "E7", 1, 0, 0, false));
        assertThat(reader.render(unlinked)).contains("미등록으로 확인된 응시 기록은 없습니다", "연결되지 않은 기록은 1건")
                .doesNotContain(phone, "보류한 기록");
    }

    @Test
    void preparationCannotStartWithNoExamAndReadRechecksTheCurrentRole() {
        var state = SemanticConversationState.empty(0);
        assertThat(reader.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThatThrownBy(() -> reader.prepare(new ExamRegistrationCheck(null), 0, owner, state))
                .isInstanceOf(BusinessException.class);
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("INSTRUCTOR"));
        assertThatThrownBy(() -> reader.read(plan(owner), owner)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(exams, students);
    }

    private void allowOwner() {
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(exams.findPurposeExams("E7", ExamPurpose.EXAM_MANAGEMENT)).thenReturn(
                List.of(new ExamReference(700, "E7", ExamPurpose.EXAM_MANAGEMENT)));
    }

    private ResolvedPlan plan(AccessScope scope) {
        return new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), "exam_registration_check", scope.stamp());
    }
}
