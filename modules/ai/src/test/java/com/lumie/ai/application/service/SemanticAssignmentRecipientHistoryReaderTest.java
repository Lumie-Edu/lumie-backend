package com.lumie.ai.application.service;

import com.lumie.ai.adapter.out.academy.SemanticAssignmentRecipientHistoryReader;
import com.lumie.ai.application.dto.request.SemanticQuery.AssignmentRecipientHistory;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.ResolvedPlan;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentRecipientHistoryEvidence;
import com.lumie.ai.application.dto.response.SemanticExecution.AssignmentRecipientOutcome;
import com.lumie.ai.application.dto.response.SemanticExecution.Resolution;
import com.lumie.ai.domain.exception.AiException;
import com.lumie.assignment.api.AssignmentService;
import com.lumie.assignment.api.AssignmentService.RecipientContext;
import com.lumie.auth.api.AuthService;
import com.lumie.classroom.api.ClassService;
import com.lumie.classroom.api.ClassService.MembershipState;
import com.lumie.exam.api.ExamChatbotService;
import com.lumie.exam.api.ExamChatbotService.ExamPurpose;
import com.lumie.exam.api.ExamChatbotService.ExamReference;
import com.lumie.student.api.StudentService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SemanticAssignmentRecipientHistoryReaderTest {
    @Test
    void preservesTheSavedRecipientAndVerifiesRatherThanAssumesWithdrawal() {
        var exams = mock(ExamChatbotService.class);
        var accounts = mock(AuthService.class);
        var assignments = mock(AssignmentService.class);
        var classes = mock(ClassService.class);
        var students = mock(StudentService.class);
        var reader = new SemanticAssignmentRecipientHistoryReader(exams, accounts, assignments, classes, students);
        var scope = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
        var query = new AssignmentRecipientHistory("A1", "S4");
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(),
                "assignment_recipient_history", scope.stamp());
        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        when(exams.findPurposeExams("A1", ExamPurpose.ASSIGNMENT)).thenReturn(
                List.of(new ExamReference(11L, "A1", ExamPurpose.ASSIGNMENT)));
        when(accounts.findAccountIdsByDisplayName("S4", 1001)).thenReturn(List.of(21L));
        when(students.findStudentIdsByAccountIds(List.of(21L), 2)).thenReturn(List.of(31L));
        when(assignments.recipientContextForExam(11L, 31L)).thenReturn(
                Optional.of(new RecipientContext(true, List.of(51L))));
        when(classes.chatbotMembershipState(31L, List.of(51L)))
                .thenReturn(MembershipState.CURRENT, MembershipState.WITHDRAWN);

        assertThat(reader.render(reader.read(plan, scope)))
                .contains("명단에 남아 있습니다", "현재 수강 중").doesNotContain("퇴반한 기록");
        assertThat(reader.render(reader.read(plan, scope)))
                .contains("명단에 남아 있습니다", "퇴반한 기록이 확인됩니다");
    }

    @Test
    void historicalMembershipDoesNotGuessFromMissingRosterOrCurrentEnrollment() {
        var exams = mock(ExamChatbotService.class);
        var accounts = mock(AuthService.class);
        var assignments = mock(AssignmentService.class);
        var classes = mock(ClassService.class);
        var students = mock(StudentService.class);
        var reader = new SemanticAssignmentRecipientHistoryReader(exams, accounts, assignments, classes, students);
        var owner = new AccessScope(7L, 41L, "OWNER", List.of(), List.of(), true);
        var instructor = new AccessScope(7L, 41L, "INSTRUCTOR", List.of(51L), List.of(31L), true);
        var query = new AssignmentRecipientHistory("독해 과제", "가상 학생");
        String population = "assignment_recipient_history";
        var plan = new ResolvedPlan(UUID.randomUUID(), 0, query, List.of(), population, owner.stamp());
        var state = SemanticConversationState.empty(0);
        assertThat(reader.prepare(query, 0, owner, state).resolution()).isEqualTo(Resolution.READY);
        assertThat(reader.prepare(query, 0, instructor, state).resolution()).isEqualTo(Resolution.LIMITED);
        assertThatThrownBy(() -> reader.read(plan, instructor)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> reader.read(plan, owner)).isInstanceOf(AiException.class);
        verifyNoInteractions(exams, classes, students, assignments);

        when(accounts.getActiveUserRole(41L)).thenReturn(Optional.of("OWNER"));
        assertThat(reader.render(reader.read(plan, owner))).contains("찾지 못했습니다");
        var exam = new ExamReference(11L, "독해 과제", ExamPurpose.ASSIGNMENT);
        when(exams.findPurposeExams("독해 과제", ExamPurpose.ASSIGNMENT)).thenReturn(List.of(
                exam, new ExamReference(12L, "독해 과제", ExamPurpose.ASSIGNMENT)));
        assertThat(reader.read(plan, owner).complete()).isFalse();
        verifyNoInteractions(students, classes);
        when(exams.findPurposeExams("독해 과제", ExamPurpose.ASSIGNMENT)).thenReturn(List.of(exam));
        when(accounts.findAccountIdsByDisplayName("가상 학생", 1001)).thenReturn(List.of(21L));
        when(students.findStudentIdsByAccountIds(List.of(21L), 2)).thenReturn(
                List.of(), List.of(31L, 32L), List.of(31L));
        assertThat(reader.render(reader.read(plan, owner))).contains("찾지 못했습니다");
        assertThat(reader.render(reader.read(plan, owner))).contains("여러 개");
        assertThat(reader.render(reader.read(plan, owner))).contains("찾지 못했습니다");
        verifyNoInteractions(classes);

        when(assignments.recipientContextForExam(11L, 31L)).thenReturn(
                Optional.of(new RecipientContext(false, List.of(51L))),
                Optional.of(new RecipientContext(true, List.of())),
                Optional.of(new RecipientContext(true, List.of(51L))));
        when(classes.chatbotMembershipState(31L, List.of(51L))).thenReturn(
                MembershipState.CURRENT, MembershipState.NO_CURRENT_MEMBERSHIP);
        when(classes.chatbotMembershipState(31L, List.of())).thenReturn(MembershipState.NO_CURRENT_MEMBERSHIP);
        assertThat(reader.render(reader.read(plan, owner))).contains("저장된 대상자 명단에 없습니다");
        assertThat(reader.render(reader.read(plan, owner))).contains("지정된 대상 반이 없습니다");
        var result = reader.read(plan, owner);
        assertThat(result.values()).isEqualTo(new AssignmentRecipientHistoryEvidence(
                AssignmentRecipientOutcome.FOUND, "독해 과제", "가상 학생", true, true, MembershipState.NO_CURRENT_MEMBERSHIP));
        assertThat(reader.render(result)).contains("현재 수강 중인 기록은 없습니다").doesNotContain("퇴반한 기록이 확인");
    }
}
